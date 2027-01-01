package familyhub.app.model

import androidx.compose.runtime.Stable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import familyhub.app.R
import familyhub.hubkit.client.HubError
import familyhub.hubkit.client.HubErrorCode
import familyhub.hubkit.models.LocalizedText
import familyhub.hubkit.models.Me
import familyhub.hubkit.models.SealKey
import familyhub.hubkit.models.SetupFieldType
import familyhub.hubkit.sealed.SealError
import familyhub.hubkit.sealed.SealException
import familyhub.hubkit.sealed.SealTarget
import familyhub.hubkit.sealed.Sealed
import familyhub.hubkit.tabs.Autocomplete
import familyhub.hubkit.tabs.FormDatetime
import familyhub.hubkit.tabs.FormField
import familyhub.hubkit.tabs.FormOption
import familyhub.hubkit.tabs.FormRequest
import familyhub.hubkit.tabs.ModuleForm
import familyhub.hubkit.tabs.TabActionRequest
import familyhub.hubkit.tabs.TabActionResult
import kotlinx.coroutines.CancellationException

/**
 * A module's form (`fh:docs/CONTRACT.md`, "Forms"), opened by an action of its tab: read from the hub with the action
 * that opened it (the module's key, prefill and notice) and sent back; the module answers like a tab action
 * (`fh:ios/FamilyHub/UI/ModuleTabs/ModuleFormModel.swift`, family-hub v1.16.0). The rules of the web's `FormSheet`:
 * every field is sent (a datetime as RFC 3339 with the offset, a sealed one only sealed, with the form's own label), the
 * submit waits for the required fields, a refusal shows at the field it names, and `key_expired` reads the form again
 * for the new key and sends once more.
 *
 * A form with a field sealed to the person's own device is not filled here yet (blocker B2): nothing of it is sent.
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
) {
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
    val scanField: FormField? get() = if (isDrawable && !needsIPhone) form?.scanLayoutField else null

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
    }

    /**
     * Types [text] into [field] as its input was drawn. An input drawn for a plain field may outlive a read that made the
     * field `pins: receiver` by a moment, and holds the module's text ([replace]): what it says is not taken.
     */
    fun type(field: FormField, text: String) {
        if (fields.any { it.key == field.key && it.pinsReceiver == field.pinsReceiver }) type(field.key, text)
    }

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

    /** A field sealed to the person's own device: the form says to fill it on the iPhone, and nothing is sent. */
    val needsIPhone: Boolean get() = isDrawable && form?.sealsToDevice == true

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

    /** Every required field has a value. */
    private val isComplete: Boolean get() = fields.all { !it.required || values[it.key].orEmpty().isFilled() }

    /** Something differs from what the form brought: closing asks first. */
    val isDirty: Boolean
        get() = form != null && (values.keys + initialValues.keys).any { values[it].orEmpty() != initialValues[it].orEmpty() }

    /** An edit form: opened for a row, with the module's prefill of it. Its submit waits until something changed. */
    val isEdit: Boolean get() = opener.row.isNotEmpty() && initialValues.values.any { it.isNotEmpty() }

    val canSubmit: Boolean
        get() = form != null && !pinsDropped && isDrawable && !needsIPhone && isComplete && !saving && (!isEdit || isDirty)

    // Reading

    /**
     * Reads the form. The first answer fills the fields with the module's prefill; a later one (a new key) keeps what is
     * in them, as [replace] says.
     */
    suspend fun load() {
        try {
            val fresh = read()
            if (form == null) {
                values = prefill(fresh)
                initialValues = values
                form = fresh
            } else {
                replace(fresh)
            }
            loadError = null
            // For a confirmation that names this form's fields.
            hub.confirms.keepLabels(fresh.fields.associate { it.key to label(it) }, moduleId, formId)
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
        val pins = fresh.fields.filter { it.pinsReceiver }.map { it.key }.toSet()
        pinsDropped = !hub.confirms.checkPins(pins, moduleId, formId)
        return fresh
    }

    /**
     * Puts a form read again in the place of the one on the screen. What is in the fields stays, except in a field that
     * was not `pins: receiver` and now is: the module's prefill may be there, and a receiver's code is only what the
     * person enters in a field shown as such. It starts empty, for [resumeScan] too. True when there is such a field.
     */
    private fun replace(fresh: ModuleForm): Boolean {
        val shown = fields.filter { it.pinsReceiver }.map { it.key }.toSet()
        val emptied = fresh.fields.filter { it.pinsReceiver && it.key !in shown }.associate { it.key to "" }
        values = values + emptied
        initialValues = initialValues + emptied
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
        try {
            // An address typed without a scheme gets `https://` before anything is sealed (the field shows what is sent).
            val typed = values.toMutableMap()
            val shown = values.toMutableMap()
            for (field in fields) {
                val value = typed[field.key] ?: continue
                typed[field.key] = Autocomplete.normalized(value, field.type, field.autocomplete)
                if (field.type == SetupFieldType.Text) shown[field.key] = typed.getValue(field.key)
            }
            // A sealed value's plaintext leaves the fields here, whatever happens next. It lives on in this call only, so
            // that a key the module replaced meanwhile is answered once with the new key without typing again.
            for (field in fields) if (field.type == SetupFieldType.Sealed) shown.remove(field.key)
            values = shown
            return send(form, typed)
        } finally {
            saving = false
        }
    }

    /** Sends what was [typed] into [sent], the form that was on the screen at the submit. */
    private suspend fun send(sent: ModuleForm, typed: Map<String, String>): Outcome {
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
                val request = FormRequest(payload, opener)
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
                        // A form that now needs what this app cannot do is shown as such, and nothing more is sent.
                        if (pinsDropped || !fresh.isDrawable || fresh.sealsToDevice) return Outcome.Stays
                        // A code is asked for now that the person has not entered: nothing is sent without it.
                        if (emptied) {
                            show(Problem(null, e.refusal ?: hub.text(R.string.setup_error_generic)))
                            return Outcome.Stays
                        }
                        key = fresh.key
                    }
                    e.code == HubErrorCode.FormRefused -> {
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

    private fun show(next: Problem) {
        problem = next
        problemCount++
    }

    private fun isTooLong(field: FormField, value: String): Boolean = when (field.type) {
        SetupFieldType.Sealed -> Sealed.sealedBytes(value) > Sealed.MAX_SEALED_BYTES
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
