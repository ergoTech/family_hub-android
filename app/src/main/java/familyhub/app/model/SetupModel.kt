package familyhub.app.model

import android.os.SystemClock
import androidx.compose.runtime.Stable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import familyhub.app.R
import familyhub.app.ui.services.ServicesFormat
import familyhub.hubkit.client.HubError
import familyhub.hubkit.client.HubErrorCode
import familyhub.hubkit.models.Me
import familyhub.hubkit.models.SetupCode
import familyhub.hubkit.models.SetupField
import familyhub.hubkit.models.SetupFieldType
import familyhub.hubkit.models.SetupState
import familyhub.hubkit.models.SetupStep
import familyhub.hubkit.sealed.SealError
import familyhub.hubkit.sealed.SealException
import familyhub.hubkit.sealed.SealKey
import familyhub.hubkit.sealed.SealTarget
import familyhub.hubkit.sealed.Sealed
import familyhub.hubkit.tabs.Autocomplete
import familyhub.hubkit.tabs.FieldRule
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.withContext

/**
 * C3's logic: a module's setup form, built from the module's own fields exactly as the web's `SetupSheet.tsx` builds it
 * (`fh:docs/CONTRACT.md`, "Setup"; `SetupForm.swift` of `fh:ios/FamilyHub/UI/Services/`, family-hub v1.11.0). Values are
 * never sent back by the hub, so every field starts empty; a field the service keeps says so in its placeholder, and an
 * empty field is left as it is. A module may split the form into steps: it names the step to show, and only that step's
 * filled fields are sent; once done it shows no form, only the reset, and halfway through it can start over. A sealed
 * field is encrypted on the phone to the module's key ([Sealed.seal]); its plaintext leaves the form as it is sent,
 * whatever happens next, and only its sealed form goes out. A `code` field shows a code the module gives
 * ([SetupState.codes]) and is never sent; a step of only such fields waits for something outside the hub: the page reads
 * the setup again every [SetupCode.WAIT_SECONDS] ([poll]) and offers «Check» ([check]), a read too
 * (`fh:docs/CONTRACT.md`, "Setup codes", family-hub v1.24.0).
 *
 * Read and changed on the main thread; Compose observes its fields.
 *
 * @param changed the services' caches follow every answer ([ServicesModel.setupChanged]).
 * @param now a monotonic clock in milliseconds that runs while the device sleeps.
 * @param quoting puts a name in its language's quotation marks (ICU on a device, a plain pair in a JVM test).
 */
