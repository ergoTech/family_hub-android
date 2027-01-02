package familyhub.app.model

import androidx.compose.runtime.Stable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import familyhub.app.R
import familyhub.hubkit.client.HubError
import familyhub.hubkit.client.HubErrorCode
import familyhub.hubkit.confirm.ConfirmError
import familyhub.hubkit.confirm.ConfirmException
import familyhub.hubkit.confirm.DeviceKeyError
import familyhub.hubkit.confirm.DeviceKeyException
import familyhub.hubkit.confirm.OpenedBundle
import familyhub.hubkit.confirm.SealedPrefill
import familyhub.hubkit.models.LocalizedText
import familyhub.hubkit.models.Me
import familyhub.hubkit.models.SealKey
import familyhub.hubkit.models.SetupFieldType
import familyhub.hubkit.sealed.SealError
import familyhub.hubkit.sealed.SealException
import familyhub.hubkit.sealed.SealTarget
import familyhub.hubkit.sealed.Sealed
import familyhub.hubkit.tabs.Autocomplete
import familyhub.hubkit.tabs.FormBundle
import familyhub.hubkit.tabs.FormDatetime
import familyhub.hubkit.tabs.FormField
import familyhub.hubkit.tabs.FormOption
import familyhub.hubkit.tabs.FormRequest
import familyhub.hubkit.tabs.ModuleForm
import familyhub.hubkit.tabs.TabActionRequest
import familyhub.hubkit.tabs.TabActionResult
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Job

/**
 * A module's form (`fh:docs/CONTRACT.md`, "Forms"), opened by an action of its tab: read from the hub with the action
 * that opened it (the module's key, prefill and notice) and sent back; the module answers like a tab action
 * (`fh:ios/FamilyHub/UI/ModuleTabs/ModuleFormModel.swift`, family-hub v1.16.0). The rules of the web's `FormSheet`:
 * every field is sent (a datetime as RFC 3339 with the offset, a sealed one only sealed, with the form's own label), the
 * submit waits for the required fields, a refusal shows at the field it names, and `key_expired` reads the form again
 * for the new key and sends once more.
 *
 * A field with `seal: device` (`fh:docs/CONTRACT.md`, "Sealed to the device"; family-hub v1.23.0) is drawn only when this
 * phone's confirmation keys are among the ones the hub takes for the form ([gate]); its value then goes only into the
 * submission's bundle, sealed to this phone's own key with the text fields bound in, and never in `values`. Such a field,
 * once seen, is remembered: a later read of the form that drops it or seals it elsewhere is refused whole ([weakened]). A
 * form may bring the bundle the module stores for its row: one prompt opens it into those fields ([sealedMode]).
 *
 * Read and changed on the main thread; Compose observes its fields.
 *
 * @param actionTitle the action's own title, shown until the form's arrives.
 */
