package familyhub.app.model

import androidx.compose.runtime.Stable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import familyhub.app.R
import familyhub.hubkit.client.HubError
import familyhub.hubkit.client.HubErrorCode
import familyhub.hubkit.confirm.ConfirmAnswerBody
import familyhub.hubkit.confirm.ConfirmApproval
import familyhub.hubkit.confirm.ConfirmCheckException
import familyhub.hubkit.confirm.ConfirmDecision
import familyhub.hubkit.confirm.ConfirmDocument
import familyhub.hubkit.confirm.ConfirmEngine
import familyhub.hubkit.confirm.ConfirmReason
import familyhub.hubkit.confirm.ConfirmRequest
import familyhub.hubkit.confirm.ConfirmSendOutcome
import familyhub.hubkit.confirm.ConfirmTrustException
import familyhub.hubkit.confirm.DeviceKeyError
import familyhub.hubkit.confirm.DeviceKeyException
import familyhub.hubkit.confirm.DeviceKeyRecord
import familyhub.hubkit.confirm.MintFacts
import familyhub.hubkit.confirm.OpenedBundle
import familyhub.hubkit.confirm.PendingConfirm
import familyhub.hubkit.confirm.ReceiverCode
import familyhub.hubkit.confirm.ReceiverPin
import familyhub.hubkit.confirm.ReceiverPinException
import familyhub.hubkit.confirm.ReceiverStatus
import familyhub.hubkit.confirm.TrustCheck
import familyhub.hubkit.confirm.UnlockedDeviceKeys
import familyhub.hubkit.push.CallRetry
import familyhub.hubkit.push.PushConfirmRef
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.delay
import java.text.Normalizer
import java.time.Duration
import java.time.Instant

/**
 * One confirmation on screen (`fh:ios/FamilyHub/Confirm/ConfirmSheetModel.swift`, family-hub v1.23.0), decided in one of
 * two ways:
 *
 * - **with this phone's keys** (`fh:docs/PUSH.md`, "On the phone"), when the request was sent to this phone: its document is
 *   read and checked first; «Approve» asks for the biometrics (after the trust step for a new receiver), then opens, checks,
 *   seals or shows, signs and sends; «Deny» sends an unsigned denial. A bundle this phone did not sign, a receiver whose
 *   key changed or does not check, and a mint it cannot make are refused at once, unsigned, and the person is told. A
 *   pairing is approved only when a code the person entered on this phone is its key's;
 * - **through the session** (`fh:docs/PUSH.md`, "Session routes"), when it was not: «Approve» is a write with a step-up where
 *   the hub lets the web approve it too, «Deny» one without.
 *
 * Read and changed on the main thread; Compose observes its fields.
 *
 * @param listed the entry of the person's list; null for a request opened by its push.
 * @param phone this phone's keys and what it trusts; null where it is no device of a hub.
 * @param ref a tapped push's confirmation, for a phone that still has the keys it was sent to; null: the session finds out.
 * @param read the document of [ref] the caller read and checked already: this very one is shown and signed, and never read
 *   again.
 * @param wait how long shown values stay; a test ends it itself.
 * @param settled called once the request is no longer open, however it ended.
 */