@Stable
class SetupModel(
    val card: ServiceCard,
    val hub: ActiveHub,
    private val changed: suspend (SetupState) -> Unit,
    private val quoting: (text: String, language: String) -> String = ServicesFormat::quote,
    private val now: () -> Long = SystemClock::elapsedRealtime,
) {
    /** What the form says by itself, above the module's own problem. */
    enum class Notice {
        /** The module's key changed under a sealed value: type it again. */
        KeyExpired,

        /** The key can't be encrypted to: nothing was sent. */
        BadKey,
    }

    /** How a submit ended. */
    enum class Outcome {
        /** Saved and accepted: the page closes with «Settings saved». */
        Saved,

        /** Nothing to send: the page closes. */
        NothingToSend,

        /** The form stays: a next step, a problem, a cancelled step-up or an error. */
        Stays,
    }

    /** The three ways to clear a setup (every key ""). */
    enum class Clearing { Reset, SignOut, StartOver }

    /** `GET …/setup`; null while it loads. */
    var state: SetupState? by mutableStateOf(null)
        private set

    var loadError: Throwable? by mutableStateOf(null)
        private set

    /** What was typed, by field key. */
    var values: Map<String, String> by mutableStateOf(emptyMap())

    /** Required fields left empty, after a submit. */
    var missing: Set<String> by mutableStateOf(emptySet())
        private set

    /** Sealed fields too long to seal, after a submit. */
    var tooLong: Set<String> by mutableStateOf(emptySet())
        private set

    var notice: Notice? by mutableStateOf(null)
        private set

    var saving: Boolean by mutableStateOf(false)
        private set

    var clearing: Boolean by mutableStateOf(false)
        private set

    /** An error of the form's own action, for the screen's alert. */
    var error: Throwable? by mutableStateOf(null)

    /**
     * How long the page waits before its next read of a waiting step: [SetupCode.WAIT_SECONDS], or longer after the hub
     * said `rate_limited` with a `Retry-After` (setup reads share a per-minute budget with the status).
     */
    var nextPollSeconds: Int = SetupCode.WAIT_SECONDS
        private set

    /** When the setup was last answered, well or not, by [now]; null before the first answer. */
    private var readAt: Long? = null

    /** Until when (by [now]) the hub asked to wait after `rate_limited`. */
    private var pausedUntil = 0L

    /** The page was hidden since the last read: its next one is due at once. */
    private var hiddenSinceRead = false

    /**
     * How long a page that shows now waits for its first read of a waiting step: what is left of a `rate_limited` wait;
     * else nothing when it was hidden since the last read (`fh:docs/DESIGN.md`, "A waiting step"), and what is left of
     * [SetupCode.WAIT_SECONDS] when it was not (it has just been loaded).
     */
    val millisToNextRead: Long
        get() {
            val time = now()
            if (pausedUntil > time) return pausedUntil - time
            val last = readAt
            if (hiddenSinceRead || last == null) return 0
            return (last + SetupCode.WAIT_SECONDS * 1000L - time).coerceAtLeast(0)
        }

    /** The page's reads have stopped: it is hidden, covered or closed. */
    fun pageHidden() {
        hiddenSinceRead = true
    }

    private fun markRead() {
        readAt = now()
        hiddenSinceRead = false
    }

    /** The re-reads of a waiting step that failed in a row, a `rate_limited` one aside; a good answer starts it over. */
    private var pollFailures: Int by mutableStateOf(0)

    /**
     * The page has stopped reading the waiting step by itself after [MAX_POLL_FAILURES] failed reads in a row: it says it
     * could not refresh, and «Check» or its retry reads again. The code of the last good answer stays: only the module's
     * answer that the step changed takes it away.
     */
    val refreshFailed: Boolean get() = pollFailures >= MAX_POLL_FAILURES

    /** The step shown before the last answer, to start a fresh form on a new step. */
    private var shownStep: String? = null

    private val steps: List<SetupStep> get() = card.module?.setupSteps.orEmpty()
    private val language: String get() = hub.language()
    private val name: String get() = quoting(card.name(language), language)

    /** Types [text] into the field [key]. */
    fun type(key: String, text: String) {
        values = values + (key to text)
    }

    /** The step to show, for a stepped setup. */
    val at: SetupStepAt? get() = state?.let { SetupStepAt.of(steps, it.step) }

    /** A finished stepped setup has no form, only the done card and the reset. */
    val isFinishedSteps: Boolean
        get() {
            val state = state ?: return false
            return at != null && state.configured && state.error == null
        }

    /**
     * A waiting step: every field of it is a code the module shows. Nothing is typed there; the page reads the setup again
     * ([poll]) and offers «Check» ([check]) until the module moves on.
     */
    val isWaiting: Boolean
        get() = at != null && isDrawable && !isFinishedSteps && fields.isNotEmpty() && fields.all { it.type == SetupFieldType.Code }

    /** The code a code field shows; null while the module gives none (or one the app must not show). */
    fun code(field: SetupField): String? = state?.code(field.key)

    /** This step's fields (all of them without steps). */
    val fields: List<SetupField>
        get() {
            val all = state?.fields.orEmpty()
            val at = at ?: return all
            return all.filter { it.step == at.step.id }
        }

    /**
     * Every field of this step is one the app draws (`fh:docs/CONTRACT.md`, "What a client does not know, it does not
     * draw"), and the keys of every step are unique and of the key form: otherwise the page says "Update the app" and
     * nothing is sent.
     */
    val isDrawable: Boolean
        get() = FieldRule.isDrawable(fields) && FieldRule.validKeys(state?.fields.orEmpty().map { it.key }) &&
            // A code belongs to a stepped setup only (`contract.FieldCode`): without steps it is a contract this app does not know.
            (at != null || fields.none { it.type == SetupFieldType.Code })

    /** The configured setup offers the reset («Sign out» for a personal one); halfway through a stepped one, «Start over». */
    val offersReset: Boolean get() = state?.configured == true
    val offersStartOver: Boolean get() = state?.configured != true && (at?.index ?: 0) > 0

    /** The step's note: the freshest copy (the setup state's), else the manifest's. */
    val note: String?
        get() {
            val at = at ?: return null
            val text = (state?.note ?: at.step.note)?.text(language).orEmpty()
            return text.ifEmpty { null }
        }

    /**
     * The problem card's words: the form's own notice, else the module's error code in the manifest's words, else the
     * hub's own words for it, else the generic ones (the web's `setupErrorText`).
     */
    val problem: String?
        get() {
            if (notice == Notice.BadKey) return hub.text(R.string.setup_sealed_bad_key)
            val code = if (notice == Notice.KeyExpired) "key_expired" else state?.error
            if (code.isNullOrEmpty()) return null
            val given = if (code == state?.error) state?.errorText else null
            val manifest = (given ?: card.module?.setupErrors?.get(code))?.text(language).orEmpty()
            if (manifest.isNotEmpty()) return manifest
            return when (code) {
                "invalid_credentials" -> hub.text(R.string.setup_error_invalid_credentials)
                "key_expired" -> {
                    val sealed = fields.filter { it.type == SetupFieldType.Sealed }.map { quoting(label(it, language), language) }
                    hub.text(R.string.setup_error_key_expired, sealed.joinToString(", "))
                }
                else -> hub.text(R.string.setup_error_generic)
            }
        }

    // Reading

    /** Reads the setup afresh (each time the page opens, and after a key problem). */
    suspend fun load() {
        try {
            apply(hub.call { it.setup(card.id) })
            loadError = null
        } catch (_: ActionDroppedException) {
            // The hub is blocked or the session is gone: its own screen says so.
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            if (state == null) loadError = e
        }
    }

    /**
     * Reads the setup again while a waiting step is open (every [SetupCode.WAIT_SECONDS]), quietly: a failed read leaves the
     * page as it is, and the next one tries again, up to [MAX_POLL_FAILURES] in a row ([refreshFailed]). True when the
     * module has finished the setup meanwhile.
     */
    suspend fun poll(): Boolean {
        if (saving || clearing || !isWaiting || refreshFailed) return false
        val step = at?.step?.id
        val next = try {
            hub.call { it.setup(card.id) }
        } catch (e: CancellationException) {
            if (e is ActionDroppedException) return false
            throw e
        } catch (e: Exception) {
            markRead()
            // Too many reads is no problem of the setup: the page keeps waiting, as long as the hub asks.
            if (!waitAfter(e)) pollFailures++
            return false
        }
        // A «Check» or a clear that started meanwhile, or ended on another step, has the fresher answer.
        if (saving || clearing || at?.step?.id != step) return false
        // The page's reads end as it leaves the waiting step, which this answer may do, so the services' update is not
        // cut short with them.
        return withContext(NonCancellable) { took(next, step) }
    }

    /**
     * «Check» of a waiting step: reads the setup at once (`GET`, as the page's own re-reads: a read writes nothing, so it
     * needs no confirmation), and starts the page's re-reads again after [refreshFailed]. True when the module has
     * finished the setup: the page shows the done card in place, as after a re-read.
     */
    suspend fun check(): Boolean {
        if (state == null || saving || clearing || !isDrawable || !isWaiting) return false
        val step = at?.step?.id
        saving = true
        try {
            val next = try {
                hub.call { it.setup(card.id) }
            } catch (_: ActionDroppedException) {
                return false
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                markRead()
                // Too many reads is waiting a little longer, not a failure: the page's re-reads go on after the wait.
                if (waitAfter(e)) pollFailures = 0 else error = e
                return false
            }
            // A clear that started meanwhile, or ended on another step, has the fresher answer.
            if (clearing || at?.step?.id != step) return false
            return took(next, step)
        } finally {
            saving = false
        }
    }

    /** A good answer to a re-read of the waiting [step]; the services follow once the module has moved on (done, or another step). */
    private suspend fun took(next: SetupState, step: String?): Boolean {
        nextPollSeconds = SetupCode.WAIT_SECONDS
        pausedUntil = 0
        pollFailures = 0
        val changedState = next != state
        apply(next)
        if (changedState && (next.configured || at?.step?.id != step)) changed(next)
        return next.configured && next.error == null
    }

    /**
     * After a `rate_limited` answer the next read waits as long as the hub said (true); after any other, the usual time
     * (false).
     */
    private fun waitAfter(e: Exception): Boolean {
        val limited = (e as? HubError)?.takeIf { it.code == HubErrorCode.RateLimited } ?: run {
            nextPollSeconds = SetupCode.WAIT_SECONDS
            pausedUntil = 0
            return false
        }
        // Never shorter than a wait the hub asked for before, never longer than a minute (the budget's window).
        val asked = (limited.retryAfter ?: SetupCode.WAIT_SECONDS).coerceIn(SetupCode.WAIT_SECONDS, MAX_WAIT_SECONDS)
        nextPollSeconds = maxOf(nextPollSeconds, asked)
        pausedUntil = now() + nextPollSeconds * 1000L
        return true
    }

    /** A new state; a new step starts a fresh form. */
    private fun apply(next: SetupState) {
        markRead()
        state = next
        val step = at?.step?.id
        if (step != shownStep) {
            values = emptyMap()
            missing = emptySet()
            tooLong = emptySet()
            notice = null
            // A step reached again waits afresh: the failed reads of an earlier visit do not stop its re-reads.
            pollFailures = 0
            shownStep = step
        }
    }

    // Saving

    /** «Save» / «Next». */
    suspend fun submit(): Outcome {
        val state = state
        if (state == null || saving || !isDrawable) return Outcome.Stays
        val fields = fields
        fun filled(f: SetupField) = f.type != SetupFieldType.Code && !values[f.key].isNullOrBlankText()
        missing = fields.filter { it.type != SetupFieldType.Code && it.required && !it.set && !filled(it) }.map { it.key }.toSet()
        tooLong = fields.filter { it.type == SetupFieldType.Sealed && Sealed.sealedBytes(values[it.key].orEmpty()) > Sealed.MAX_SEALED_BYTES }
            .map { it.key }.toSet()
        if (missing.isNotEmpty() || tooLong.isNotEmpty()) return Outcome.Stays
        if (fields.none(::filled)) return Outcome.NothingToSend
        return send(fields, state)
    }

    /** Sends this step's filled fields, sealed where they are sealed, and takes the answer. */
    private suspend fun send(fields: List<SetupField>, state: SetupState): Outcome {
        notice = null
        // An address typed without a scheme gets `https://` (the field shows what is sent).
        val typed = values.toMutableMap()
        val shown = values.toMutableMap()
        for (f in fields) {
            val value = typed[f.key] ?: continue
            typed[f.key] = Autocomplete.normalized(value, f.type, f.autocomplete)
            if (f.type == SetupFieldType.Text) shown[f.key] = typed.getValue(f.key)
        }
        // A sealed value's plaintext leaves the form here, whatever happens next; only its sealed form goes out.
        for (f in fields) if (f.type == SetupFieldType.Sealed) shown.remove(f.key)
        values = shown
        val payload = try {
            payload(fields, typed, state.key?.toSealKey(), card.id, hub.me)
        } catch (_: SealException) {
            // No key, or one the app must not encrypt to: nothing is sent. A fresh state may bring a good one.
            notice = Notice.BadKey
            load()
            return Outcome.Stays
        }
        saving = true
        try {
            val next = try {
                hub.call(stepUp = hub.text(R.string.stepup_action_setup, name)) { it.putSetup(card.id, payload) }
            } catch (_: ActionDroppedException) {
                // The confirmation was cancelled: the form keeps what was typed (sealed values are gone already).
                return Outcome.Stays
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                error = e
                return Outcome.Stays
            }
            // Forget what was sent (values are never shown back); keep anything typed while the module was checking.
            values = values.filter { (key, value) -> typed[key] != value }
            apply(next)
            changed(next)
            if (next.error == "key_expired") {
                notice = Notice.KeyExpired
                load()
                return Outcome.Stays
            }
            return if (next.configured && next.error == null) Outcome.Saved else Outcome.Stays
        } finally {
            saving = false
        }
    }

    // Clearing

    /**
     * Sends every setup key "" (step-up): the reset, «Sign out» of a personal setup, or «Start over». True when it went
     * through; then a reset or a sign-out closes the page with its capsule.
     */
    suspend fun clear(how: Clearing): Boolean {
        val state = state
        if (state == null || clearing) return false
        clearing = true
        val action = when (how) {
            Clearing.Reset -> hub.text(R.string.stepup_action_reset, name)
            Clearing.SignOut -> hub.text(R.string.stepup_action_signout, name)
            Clearing.StartOver -> hub.text(R.string.stepup_action_start_over, name)
        }
        val blank = blankValues(state)
        return try {
            val next = hub.call(stepUp = action) { it.putSetup(card.id, blank) }
            apply(next)
            changed(next)
            true
        } catch (_: ActionDroppedException) {
            false
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            error = e
            false
        } finally {
            clearing = false
        }
    }

    /** The capsule after a reset or a sign-out. */
    fun clearedWords(how: Clearing): ServicesModel.Flash? = when (how) {
        Clearing.Reset -> ServicesModel.Flash.SetupReset(name)
        Clearing.SignOut -> ServicesModel.Flash.SignedOut(name)
        Clearing.StartOver -> null
    }

    companion object {
        /** The longest wait between two reads of a waiting step after `rate_limited`: the hub's budget is per minute. */
        const val MAX_WAIT_SECONDS = 60

        /** The failed re-reads of a waiting step in a row after which the page stops reading by itself. */
        const val MAX_POLL_FAILURES = 5

        /** The label of a field in the app's language (its key when the manifest gives none). */
        fun label(field: SetupField, language: String): String = field.label.text(language).ifEmpty { field.key }

        /**
         * The values of a disconnect: every setup key "", but a code's, which the module gives and a write never carries
         * (the hub refuses it).
         */
        fun blankValues(state: SetupState): Map<String, String> =
            state.fields.filter { it.type != SetupFieldType.Code }.associate { it.key to "" }

        /** The module's help line of a field in the app's language; null without one. */
        fun help(field: SetupField, language: String): String? = field.help?.text(language)?.ifEmpty { null }

        /**
         * The values to send for this step, sealed where the field is sealed: only the filled fields, and a sealed one
         * only in its sealed form. Throws [SealException] (nothing is sent then).
         */
        @Throws(SealException::class)
        fun payload(fields: List<SetupField>, values: Map<String, String>, key: SealKey?, module: String, me: Me?): Map<String, String> {
            val out = LinkedHashMap<String, String>()
            for (f in fields) {
                // A code is the module's own: never sent back.
                if (f.type == SetupFieldType.Code) continue
                val value = values[f.key]
                if (value == null || value.trim { it.isWhitespace() }.isEmpty()) continue
                if (f.type == SetupFieldType.Sealed) {
                    if (me == null) throw SealException(SealError.KEY)
                    val target = SealTarget(module = module, account = me.account.id, person = me.person.id, field = f.key)
                    out[f.key] = Sealed.seal(value, key, target)
                } else {
                    out[f.key] = value
                }
            }
            return out
        }

        private fun String?.isNullOrBlankText(): Boolean = this == null || this.trim { it.isWhitespace() }.isEmpty()
    }
}

/** The step a stepped setup shows, and where it stands among the module's steps (the web's `stepOf`). */
data class SetupStepAt(val step: SetupStep, val index: Int, val total: Int) {
    val isLast: Boolean get() = index == total - 1

    companion object {
        /** The step the module names, else the first; null for a form without steps. */
        fun of(steps: List<SetupStep>, current: String?): SetupStepAt? {
            if (steps.isEmpty()) return null
            val index = steps.indexOfFirst { it.id == current }.takeIf { it >= 0 } ?: 0
            return SetupStepAt(steps[index], index, steps.size)
        }
    }
}