@Stable
class ModuleFormModel(
    val moduleId: String,
    val formId: String,
    val opener: TabActionRequest,
    private val actionTitle: String,
    val hub: ActiveHub,
    private val language: String = hub.language(),
) : AutoCloseable {
    /** A problem the form shows: a sentence at a field, or above the fields ([field] null). */
    data class Problem(val field: String?, val text: String)

    /** How a form with the scan layout ([scanField]) is filled: by the camera, or in its field. */
    enum class ScanMode { Camera, Code }

    /** How a submit ended. */
    sealed interface Outcome {
        /**
         * The module took it: its answer (the new document, a toast). The form closes. [context] is what there was before
         * the submit, for a confirmation the answer names.
         */
        data class Done(val result: TabActionResult, val context: PendingConfirms.AnswerContext) : Outcome

        /** The module, its tab or the form went away, or was switched off: the form closes, the tab reads again. */
        data class Gone(val error: HubError) : Outcome

        /** The form stays: a problem, an error, or nothing could be sent. */
        data object Stays : Outcome
    }

    /** The hub's form; null while it loads. */
    var form: ModuleForm? by mutableStateOf(null)
        private set

    var loadError: Throwable? by mutableStateOf(null)
        private set

    /** What is in the fields, by key: a datetime as RFC 3339, people as ids joined by ",". */
    var values: Map<String, String> by mutableStateOf(emptyMap())
        private set

    /** What the fields held when the form was first read (the module's prefill): what "changed" is measured against. */
    private var initialValues: Map<String, String> = emptyMap()

    /** Fields too long to send, after a submit. */
    var tooLong: Set<String> by mutableStateOf(emptySet())
        private set

    var problem: Problem? by mutableStateOf(null)
        private set

    /** Grows with each problem shown: the screen brings its field into view. */
    var problemCount: Int by mutableIntStateOf(0)
        private set

    var saving: Boolean by mutableStateOf(false)
        private set

    /** An error of the hub's, for the screen's alert. */
    var error: Throwable? by mutableStateOf(null)

    val fields: List<FormField> get() = form?.fields.orEmpty()

    /** The form's only field, when the form has the scan layout and can be drawn here; null for any other form. */
    val scanField: FormField? get() = if (isDrawn) form?.scanLayoutField else null

    /** How the scan layout is filled now; null until the screen knows whether there is a camera to open on. */
    var scanMode: ScanMode? by mutableStateOf(null)

    /** The person refused the camera: the code entry says where to allow it. */
    var cameraDenied: Boolean by mutableStateOf(false)

    /** No camera of this device could be started. */
    var cameraFailed: Boolean by mutableStateOf(false)

    /** The field whose own scanner is open (a `scan: qr` field outside the scan layout); null: none. */
    var scanningKey: String? by mutableStateOf(null)

    private var lastCode: String? = null
    private var lastCodeAt = 0L

    /**
     * The camera of the scan layout read [code] at [now] (milliseconds of a steady clock). True: it is in the field, send
     * the form. A camera reads the same code in every frame, so one is taken once until it has been out of sight for a
     * moment: a refused code held still is not sent again and again. Nothing is taken while a code is being sent, or
     * while a refusal or an error shows.
     */
    fun scanned(code: String, now: Long): Boolean {
        val field = scanField ?: return false
        val held = code == lastCode && now - lastCodeAt < SAME_CODE_MS
        if (code == lastCode) lastCodeAt = now
        if (held || saving || problem != null || error != null || code.isBlank()) return false
        lastCode = code
        lastCodeAt = now
        type(field.key, code)
        return true
    }

    /** The refusal was shown over the camera: it goes, and the field is as the form brought it. */
    fun resumeScan() {
        val field = scanField ?: return
        if (saving) return
        problem = null
        values = values + (field.key to initialValues[field.key].orEmpty())
    }

    /** The options of a `choice` or `people` field for this opening. */
    fun options(field: FormField): List<FormOption> = field.options

    /** Types [text] into the field [key]. A form being sent takes no input: the answer closes it, and it would be lost. */
    fun type(key: String, text: String) {
        if (saving) return
        values = values + (key to text)
        // It was asked for again and answered: from here on an empty field is the person's choice.
        if (text.isFilled()) unsaved = unsaved - key
    }

    /**
     * Types [text] into [field] as its input was drawn. An input may outlive by a moment a read that made its field another
     * kind of field, and holds what [replace] emptied: what it says is not taken. Nor is that of an input whose opened value
     * was wiped.
     *
     * @param wipes the [wipeCount] its input was drawn at.
     */
    fun type(field: FormField, text: String, wipes: Int = wipeCount) {
        if (field.sealsToDevice && (sealedMode == SealedMode.Locked || sealedMode == SealedMode.Opening || wipes != wipeCount)) return
        if (fields.any { it.key == field.key && it.kind == field.kind }) type(field.key, text)
    }

    /** What decides who a field's value is for and who sees it. */
    private val FormField.kind: Triple<SetupFieldType, String?, String?> get() = Triple(type, seal, pins)

    private val FormField.isHidden: Boolean get() = type == SetupFieldType.Secret || type == SetupFieldType.Sealed

    /** Chooses or un-chooses one person of a `people` field: the chosen ids joined by ",", in the options' order. */
    fun toggle(id: String, field: FormField) {
        val chosen = chosen(field).toMutableSet()
        if (!chosen.remove(id)) chosen.add(id)
        type(field, options(field).map { it.id }.filter { it in chosen }.joinToString(","))
    }

    /** The ids chosen in a `people` field. */
    fun chosen(field: FormField): Set<String> = values[field.key].orEmpty().split(',').filter { it.isNotEmpty() }.toSet()

    /** The form starts with an `emoji` field followed by a `text` field: they are drawn side by side at the top. */
    val headerFields: Pair<FormField, FormField>?
        get() {
            val (first, second) = fields.takeIf { it.size >= 2 } ?: return null
            return if (first.type == SetupFieldType.Emoji && second.type == SetupFieldType.Text) first to second else null
        }

    /** Every field is one the app draws: otherwise "Update the app", and nothing is sent. */
    val isDrawable: Boolean get() = form?.isDrawable ?: true

    /** For a form with fields sealed to the device, whether this phone can fill it, as of the last read; null for others. */
    var gate: DeviceGate? by mutableStateOf(null)
        private set

    /**
     * The keys of fields this phone once saw sealed to the device that the last read of the form no longer seals so: the
     * form is refused, and nothing is drawn or sent. None: it kept them all.
     */
    var weakened: List<String> by mutableStateOf(emptyList())
        private set

    /** The form's fields are on the screen: nothing refuses it. */
    val isDrawn: Boolean
        get() = form != null && weakened.isEmpty() && !pinsDropped && isDrawable && (gate == null || gate == DeviceGate.Ready)

    /** «Notifications and calls» is open over the form, where the person makes this phone's keys. */
    var showsKeys: Boolean by mutableStateOf(false)

    /**
     * The form was once read with a `pins: receiver` field and came back without it (`fh:docs/CONTRACT.md`, "Pairing a
     * receiver"): it is refused, and nothing is drawn or sent. Without the field the code the person sends would not be
     * kept, and the pairing it starts could not be checked against it.
     */
    var pinsDropped: Boolean by mutableStateOf(false)
        private set

    val title: String get() = localized(form?.title).ifEmpty { actionTitle }

    val description: String? get() = localized(form?.description).ifEmpty { null }

    /** The module's label of the submit button; null: the app's "Save". */
    val submitTitle: String? get() = localized(form?.submit).ifEmpty { null }

    val notice: String? get() = form?.notice

    /** The label of a field in the app's language, else its key. */
    fun label(field: FormField): String = localized(field.label).ifEmpty { field.key }

    /** The module's help line of a field; null without one. */
    fun help(field: FormField): String? = localized(field.help).ifEmpty { null }

    /**
     * Every required field has a value. A field sealed to the device may stay empty where the module offered its bundle and
     * it was not opened: the module keeps what it stores.
     */
    private val isComplete: Boolean
        get() = fields.all { !it.required || values[it.key].orEmpty().isFilled() || (it.sealsToDevice && keepsSealedWhenEmpty) }

    /** Something differs from what the form brought. */
    val isDirty: Boolean
        get() = form != null && (values.keys + initialValues.keys).any { values[it].orEmpty() != initialValues[it].orEmpty() }

    /** Closing asks first: something differs from what the form brought, or did and left its field unsaved ([unsaved]). */
    val asksBeforeClosing: Boolean get() = isDirty || unsaved.isNotEmpty()

    /** An edit form: opened for a row, with the module's prefill of it. Its submit waits until something changed. */
    val isEdit: Boolean get() = opener.row.isNotEmpty() && initialValues.values.any { it.isNotEmpty() }

    val canSubmit: Boolean
        get() = isDrawn && isComplete && !saving && (!isEdit || isDirty) && sealedFieldsAllowSubmit

    // Reading

    /**
     * Reads the form. The first answer fills the fields with the module's prefill, and opens the bundle it offers ([offer]);
     * a later one (a new key) keeps what is in them, as [replace] says, and never opens anything.
     */
    suspend fun load() {
        try {
            val fresh = read()
            val first = form == null
            if (first) {
                values = prefill(fresh)
                initialValues = values
                form = fresh
            } else {
                replace(fresh)
            }
            loadError = null
            // Begun before anything else waits: the fields of such a form are never on the screen empty.
            val opening = if (first) offer(fresh) else null
            // For a confirmation that names this form's fields.
            hub.confirms.keepLabels(fresh.fields.associate { it.key to label(it) }, moduleId, formId)
            opening?.join()
        } catch (_: ActionDroppedException) {
            // The hub is blocked or the session is gone: its own screen says so.
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            if (form == null) loadError = e else error = e
        }
    }

    private suspend fun read(): ModuleForm {
        val fresh = hub.call { it.form(moduleId, formId, language, opener) }
        val dropped = !hub.confirms.checkPins(fresh.pinsFieldKeys, moduleId, formId)
        val weaker = seals.weakened(fresh)
        val gate = seals.gate(fresh)
        // Only a form that is drawn teaches the phone how it draws a field.
        val drawn = !dropped && weaker.isEmpty() && fresh.isDrawable && gate == DeviceGate.Ready
        val masked = if (drawn) seals.masked(fresh) else fresh.deviceFieldKeys
        val missed = if (drawn) missedOffer(fresh) else null
        // All at once, with no wait before the caller shows the form.
        pinsDropped = dropped
        weakened = weaker
        this.gate = gate
        maskedKeys = masked
        if (missed != null && !closed) {
            if (missed is SealedMode.Fallback) offered = undrawn
            undrawn = null
            sealedMode = missed
        }
        if (dropped || weaker.isNotEmpty() || frozen?.let { it != SealedPrefill.schema(fresh) } == true) dropOpened()
        return fresh
    }

    /**
     * Puts a form read again in the place of the one on the screen. What is in the fields stays, except in a field that
     * was not `pins: receiver` and now is: the module's prefill may be there, and a receiver's code is only what the
     * person enters in a field shown as such. It starts empty, for [resumeScan] too. True when there is such a field.
     * A `secret` or `sealed` field that went or is another kind of field now is emptied as well: what was typed to be hidden
     * or sealed is not shown or sent any other way. So is a field that became one: it may hold the module's text, which this
     * phone must not seal as the person's own.
     */
    private fun replace(fresh: ModuleForm): Boolean {
        val shown = fields.filter { it.pinsReceiver }.map { it.key }.toSet()
        val emptied = fresh.fields.filter { it.pinsReceiver && it.key !in shown }.associate { it.key to "" }
        val before = fields.associate { it.key to it.kind }
        val now = fresh.fields.associate { it.key to it.kind }
        val changed = (fields.filter { it.isHidden && now[it.key] != it.kind } +
            fresh.fields.filter { it.isHidden && before[it.key] != it.kind }).associate { it.key to "" }
        values = values + emptied + changed
        initialValues = initialValues + emptied + changed
        form = fresh
        return emptied.isNotEmpty()
    }

    /** What the fields hold at first. A `secret` or `sealed` field, and a `pins` one, always start empty. */
    private fun prefill(form: ModuleForm): Map<String, String> {
        val out = LinkedHashMap<String, String>()
        for (field in form.fields) {
            val value = field.value.orEmpty()
            val offered = field.options.map { it.id }
            out[field.key] = when (field.type) {
                SetupFieldType.Text -> if (field.pinsReceiver) "" else value
                SetupFieldType.Datetime -> if (FormDatetime.parse(value) != null) value else ""
                SetupFieldType.Textarea -> value
                SetupFieldType.Emoji -> value
                SetupFieldType.Choice -> if (value in offered) value else ""
                SetupFieldType.People -> value.split(',').toSet().let { named -> offered.filter { it in named }.joinToString(",") }
                SetupFieldType.Secret, SetupFieldType.Sealed, SetupFieldType.Code, is SetupFieldType.Other -> continue
            }
        }
        return out
    }

    // Sending

    /** The submit button. */
    suspend fun submit(): Outcome {
        val form = form ?: return Outcome.Stays
        if (!canSubmit) return Outcome.Stays
        val fields = form.fields
        tooLong = fields.filter { isTooLong(it, values[it.key].orEmpty()) }.map { it.key }.toSet()
        if (tooLong.isNotEmpty()) return Outcome.Stays
        problem = null
        saving = true
        restored = false
        try {
            // An address typed without a scheme gets `https://` before anything is sealed or bound, so that what this
            // phone binds and what the module stores are the same text (the field shows what is sent).
            val typed = values.toMutableMap()
            val shown = values.toMutableMap()
            for (field in fields) {
                val value = typed[field.key] ?: continue
                typed[field.key] = Autocomplete.normalized(value, field.type, field.autocomplete)
                if (field.type == SetupFieldType.Text) shown[field.key] = typed.getValue(field.key)
            }
            // Sealed before anything leaves the fields: what was not sent stays typed.
            val bundle = try {
                seals.seal(form, typed)
            } catch (e: ConfirmException) {
                if (e.error == ConfirmError.TOO_LARGE) {
                    tooLong = form.deviceFieldKeys.filter { typed[it].orEmpty().isNotEmpty() }.toSet()
                } else {
                    show(Problem(null, hub.text(R.string.setup_error_generic)))
                }
                return Outcome.Stays
            } catch (_: DeviceKeyException) {
                // This phone's keys are gone: the gate says what the person can do.
                load()
                if (gate == DeviceGate.Ready) show(Problem(null, hub.text(R.string.setup_error_generic)))
                return Outcome.Stays
            }
            // The form closed, or its opened values were wiped, while it was sealed: they are not sent after that.
            if (closed || !sealedFieldsAllowSubmit) return Outcome.Stays
            // A sealed value's plaintext leaves the fields here, whatever happens next. It lives on in this call only, so
            // that a key the module replaced meanwhile is answered once with the new key without typing again.
            keepUnsaved()
            for (field in fields) if (field.type == SetupFieldType.Sealed) shown.remove(field.key)
            values = shown
            val outcome = send(form, typed, bundle)
            // The opened values are out of the fields and not back: the person opens them again.
            if (outcome == Outcome.Stays && !restored) lock()
            return outcome
        } finally {
            saving = false
        }
    }

    /**
     * Sends what was [typed] into [sent], the form that was on the screen at the submit, with its [bundle], which a module's
     * new key does not touch.
     */
    private suspend fun send(sent: ModuleForm, typed: Map<String, String>, bundle: String?): Outcome {
        val fields = sent.fields
        var key = sent.key
        var resent = false
        while (true) {
            val payload = try {
                payload(fields, typed, key, moduleId, formId, hub.me)
            } catch (_: SealException) {
                // No key, or one the app must not encrypt to: nothing was sent. A fresh form may bring a good one.
                show(Problem(null, hub.text(R.string.setup_sealed_bad_key)))
                load()
                return Outcome.Stays
            }
            try {
                val request = FormRequest(payload, opener, bundle)
                val context = hub.confirms.answerContext(moduleId)
                val result = hub.call { it.submitForm(moduleId, formId, language, request) }
                // A receiver's code this phone sent: the module's pairing is checked against it. Only the form the person
                // filled says which field held one, never a form read since.
                sent.pinsField?.let { typed[it.key] }?.let { hub.confirms.keepReceiverCode(it, moduleId) }
                return Outcome.Done(result, context)
            } catch (_: ActionDroppedException) {
                return Outcome.Stays
            } catch (e: CancellationException) {
                throw e
            } catch (e: HubError) {
                when {
                    e.code == HubErrorCode.FormRefused && e.refusalCode == KEY_EXPIRED && !resent -> {
                        // The module's key changed: read the form again for the new one, and send once more.
                        resent = true
                        val fresh = try {
                            read()
                        } catch (_: ActionDroppedException) {
                            return Outcome.Stays
                        } catch (c: CancellationException) {
                            throw c
                        } catch (other: Exception) {
                            error = other
                            return Outcome.Stays
                        }
                        val emptied = replace(fresh)
                        // A form that is refused now is shown as such, and nothing more is sent.
                        if (!isDrawn) return Outcome.Stays
                        // A code is asked for now that the person has not entered, other fields are sealed to the device, or
                        // the form that offered a bundle has another schema: nothing is sent as it was.
                        val reshaped = offered != null && SealedPrefill.schema(fresh) != SealedPrefill.schema(sent)
                        if (emptied || reshaped || fresh.deviceFieldKeys != sent.deviceFieldKeys) {
                            show(Problem(null, e.refusal ?: hub.text(R.string.setup_error_generic)))
                            return Outcome.Stays
                        }
                        key = fresh.key
                    }
                    e.code == HubErrorCode.FormRefused -> {
                        // Only after the module's own refusal of this very form do the opened values come back.
                        if (!resent && e.refusalCode != KEY_EXPIRED && sealedMode == SealedMode.Prefilled) {
                            values = values + typed.filterKeys { it in opened }
                            restored = true
                            unsaved = unsaved - opened
                        }
                        val field = e.refusalField?.takeIf { name -> fields.any { it.key == name } }
                        show(Problem(field, e.refusal ?: hub.text(R.string.setup_error_generic)))
                        return Outcome.Stays
                    }
                    e.status == 400 || e.code == HubErrorCode.DeviceRequired -> {
                        // The form may have changed: it is read again.
                        show(Problem(null, hub.text(R.string.setup_error_generic)))
                        load()
                        return Outcome.Stays
                    }
                    e.status == 403 || e.status == 404 -> return Outcome.Gone(e)
                    else -> {
                        error = e
                        return Outcome.Stays
                    }
                }
            } catch (e: Exception) {
                error = e
                return Outcome.Stays
            }
        }
    }

    // Fields sealed to the device, and the sealed prefill (docs/CONTRACT.md "Sealed prefill")

    /** Where a form's fields sealed to the device stand. */
    sealed interface SealedMode {
        /** No bundle offered, or one this form takes none of. */
        data object Plain : SealedMode

        /** The bundle is being checked and opened: the form shows that it loads. */
        data object Opening : SealedMode

        /** Filled from the bundle: the submit waits for a change, and every submit seals a new bundle. */
        data object Prefilled : SealedMode

        /** The opened values were wiped (the app left the front, or they were sent and not taken): open them again. */
        data object Locked : SealedMode

        /** The bundle was not opened: the fields stay empty, which changes nothing, and [why] says it. */
        data class Fallback(val why: PrefillFallback) : SealedMode
    }

    /** Why a bundle was not opened, each with a line of its own under the fields. */
    enum class PrefillFallback {
        Cancel,
        Other,
        Gone,
        Mismatch,
        Fail,
    }

    private val seals = DeviceSeals(hub, moduleId, formId)

    var sealedMode: SealedMode by mutableStateOf(SealedMode.Plain)
        private set

    /** The app is not in front: the opened values are covered. */
    val covered: Boolean get() = away && sealedMode == SealedMode.Prefilled

    private var away: Boolean by mutableStateOf(false)

    /** The form is not on the screen at all: nothing is filled then. */
    private var stopped = false

    private var closed = false

    /** Grows with each wipe of the opened values: their inputs are made again, and their undo history goes with them. */
    var wipeCount: Int by mutableIntStateOf(0)
        private set

    /** The fields filled from the bundle. */
    private var opened: Set<String> by mutableStateOf(emptySet())

    /** The fields sealed to the device whose opened value is drawn masked whatever the form says. */
    private var maskedKeys: Set<String> by mutableStateOf(emptySet())

    /** The first read's bundle: the only one ever opened. */
    private var offered: FormBundle? by mutableStateOf(null)

    /** The first read's bundle while the [gate] keeps its form from being drawn. */
    private var undrawn: FormBundle? = null

    /** The module's text of the first read, which the bundle's must equal. */
    private var moduleText: Map<String, String> by mutableStateOf(emptyMap())

    /** The schema of the form the bundle came with; null once a later read had another. */
    private var frozen: List<List<String?>>? = null

    /**
     * The fields sealed to the device whose value the person changed, and which left the form before it was saved: with a
     * submit that was not taken, or wiped. They are asked for again, and not filled with what was there before: the next
     * submit would keep the old value and look as if it saved the new one. One the person did not change is never here, and
     * one they typed again is not until it is lost again.
     */
    private var unsaved: Set<String> by mutableStateOf(emptySet())

    /** The values of the fields sealed to the device are about to leave them. */
    private fun keepUnsaved() {
        unsaved = unsaved + form?.deviceFieldKeys.orEmpty().filter {
            values[it].orEmpty().isNotEmpty() && values[it] != initialValues[it].orEmpty()
        }
    }

    /** A new value is asked for again ([unsaved]): that empty fields stay as they are stored is not so now. */
    val asksUnsaved: Boolean get() = (missingSealed intersect unsaved).isNotEmpty()

    /** The submit that just ended put the opened values back. */
    private var restored = false

    private var openingJob: Job? = null

    /** The first read brought a bundle (A1): it is opened in the app's scope, so the prompt outlives a rotation. */
    private fun offer(fresh: ModuleForm): Job? {
        val bundle = fresh.bundle
        if (gate != null && gate != DeviceGate.Ready) undrawn = bundle
        // A2, the app's part: the form is drawn as it is, and this phone can fill it.
        if (bundle == null || closed || !isDrawn || !SealedPrefill.takesPrefill(fresh)) return null
        offered = bundle
        frozen = SealedPrefill.schema(fresh)
        moduleText = fresh.fields.filter { it.type == SetupFieldType.Text }.associate { it.key to it.value.orEmpty() }
        return open(bundle, fresh)
    }

    /**
     * What becomes of the first read's bundle ([undrawn]) now that [fresh], a later read, is drawn: this phone has the keys it
     * lacked. Only the first read opens one (A1), so it is a fallback with no prompt, whatever it is sealed to: the person is
     * told why the fields are empty, and may leave them so. Null: there is none.
     */
    private suspend fun missedOffer(fresh: ModuleForm): SealedMode? {
        val bundle = undrawn ?: return null
        return seals.preflight(fresh, bundle)?.let(::unopened) ?: SealedMode.Fallback(PrefillFallback.Fail)
    }

    /** «Open with fingerprint or face»: the first read's bundle again, only by the person's tap. */
    suspend fun openAgain() {
        val bundle = offered ?: return
        val form = form ?: return
        if (saving || !isDrawn || frozen == null || !canOpenAgain) return
        open(bundle, form).join()
    }

    /** The bundle can be opened again: it was, or the person cancelled the prompt. */
    val canOpenAgain: Boolean
        get() = sealedMode == SealedMode.Locked || sealedMode == SealedMode.Fallback(PrefillFallback.Cancel)

    private fun open(bundle: FormBundle, form: ModuleForm): Job {
        val before = sealedMode
        sealedMode = SealedMode.Opening
        return hub.launch {
            val after = try {
                val refused = seals.preflight(form, bundle)
                when {
                    refused != null -> unopened(refused)
                    // No prompt shows over an app that is not on the screen: the person asks for it, back at the form.
                    stopped -> SealedMode.Locked
                    else -> fill(form, seals.open(bundle))
                }
            } catch (e: DeviceKeyException) {
                when (e.error) {
                    DeviceKeyError.CANCELLED ->
                        if (before == SealedMode.Locked) before else SealedMode.Fallback(PrefillFallback.Cancel)
                    // The keys are not deleted here: a confirmation or «Notifications and calls» makes new ones.
                    DeviceKeyError.INVALIDATED, DeviceKeyError.NOT_ENROLLED, DeviceKeyError.UNSUPPORTED ->
                        SealedMode.Fallback(PrefillFallback.Gone)
                    DeviceKeyError.FAILED, DeviceKeyError.KEY_STORE -> SealedMode.Fallback(PrefillFallback.Fail)
                }
            } catch (e: CancellationException) {
                throw e
            } catch (_: Exception) {
                SealedMode.Fallback(PrefillFallback.Fail)
            }
            if (!closed) sealedMode = after
        }.also { openingJob = it }
    }

    private fun unopened(outcome: SealedPrefill.Outcome): SealedMode = when (outcome) {
        SealedPrefill.Outcome.NONE -> SealedMode.Plain
        SealedPrefill.Outcome.OTHER -> SealedMode.Fallback(PrefillFallback.Other)
        SealedPrefill.Outcome.GONE -> SealedMode.Fallback(PrefillFallback.Gone)
        SealedPrefill.Outcome.MISMATCH -> SealedMode.Fallback(PrefillFallback.Mismatch)
        SealedPrefill.Outcome.FAIL, SealedPrefill.Outcome.FILL -> SealedMode.Fallback(PrefillFallback.Fail)
    }

    /**
     * C2 to C5: the opened values are taken all or none, and a field the person typed into keeps its text. None where the
     * form or the app is gone.
     */
    private fun fill(form: ModuleForm, bundle: OpenedBundle): SealedMode {
        if (closed) return SealedMode.Plain
        // A read while the prompt was up brought a form this one is not ([dropOpened]).
        if (frozen == null) return SealedMode.Fallback(PrefillFallback.Fail)
        if (stopped) return SealedMode.Locked
        return when (val result = SealedPrefill.fill(form, moduleText, bundle)) {
            is SealedPrefill.Result.Refused -> unopened(result.outcome)
            is SealedPrefill.Result.Filled -> {
                // What the person typed before they asked for the saved values stays.
                values = values + result.values.filterKeys { it !in unsaved && values[it].orEmpty().isEmpty() }
                initialValues = initialValues + result.values
                opened = result.values.keys
                SealedMode.Prefilled
            }
        }
    }

    /** The opened values leave the fields, what they held at first included, and their inputs are made again. */
    private fun wipe() {
        keepUnsaved()
        val keys = opened + form?.deviceFieldKeys.orEmpty()
        fun Map<String, String>.wiped() = mapValues { (key, value) -> if (key in keys) "" else value }
        values = values.wiped()
        initialValues = initialValues.wiped()
        opened = emptySet()
        wipeCount++
    }

    /** The opened values are wiped; the texts the person changed stay. */
    private fun lock() {
        if (sealedMode != SealedMode.Prefilled) return
        wipe()
        sealedMode = SealedMode.Locked
    }

    /** A later read is refused or has another schema: what was opened is wiped, and nothing is opened into that form. */
    private fun dropOpened() {
        frozen = null
        if (sealedMode == SealedMode.Prefilled) wipe()
        if (sealedMode == SealedMode.Prefilled || canOpenAgain) sealedMode = SealedMode.Fallback(PrefillFallback.Fail)
    }

    /** The app is not in front any more (`ON_PAUSE`): the opened values are covered. */
    fun leaveFront() {
        away = true
    }

    /**
     * The form is not on the screen any more: the app is not (`ON_STOP`, the screen locking too), or another tab is in the
     * form's place. A rotation is neither. The opened values are wiped: nothing watches over them from now on.
     */
    fun leaveScreen() {
        away = true
        stopped = true
        lock()
    }

    /** The app is in front again (`ON_RESUME`). */
    fun enterFront() {
        away = false
        stopped = false
    }

    /** Every way the form closes: no value sealed to the device stays in memory, and a prompt still up fills nothing. */
    override fun close() {
        closed = true
        openingJob?.cancel()
        wipe()
        sealedMode = SealedMode.Plain
    }

    /** A bundle was offered and not opened: the module keeps what it stores while the sealed fields stay empty. */
    private val keepsSealedWhenEmpty: Boolean get() = sealedMode is SealedMode.Fallback && offered != null

    /** A submit would carry a bundle: even blanks are a value there, and replace what is stored. */
    private val filledSealed: Boolean get() = fields.any { it.sealsToDevice && values[it.key].orEmpty().isNotEmpty() }

    /**
     * The fields sealed to the device that are empty while another has a value, and may not be: a bundle replaces the stored
     * one whole, so what is left empty would be lost. Every empty one where the person cannot see what is stored (after a
     * bundle that was not opened, and in any form of a row: one with no text to prefill may have a stored bundle all the
     * same); where they can, only one the bundle filled, as one it never held stays as it was stored. And one whose new value
     * was lost before it was saved ([unsaved]).
     */
    private val missingSealed: Set<String>
        get() {
            val empty = fields.filter { it.sealsToDevice && !values[it.key].orEmpty().isFilled() }.map { it.key }.toSet()
            if (!filledSealed) return empty intersect unsaved
            return when (sealedMode) {
                is SealedMode.Fallback -> empty
                SealedMode.Plain -> if (opener.row.isNotEmpty()) empty else empty intersect unsaved
                SealedMode.Prefilled -> empty.filter { initialValues[it].orEmpty().isFilled() || it in unsaved }.toSet()
                SealedMode.Opening, SealedMode.Locked -> emptySet()
            }
        }

    /**
     * Never while the bundle is being opened or is locked; not with every opened field emptied (no bundle would mean "keep",
     * and the form looks emptied); and not with some of them filled where all are asked for ([missingSealed]).
     */
    private val sealedFieldsAllowSubmit: Boolean
        get() = when (sealedMode) {
            SealedMode.Opening, SealedMode.Locked -> false
            SealedMode.Prefilled -> filledSealed && missingSealed.isEmpty()
            SealedMode.Plain, is SealedMode.Fallback -> missingSealed.isEmpty()
        }

    /** What an empty field sealed to the device says inside its input. */
    enum class SealedPrompt { Required, Unchanged }

    /** The [SealedPrompt] of [field]; null: the input's own. */
    fun sealedPrompt(field: FormField): SealedPrompt? = when {
        !field.sealsToDevice -> null
        field.key in missingSealed -> SealedPrompt.Required
        keepsSealedWhenEmpty && !filledSealed -> SealedPrompt.Unchanged
        else -> null
    }

    /** The person changed the address that the opened values were saved for: they go to the new one. */
    fun urlChanged(field: FormField): Boolean =
        (sealedMode == SealedMode.Prefilled || sealedMode == SealedMode.Locked) && field.type == SetupFieldType.Text &&
            field.autocomplete == "url" && values[field.key].orEmpty() != moduleText[field.key].orEmpty()

    /** [field] holds an opened value that this phone draws masked whatever the form says. */
    fun forcesMask(field: FormField): Boolean = field.key in opened && field.key in maskedKeys

    /** [field] holds an opened value: nothing but the person's tap gives it the focus. */
    fun holdsOpened(field: FormField): Boolean = field.key in opened

    private fun show(next: Problem) {
        problem = next
        problemCount++
    }

    private fun isTooLong(field: FormField, value: String): Boolean = when (field.type) {
        // One sealed to the device is measured with the whole bundle.
        SetupFieldType.Sealed -> !field.sealsToDevice && Sealed.sealedBytes(value) > Sealed.MAX_SEALED_BYTES
        SetupFieldType.Textarea ->
            value.codePointCount(0, value.length) > MAX_TEXTAREA_CHARS || value.toByteArray().size > MAX_TEXTAREA_BYTES
        else -> false
    }

    /** A manifest text in the app's language (`pt-BR`, else `pt`, else English, else any). */
    private fun localized(text: LocalizedText?): String {
        if (text == null) return ""
        val primary = language.substringBefore('-')
        return text.values[language] ?: text.values[primary] ?: text.text(primary)
    }

    companion object {
        /** `contract.FormErrorKeyExpired`. */
        private const val KEY_EXPIRED = "key_expired"

        /** A code seen again within this time is the same showing of it. */
        private const val SAME_CODE_MS = 2_000L

        /** `contract.FormMaxTextarea` and `FormMaxTextareaBytes`. */
        private const val MAX_TEXTAREA_CHARS = 4000
        private const val MAX_TEXTAREA_BYTES = 4 * MAX_TEXTAREA_CHARS

        /**
         * The values to send: every field, a datetime as it is (RFC 3339) and a sealed one sealed to [key] for this form
         * and field (an empty one is ""). A field sealed to the device never goes here. Throws [SealException] (nothing
         * is sent then).
         */
        @Throws(SealException::class)
        fun payload(
            fields: List<FormField>,
            values: Map<String, String>,
            key: SealKey?,
            module: String,
            form: String,
            me: Me?,
        ): Map<String, String> {
            val out = LinkedHashMap<String, String>()
            val device = fields.filter { it.sealsToDevice }.map { it.key }.toSet()
            for (field in fields) {
                if (field.key in device) continue
                val value = values[field.key].orEmpty()
                out[field.key] = if (field.type == SetupFieldType.Sealed && value.isNotEmpty()) {
                    if (me == null) throw SealException(SealError.KEY)
                    val target = SealTarget(module, me.account.id, me.person.id, field.key, form)
                    Sealed.seal(value, key?.toSealKey(), target)
                } else {
                    value
                }
            }
            return out
        }

        private fun String.isFilled(): Boolean = trim { it.isWhitespace() }.isNotEmpty()
    }
}