@Stable
class ConfirmSheetModel internal constructor(
    private val listed: PendingConfirm?,
    private val hub: ActiveHub,
    private val now: () -> Instant,
    private val phone: PhoneDevice? = null,
    private var ref: PushConfirmRef? = null,
    private val read: ConfirmDocument? = null,
    private val retry: CallRetry = CallRetry(now),
    private val wait: suspend (Duration) -> Unit = { delay(it.toMillis()) },
    private val settled: (String) -> Unit,
) {
    /** How it ended. */
    sealed interface Outcome {
        data object Approved : Outcome

        /** Approved, and sealed for the receiver of this name. */
        data class Sent(val receiver: String) : Outcome

        /** A pairing approved: the receiver of this name is trusted now. */
        data class Paired(val receiver: String) : Outcome

        /** Approved; the values were shown and are gone. */
        data object Shown : Outcome

        data object Denied : Outcome

        /** Refused by this phone. */
        data class Refused(val reason: ConfirmReason) : Outcome

        /** Refused by this phone because it did not save the data: somebody else sealed it to the phone. */
        data object Forged : Outcome

        /**
         * It had an answer before this one, or ended otherwise. [state] is what the hub says it came to (`approved`,
         * `denied`, `no_devices`, …); null when it did not say, or no longer knows the request.
         */
        data class Decided(val state: String?) : Outcome

        data object Expired : Outcome
    }

    enum class Problem {
        /** The document did not load, or is not the push's: [load] again. */
        LOAD,

        /** The hub did not take this phone's signed answer, after the retries. */
        SEND,

        /** The keys no longer work: another fingerprint or face was enrolled, or the screen lock was removed. */
        KEYS_GONE,

        /** This phone failed on its own (its trusted receivers, a signature): nothing was sent, [tryAgain]. */
        DEVICE,
    }

    sealed interface Phase {
        data object Loading : Phase

        /** The request, with «Approve» and «Deny». */
        data object Ready : Phase

        /** A new receiver: «Trust and Approve» or «Don't Trust». */
        data object Trusting : Phase

        /** The prompt, or the answer on its way. */
        data object Working : Phase

        /** The opened values are on screen until then. */
        data class Showing(val until: Instant) : Phase

        data class Done(val outcome: Outcome) : Phase

        /** The session's answer was not taken, or the hub did not say that it was: [tryAgain]. */
        data object NotSent : Phase

        data class Failed(val problem: Problem) : Phase
    }

    /** What the sheet draws of the request itself, from the list or from the checked document. */
    data class Facts(
        val moduleLabel: String,
        val title: String,
        val lines: List<String>,
        val code: String,
        val receiver: PendingConfirm.Receiver?,
    )

    /** Why the request cannot be approved here. */
    enum class DenyOnly { NO_KEYS, UNSUPPORTED, OTHER_DEVICE }

    /** Why a new receiver is warned about: the module already sends to one this phone trusts. */
    sealed interface TrustWarning {
        /** A trusted receiver of the module has the same name: the new one may pose as it. */
        data class SameName(val pin: ReceiverPin) : TrustWarning

        data object Another : TrustWarning
    }

    /** One shown value: the field's label, else its key. */
    data class Shown(val label: String, val value: String) {
        override fun toString(): String = "Shown($label)"
    }

    /** The hub's id of the request. */
    val id: String = listed?.id ?: ref!!.id

    var phase: Phase by mutableStateOf(if (phone == null) Phase.Ready else Phase.Loading)
        private set

    /** Null until something of the request is known. */
    var facts: Facts? by mutableStateOf(listed?.let { Facts(it.moduleLabel, it.title, it.lines, it.code, it.receiver) })
        private set

    /** The checked request, when this phone's keys decide it; null when the session does. */
    var checked: ConfirmRequest? by mutableStateOf(null)
        private set

    /** Where the receiver of [checked] stands with this phone. */
    var status: ReceiverStatus by mutableStateOf(ReceiverStatus.None)
        private set

    /** The receivers this phone already trusts for the module, for a new one's trust step and a pairing. */
    var trusted: List<ReceiverPin> by mutableStateOf(emptyList())
        private set

    /** What this phone will make and save, for a mint. */
    var mintFacts: MintFacts? by mutableStateOf(null)
        private set

    /** The values of [Phase.Showing]; empty in any other. */
    var shown: List<Shown> by mutableStateOf(emptyList())
        private set

    /** A pairing with no code kept from a form: the person scans or types it here ([enteredCode]). */
    var codeOnSheet: Boolean by mutableStateOf(false)
        private set

    /** What the person scanned or typed for a pairing. */
    var enteredCode: String by mutableStateOf("")

    /** Set where the session cannot approve the request, nor this phone's keys. */
    var denyOnly: DenyOnly? by mutableStateOf(DenyOnly.NO_KEYS.takeIf { listed?.approvable == false })
        private set

    /** The labels of the fields the request names, as this phone last read their form. */
    private var labels: Map<String, String> = emptyMap()

    private var record: DeviceKeyRecord? = null
    private val engine = phone?.let { ConfirmEngine(it.receivers, now) }

    /** The codes kept from a form when the pairing loaded: the approval is checked against the same ones. */
    private var keptCodes: List<String> = emptyList()

    /** The whole seconds left, rounded up; null when the end is not known or cannot be read. */
    var secondsLeft: Long? by mutableStateOf(null)
        private set

    private val expires: Instant? get() = checked?.expires ?: listed?.expires

    /**
     * The session's answers that went out with no word of what became of them. When the hub then says the request has one
     * of these answers, it is most likely this person's: the sheet does not blame another device for it. And the clock
     * alone does not call such a request expired, because the hub may have taken the answer in time.
     */
    private val unanswered = mutableSetOf<ConfirmDecision>()

    init {
        tick()
    }

    // What the sheet shows

    /** «Approve» is offered; otherwise the sheet says why not. */
    val canApprove: Boolean get() = checked != null || denyOnly == null

    /** «Approve» can be pressed: a pairing only once an entered code is its key's. */
    val isApprovable: Boolean get() = canApprove && (checked?.trust == null || trustCheck is TrustCheck.Matches)

    /** The person is deciding, or reads the values: another request does not take the sheet's place. */
    val isDeciding: Boolean
        get() = when (phase) {
            Phase.Ready, Phase.Trusting, Phase.Working, Phase.NotSent, is Phase.Showing -> true
            else -> false
        }

    private val codes: List<String>
        get() = if (codeOnSheet) listOf(ReceiverCode.normalized(enteredCode)).filter { it.isNotEmpty() } else keptCodes

    /** A pairing's key against the codes the person entered on this phone; null for any other request. */
    val trustCheck: TrustCheck? get() = checked?.let { engine?.trustCheck(it, codes) }

    /** What the person entered here is a whole code, and not this key's. */
    val isWrongEntry: Boolean
        get() = codeOnSheet && trustCheck is TrustCheck.Mismatch &&
            ReceiverCode.normalized(enteredCode).length >= ReceiverCode.LENGTH

    /** The warning about a new receiver, one of the same name first. */
    val trustWarning: TrustWarning?
        get() {
            val name = checked?.receiverName ?: return null
            if (trusted.isEmpty()) return null
            return trusted.firstOrNull { sameName(it.name, name) }?.let { TrustWarning.SameName(it) } ?: TrustWarning.Another
        }

    /** The label of a field of the request's form, as this phone last read it; null when it has not. */
    fun label(key: String): String? = labels[key]

    /**
     * The clock moved: the countdown, and the end of a request that waits for the person. An answer on its way is the
     * hub's to judge, and one that was not sent keeps saying so.
     */
    fun tick() {
        val expires = expires ?: return
        secondsLeft = secondsUntil(expires)
        if (secondsLeft == 0L && (phase == Phase.Ready || phase == Phase.Trusting)) {
            finish(if (unanswered.isEmpty()) Outcome.Expired else Outcome.Decided(null))
        }
    }

    /** The whole seconds until [end], rounded up; 0 once it came. */
    fun secondsUntil(end: Instant): Long {
        val left = Duration.between(now(), end)
        return if (left <= Duration.ZERO) 0 else left.plusMillis(999).seconds
    }

    // Loading

    /** Finds out who decides the request, and reads and checks its document when this phone's keys do. */
    suspend fun load() {
        val phone = phone ?: return
        if (phase != Phase.Loading && phase != Phase.Failed(Problem.LOAD)) return
        phase = Phase.Loading
        try {
            val push = ref
            if (push != null) {
                record = phone.confirmKeys(push.device)
                loaded(push, read ?: phone.publicApi.confirmation(push))
            } else {
                loadListed(phone)
            }
        } catch (e: CancellationException) {
            phase = Phase.Failed(Problem.LOAD)
            throw e
        } catch (e: Exception) {
            if ((e as? HubError)?.code == HubErrorCode.NotFound) finish(Outcome.Decided(null)) else phase = Phase.Failed(Problem.LOAD)
        }
    }

    private suspend fun loadListed(phone: PhoneDevice) {
        val request = listed ?: return
        val origin = hub.origin
        val person = hub.me?.person?.id
        val own = if (origin == null || person == null) null else phone.confirmKeys(origin, person)
        if (origin == null || person == null || own == null) {
            val none = person != null && origin != null && phone.keys(origin, person) == PhoneDevice.Keys.Unsupported
            return bySession(if (none) DenyOnly.UNSUPPORTED else DenyOnly.NO_KEYS)
        }
        // Keys that work no more decide nothing, and what the session may approve does not need them.
        if (request.approvable && phone.keys(origin, person) == PhoneDevice.Keys.Lost) return bySession(DenyOnly.NO_KEYS)
        val document = hub.call { it.confirmDocument(id, own.deviceId) }
        val cap = document.cap
        if (document.isOpen && cap.isNullOrEmpty()) return bySession(DenyOnly.OTHER_DEVICE)
        record = own
        loaded(PushConfirmRef(origin, id, own.deviceId, cap.orEmpty(), request.module), document)
    }

    /** The request was not sent to this phone's keys: the session decides it, as far as the hub lets it. */
    private fun bySession(otherwise: DenyOnly) {
        denyOnly = otherwise.takeIf { listed?.approvable == false }
        phase = Phase.Ready
        tick()
    }

    /** Checks the document, then refuses at once what this phone never approves. */
    private suspend fun loaded(from: PushConfirmRef, document: ConfirmDocument) {
        val request = try {
            ConfirmRequest.make(document, from)
        } catch (e: ConfirmCheckException) {
            val state = e.settled
            if (state != null) finish(Outcome.Decided(state)) else phase = Phase.Failed(Problem.LOAD)
            return
        }
        val phone = phone ?: return
        val engine = engine ?: return
        ref = from
        stand(request)
        val form = request.item.bundle?.form ?: request.item.mint?.form
        if (form != null) labels = phone.onWork { phone.labels.labels(from.origin, request.module, form) }
        if (request.trust != null) {
            keptCodes = phone.onWork { phone.codes.codes(from.origin, request.module, now()) }
            codeOnSheet = keptCodes.isEmpty()
        }
        mintFacts = engine.mintFacts(request)
        val name = request.receiverName
        facts = Facts(
            request.moduleLabel, request.item.title, request.item.lines, request.item.code,
            name?.let { PendingConfirm.Receiver(it, "") },
        )
        denyOnly = null
        checked = request
        phase = Phase.Ready
        tick()
        if (phase != Phase.Ready) return
        val keys = record
        val standing = status
        when {
            keys == null -> phase = Phase.Failed(Problem.LOAD)
            request.item.mint != null && mintFacts == null -> refuse(request, ConfirmReason.RULES)
            !engine.bundleSigned(request, keys.bundlePublic) -> refuse(request, ConfirmReason.OPEN, Outcome.Forged)
            standing is ReceiverStatus.Changed -> refuse(request, ConfirmReason.RECEIVER_CHANGED)
            standing == ReceiverStatus.BadKey -> refuse(request, ConfirmReason.RECEIVER_KEY)
        }
    }

    /** Where the receiver stands, and whom this phone trusts already. What cannot be read is [ReceiverStatus.Unknown]. */
    private suspend fun stand(request: ConfirmRequest) {
        val engine = engine ?: return
        val (standing, others) = phone!!.onWork {
            val standing = engine.status(request)
            try {
                standing to if (standing is ReceiverStatus.New || request.trust != null) engine.trusted(request) else emptyList()
            } catch (_: ReceiverPinException) {
                ReceiverStatus.Unknown to emptyList()
            }
        }
        status = standing
        trusted = others
    }

    /** A refusal this phone makes on its own, without a prompt: unsigned and final. */
    private suspend fun refuse(request: ConfirmRequest, reason: ConfirmReason, outcome: Outcome = Outcome.Refused(reason)) {
        phase = Phase.Working
        if (send(request, engine!!.unsigned(request, ConfirmDecision.FAILED, reason))) finish(outcome)
    }

    // Deciding

    /** «Approve»: with this phone's keys, after the trust step for a new receiver; else with the step-up the hub asks for. */
    suspend fun approve() {
        if (!isApprovable) return
        val request = checked ?: return approveBySession()
        tick()
        if (phase != Phase.Ready) return
        if (status == ReceiverStatus.Unknown) {
            phase = Phase.Working
            stand(request)
            when (status) {
                ReceiverStatus.Unknown -> {
                    phase = Phase.Failed(Problem.DEVICE)
                    return
                }
                is ReceiverStatus.Changed -> return refuse(request, ConfirmReason.RECEIVER_CHANGED)
                ReceiverStatus.BadKey -> return refuse(request, ConfirmReason.RECEIVER_KEY)
                else -> phase = Phase.Ready
            }
            // A pairing's warning is seen before anything is approved.
            if (request.trust != null && trustWarning != null) return
        }
        // A pairing is the trust itself, with no step of its own.
        if (status is ReceiverStatus.New && request.trust == null) {
            phase = Phase.Trusting
        } else {
            decideHere(request, trust = request.trust != null, back = Phase.Ready)
        }
    }

    /** «Trust and Approve». */
    suspend fun trust() {
        tick()
        val request = checked ?: return
        if (phase == Phase.Trusting) decideHere(request, trust = true, back = Phase.Trusting)
    }

    /** «Don't Trust»: denied, unsigned. */
    suspend fun distrust() {
        val request = checked ?: return
        if (phase != Phase.Trusting) return
        phase = Phase.Working
        if (send(request, engine!!.unsigned(request, ConfirmDecision.DENIED, ConfirmReason.UNTRUSTED))) finish(Outcome.Denied)
    }

    /** «Deny»: no prompt. */
    suspend fun deny() {
        val request = checked
        if (request == null) {
            decide(ConfirmDecision.DENIED) { hub.call { api -> sent(ConfirmDecision.DENIED) { api.denyConfirm(id) } } }
            return
        }
        tick()
        if (phase != Phase.Ready) return
        phase = Phase.Working
        if (send(request, engine!!.unsigned(request, ConfirmDecision.DENIED))) finish(Outcome.Denied)
    }

    /** «Try Again» after [Phase.NotSent] or [Problem.DEVICE]: back to the request. Nothing is sent until the person decides once more. */
    fun tryAgain() {
        if (phase != Phase.NotSent && phase != Phase.Failed(Problem.DEVICE)) return
        backTo(Phase.Ready)
    }

    private fun backTo(before: Phase) {
        phase = before
        tick()
    }

    // With this phone's keys

    /** The person left a prompt, or it did not recognise them: nothing was sent. */
    private class PromptDroppedException : Exception()

    /** The request ended while a prompt was up: nothing is sent. */
    private class TooLateException : Exception()

    /** One prompt, then the time left: the hub takes no approval decided after the end. */
    private suspend fun unlock(request: ConfirmRequest, record: DeviceKeyRecord, reason: String): UnlockedDeviceKeys {
        val keys = try {
            phone!!.unlock(record, reason)
        } catch (e: DeviceKeyException) {
            if (e.error == DeviceKeyError.CANCELLED || e.error == DeviceKeyError.FAILED) throw PromptDroppedException()
            throw e
        }
        if (now() >= request.expires) throw TooLateException()
        return keys
    }

    /**
     * The prompt, the engine's steps and the answer. An approval with values for a receiver asks twice: the key signs once
     * a prompt, and it signs the sealed values and then the decision over them.
     */
    private suspend fun decideHere(request: ConfirmRequest, trust: Boolean, back: Phase) {
        val phone = phone ?: return
        val record = record ?: return
        val entered = codes
        phase = Phase.Working
        val approval = try {
            val keys = unlock(request, record, hub.text(R.string.confirm_faceid, request.item.title))
            phone.onWork {
                engine!!.approve(request, keys, trust, entered, signBundle = { phone.signBundle(record, it) }) {
                    unlock(request, record, hub.text(R.string.android_confirm_again, request.receiverName.orEmpty()))
                }
            }
        } catch (_: PromptDroppedException) {
            return backTo(back)
        } catch (_: TooLateException) {
            return finish(Outcome.Expired)
        } catch (_: ConfirmTrustException) {
            return backTo(back)
        } catch (e: CancellationException) {
            backTo(back)
            throw e
        } catch (e: Exception) {
            // The keys stay in any case: without them every bundle sealed to this phone would be lost.
            val gone = (e as? DeviceKeyException)?.error == DeviceKeyError.INVALIDATED
            phase = Phase.Failed(if (gone) Problem.KEYS_GONE else Problem.DEVICE)
            return
        }
        if (send(request, approval.answer)) taken(request, record, approval, entered)
    }

    /** The hub took the answer: what it came to. */
    private suspend fun taken(request: ConfirmRequest, record: DeviceKeyRecord, approval: ConfirmApproval, entered: List<String>) {
        val answer = approval.answer
        val values = approval.shown
        val seconds = request.showSeconds
        val pair = request.trust
        val receiver = request.receiver
        when (answer.decision) {
            ConfirmDecision.APPROVED -> when {
                values != null && seconds != null -> show(values, Duration.ofSeconds(seconds.toLong()))
                pair != null -> {
                    val code = (engine!!.trustCheck(request, entered) as? TrustCheck.Matches)?.code
                    // A code kept from a form paired its receiver: it is used up.
                    if (!codeOnSheet && code != null) {
                        phone!!.onWork { phone.codes.consume(code, request.ref.origin, request.module, now()) }
                    }
                    finish(Outcome.Paired(pair.name))
                }
                receiver != null -> finish(Outcome.Sent(receiver.name))
                else -> finish(Outcome.Approved)
            }
            ConfirmDecision.DENIED -> finish(Outcome.Denied)
            ConfirmDecision.FAILED -> {
                val reason = ConfirmReason.entries.firstOrNull { it.wire == answer.reason } ?: ConfirmReason.OPEN
                val forged = reason == ConfirmReason.OPEN && !engine!!.bundleSigned(request, record.bundlePublic)
                finish(if (forged) Outcome.Forged else Outcome.Refused(reason))
            }
        }
    }

    /** Sends this phone's answer; whether the hub took it. What else it said is on the sheet then. */
    private suspend fun send(request: ConfirmRequest, answer: ConfirmAnswerBody): Boolean {
        val outcome = try {
            ConfirmEngine.send(answer, request, phone!!.publicApi, retry)
        } catch (e: CancellationException) {
            phase = Phase.Failed(Problem.SEND)
            throw e
        } catch (_: Exception) {
            phase = Phase.Failed(Problem.SEND)
            return false
        }
        when (outcome) {
            ConfirmSendOutcome.Taken -> return true
            is ConfirmSendOutcome.Decided -> finish(Outcome.Decided(outcome.state))
            ConfirmSendOutcome.Expired -> finish(Outcome.Expired)
        }
        return false
    }

    // Shown values

    private suspend fun show(bundle: OpenedBundle, time: Duration) {
        // The app left the screen while the answer was on its way: whoever comes back to it is not shown the values.
        if (away) return finish(Outcome.Shown)
        shown = (bundle.values.toSortedMap().toList() + bundle.bound.toSortedMap().toList())
            .map { (key, value) -> Shown(label(key) ?: key, value) }
        phase = Phase.Showing(now() + time)
        settled(id)
        try {
            wait(time)
        } finally {
            hideShown()
        }
    }

    /** The app is not in front, or the sheet closed: no values come on the screen. */
    private var away = false

    /** The app left the front or the sheet closed: the values are forgotten, and any that are still to come. */
    fun leaveFront() {
        away = true
        hideShown()
    }

    /** The app is in front again. */
    fun enterFront() {
        away = false
    }

    /** «Hide», the time is up or [leaveFront]: the values are forgotten. */
    fun hideShown() {
        shown = emptyList()
        if (phase is Phase.Showing) phase = Phase.Done(Outcome.Shown)
    }

    // Through the session

    private suspend fun approveBySession() = decide(ConfirmDecision.APPROVED) {
        hub.call(stepUp = hub.text(R.string.android_stepup_action_confirm, facts?.moduleLabel.orEmpty())) { api ->
            sent(ConfirmDecision.APPROVED) { api.approveConfirm(id) }
        }
    }

    /** Sends one answer, and keeps it in [unanswered] unless the hub said in its own words that it did not take it. */
    private suspend fun sent(decision: ConfirmDecision, send: suspend () -> Unit) {
        try {
            send()
        } catch (e: Exception) {
            if (e !is HubError || e.status !in 400..499) unanswered += decision
            throw e
        }
    }

    private suspend fun decide(decision: ConfirmDecision, send: suspend () -> Unit) {
        tick()
        if (phase != Phase.Ready) return
        phase = Phase.Working
        try {
            send()
            finish(if (decision == ConfirmDecision.APPROVED) Outcome.Approved else Outcome.Denied)
        } catch (_: ActionDroppedException) {
            // The person cancelled the prompt, or an alert already said why it failed: nothing was decided.
            backTo(Phase.Ready)
        } catch (e: CancellationException) {
            backTo(Phase.Ready)
            throw e
        } catch (e: HubError) {
            refused(e)
        } catch (_: Exception) {
            phase = Phase.NotSent
        }
    }

    private fun refused(error: HubError) {
        when (error.code) {
            HubErrorCode.Decided -> {
                val state = error.decidedState
                finish(
                    when {
                        unanswered.none { it.wire == state } -> Outcome.Decided(state)
                        state == ConfirmDecision.APPROVED.wire -> Outcome.Approved
                        else -> Outcome.Denied
                    },
                )
            }
            HubErrorCode.Expired -> finish(Outcome.Expired)
            HubErrorCode.NotFound -> finish(Outcome.Decided(null))
            // Only a device with keys approves it, whatever the list said: denying is what is left.
            HubErrorCode.DeviceRequired -> {
                denyOnly = if (phone == null || record == null) DenyOnly.NO_KEYS else DenyOnly.OTHER_DEVICE
                backTo(Phase.Ready)
            }
            else -> phase = Phase.NotSent
        }
    }

    private fun finish(outcome: Outcome) {
        phase = Phase.Done(outcome)
        settled(id)
    }

    companion object {
        private val number = Regex("(.+)-[0-9]+")

        /** What a reader does not see in a name: accents, and format characters (a name may hold U+200C and U+200D). */
        private val unseen = setOf(Character.NON_SPACING_MARK, Character.FORMAT)

        /**
         * Two receiver names a person would read as one: the same once spaces around them, case, accents, joiners
         * and full-width forms are set aside, and a number a service adds to a name that is taken (`macbook-pro-2`).
         */
        fun sameName(a: String, b: String): Boolean {
            fun plain(name: String) = Normalizer.normalize(name, Normalizer.Form.NFKD)
                .filterNot { Character.getType(it).toByte() in unseen }.trim().uppercase().lowercase()
            fun unnumbered(name: String) = number.matchEntire(name)?.groupValues?.get(1) ?: name
            val (x, y) = plain(a) to plain(b)
            return x == y || unnumbered(x) == unnumbered(y)
        }
    }
}
