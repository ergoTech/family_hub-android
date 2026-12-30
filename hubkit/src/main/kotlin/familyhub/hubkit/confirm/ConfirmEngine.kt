package familyhub.hubkit.confirm

import familyhub.hubkit.client.HubError
import familyhub.hubkit.client.HubErrorCode
import familyhub.hubkit.push.CallRetry
import familyhub.hubkit.push.PushConfirmRef
import familyhub.hubkit.push.PushPublicApi
import java.net.URI
import java.net.URISyntaxException
import java.time.Duration
import java.time.Instant

// What the phone does with a confirmation (docs/PUSH.md, "Confirmations", "On the phone"), without any UI: check the
// document against the push, say where the receiver stands (new, pinned, changed), and after the person's biometrics
// open, check, re-seal or show, and sign.
//
// Ported from ios/HubKit/Sources/HubKit/Confirm/ConfirmEngine.swift (family-hub v1.23.0). One difference: an approval
// that carries an envelope takes two signatures, and on Android one prompt authorizes one ([UnlockedDeviceKeys]), so
// [ConfirmEngine.approve] asks for a second prompt there.

/** Why a confirmation's document cannot be shown. */
class ConfirmCheckException(
    /** It is settled already: how it ended. Null: its hub, id or module is not the push's, or it holds no confirmation. */
    val settled: String?,
) : Exception(settled ?: "mismatch")

/** A confirmation checked against the push, or the banner, that opened it: what the sheet shows and the phone signs. */
class ConfirmRequest private constructor(
    /** Where the answer goes: the hub, the route id, this device and its capability. */
    val ref: PushConfirmRef,
    /** The hub's public URL, as hashed. */
    val hub: String,
    val module: String,
    /** The hub's name of the module: the sheet's sender, never the module's own words. */
    val moduleName: String,
    /** The module's item exactly as the hub took it. */
    val item: ConfirmItem,
    /** SHA-256 of the request tuple. */
    val requestHash: ByteArray,
    val expires: Instant,
) {
    /** The receiver of the bundle or of the mint. */
    val receiver: ConfirmReceiver? get() = item.bundle?.receiver ?: item.mint?.receiver

    /** The receiver to pin, for a pairing. */
    val trust: ConfirmTrust? get() = item.trust.takeIf { item.bundle == null && item.mint == null }

    /** The name of the receiver the request is about. */
    val receiverName: String? get() = receiver?.name ?: trust?.name

    /** For `show`: how many seconds the values show. */
    val showSeconds: Int? get() = item.bundle?.show?.takeIf { it > 0 }?.coerceAtMost(MAX_SHOW_SECONDS)

    /** The bundle's expected values in byte order of the keys. */
    val expected: List<Pair<String, String>>
        get() = ConfirmFormat.sortedEntries(item.bundle?.expect.orEmpty()).map { it.key to it.value }

    /** The deadline of the answer's retries: the hub takes one for 15 s after `expires_at`. */
    val answerDeadline: Instant get() = expires + ANSWER_GRACE

    /** How the app names the module wherever a confirmation shows: `Vault · vault`. */
    val moduleLabel: String get() = ConfirmFormat.moduleLabel(moduleName, module)

    companion object {
        private const val MAX_SHOW_SECONDS = 30
        private val ANSWER_GRACE: Duration = Duration.ofSeconds(15)

        /**
         * Step 1: the [document] is open, names the hub of the device entry, the push's id and module, and holds a
         * confirmation whose `expires_at` reads and which can be hashed.
         *
         * @throws ConfirmCheckException when it does not.
         */
        fun make(document: ConfirmDocument, ref: PushConfirmRef): ConfirmRequest {
            if (!document.isOpen) throw ConfirmCheckException(document.state)
            val module = document.module.orEmpty()
            val item = document.item
            val expires = item?.expires
            val fits = document.hub == ref.origin.string && document.id == ref.id && module.isNotEmpty() &&
                (ref.module == null || ref.module == module)
            if (!fits || item == null || item.kind != ConfirmItem.KIND || expires == null) throw ConfirmCheckException(null)
            val hash = try {
                ConfirmCrypto.requestHash(ref.origin.string, module, item)
            } catch (_: ConfirmException) {
                throw ConfirmCheckException(null)
            }
            return ConfirmRequest(ref, ref.origin.string, module, document.moduleName ?: module, item, hash, expires)
        }
    }
}

/** Where a request's receiver stands with this phone. */
sealed interface ReceiverStatus {
    /** No receiver: nothing is re-sealed. */
    data object None : ReceiverStatus

    /** Never seen: the person trusts it first, in a step of its own. */
    data class New(val fingerprint: String) : ReceiverStatus

    /** Pinned with this identity key. */
    data class Pinned(val fingerprint: String, val since: Instant) : ReceiverStatus

    /** Pinned with another identity key: refused (`failed`/`receiver_changed`), and the person is told. */
    data class Changed(val pinned: String, val offered: String) : ReceiverStatus

    /** Its short-lived key is expired, too long-lived or not signed by its identity (`failed`/`receiver_key`). */
    data object BadKey : ReceiverStatus

    /**
     * The pins could not be read: where the receiver stands is not known, so nothing is approved until a read works. Never
     * taken for [New].
     */
    data object Unknown : ReceiverStatus
}

/**
 * How a pairing's receiver key compares with the codes the person entered on this phone: kept from a form
 * ([KeptReceiverCodes]), or scanned or typed on the sheet itself. Only a match is ever approved: there is no comparison by
 * eye.
 */
sealed interface TrustCheck {
    /** An entered code is the key's fingerprint. */
    data class Matches(val code: String) : TrustCheck

    /** Codes were entered and none is the key's fingerprint. Never approved. */
    data class Mismatch(val fingerprint: String) : TrustCheck

    /** Nothing entered yet: the person scans or types the receiver's code on the sheet. Never approved as it is. */
    data object NeedsCode : TrustCheck
}

/** A pairing was not approved, with nothing sent: the key is not the one entered, or ([needsCode]) no code was entered. */
class ConfirmTrustException(val needsCode: Boolean) : Exception(if (needsCode) "needs a code" else "another key")

/**
 * What the sheet of a mint lists above the module's own title: the texts bound in (a web address first: the site the
 * bundle is for) and the given values as they are, then each generated field with its length.
 */
data class MintFacts(val given: List<Given>, val made: List<Made>) {
    data class Given(
        val key: String,
        val value: String,
        /** A bound text that is a web address: the site the bundle is for. */
        val isWebsite: Boolean = false,
    ) {
        /**
         * The value as the sheet shows it: in full, with the zero-width joiner and non-joiner (which the hub lets through,
         * invisible otherwise) written out, so that what is shown is all there is.
         */
        val shown: String get() = value.replace("\u200C", "<U+200C>").replace("\u200D", "<U+200D>")
    }

    /** [length] is how many characters this phone will make. */
    data class Made(val key: String, val length: Int)

    companion object {
        /** A field key as a plain word, for a form whose labels this phone has not kept: `new_login` → `New login`. */
        fun plainKey(key: String): String = key.replace('_', ' ').replaceFirstChar { it.uppercaseChar() }

        /** http or https, with a host, also one [URI] itself cannot name (in Cyrillic, or with an underscore). */
        internal fun isWebAddress(text: String): Boolean = try {
            val uri = URI(text)
            val host = uri.rawAuthority.orEmpty().substringAfterLast('@').substringBefore(':')
            uri.scheme?.lowercase() in listOf("http", "https") && host.isNotEmpty()
        } catch (_: URISyntaxException) {
            false
        }
    }
}

/** What an approval came to. */
class ConfirmApproval(
    /** The answer to send. */
    val answer: ConfirmAnswerBody,
    /** For `show`, the bundle's values; the caller shows them for [ConfirmRequest.showSeconds] at most, then drops them. */
    val shown: OpenedBundle? = null,
)

/** How an answer was taken. */
sealed interface ConfirmSendOutcome {
    data object Taken : ConfirmSendOutcome

    /** Another device or the web decided first: how. */
    data class Decided(val state: String) : ConfirmSendOutcome
    data object Expired : ConfirmSendOutcome
}

/**
 * The phone's steps.
 *
 * @param random a new random source for each mint's values.
 * @param patternBudget how long a mint's pattern checks may take in all; past it the mint ends `failed`/`rules` before
 *   anything is sealed.
 */
class ConfirmEngine(
    private val pins: ReceiverPinStore,
    private val now: () -> Instant = Instant::now,
    private val random: () -> RandomSource = ::SystemRandomSource,
    private val patternBudget: Duration = Duration.ofMillis(200),
) {
    /**
     * A mint's checks before the prompt: the item passes this phone's copy of the hub's rules and every generate rule
     * leaves a length. Null when either fails, or the request has no mint: the phone then answers `failed`/`rules`.
     */
    fun mintFacts(request: ConfirmRequest): MintFacts? {
        val mint = request.item.mint ?: return null
        if (!mint.allows(request.item)) return null
        val made = try {
            ConfirmFormat.sortedEntries(mint.generate).map { MintFacts.Made(it.key, PasswordGenerator.length(it.value)) }
        } catch (_: PasswordRulesException) {
            return null
        }
        val bound = ConfirmFormat.sortedEntries(mint.bound)
            .map { MintFacts.Given(it.key, it.value, isWebsite = MintFacts.isWebAddress(it.value)) }
        val values = ConfirmFormat.sortedEntries(mint.values).map { MintFacts.Given(it.key, it.value) }
        return MintFacts(bound.sortedByDescending { it.isWebsite } + values, made)
    }

    /** Where the receiver stands: its key checked now, its pin looked up. For a pairing, the receiver to pin. */
    fun status(request: ConfirmRequest): ReceiverStatus {
        val receiver = request.receiver
        val trust = request.trust
        val id = receiver?.id ?: trust?.id ?: return ReceiverStatus.None
        val identity = receiver?.identity ?: trust!!.identity
        val offered = try {
            if (receiver != null) checkedKey(request, receiver)
            ConfirmFormat.fingerprint(ConfirmFormat.decodeKey(identity))
        } catch (_: ConfirmException) {
            return ReceiverStatus.BadKey
        }
        val pin = try {
            pins.pin(request.ref.origin, request.module, id)
        } catch (_: ReceiverPinException) {
            return ReceiverStatus.Unknown
        }
        return when {
            pin == null -> ReceiverStatus.New(offered)
            pin.identity != identity -> ReceiverStatus.Changed(pin.fingerprint, offered)
            else -> ReceiverStatus.Pinned(offered, pin.pinnedAt)
        }
    }

    /** The receiver's short-lived key, checked now: 65 bytes. */
    private fun checkedKey(request: ConfirmRequest, receiver: ConfirmReceiver): ByteArray =
        ConfirmCrypto.checkReceiverKey(request.hub, request.module, receiver, now()).key

    /**
     * A pairing's key against the codes the person entered on this phone for the module ([kept], normalised). Null for any
     * other request, and for a key that is none.
     */
    fun trustCheck(request: ConfirmRequest, kept: List<String>): TrustCheck? {
        val code = request.trust?.let { ReceiverCode.of(it.identity) } ?: return null
        return when {
            code in kept -> TrustCheck.Matches(code)
            kept.isEmpty() -> TrustCheck.NeedsCode
            else -> TrustCheck.Mismatch(ReceiverCode.grouped(code))
        }
    }

    /**
     * The receivers this phone already trusts for the request's module on its hub, other than the request's own, by name.
     *
     * @throws ReceiverPinException when the pins cannot be read.
     */
    fun trusted(request: ConfirmRequest): List<ReceiverPin> {
        val own = request.receiver?.id ?: request.trust?.id
        return pins.pins(request.ref.origin)
            .filter { it.module == request.module && it.receiver != own }
            .sortedWith(compareBy({ it.name }, { it.receiver }))
    }

    /**
     * The request's bundle carries this phone's own signature (its bundle key [bundleKey]) for the item's hub, module,
     * account, person and form; true without a bundle. One that anyone else sealed from the public agree key is refused
     * (`failed`/`open`) before anything is opened.
     */
    fun bundleSigned(request: ConfirmRequest, bundleKey: ByteArray): Boolean {
        val bundle = request.item.bundle ?: return true
        return try {
            DeviceBundle.parse(bundle.value).verify(bundleKey, binding(request, bundle.form))
            true
        } catch (_: ConfirmException) {
            false
        }
    }

    private fun binding(request: ConfirmRequest, form: String) =
        BundleBinding(request.hub, request.module, request.item.account, request.item.person, form)

    /** A denial or a failure that needs no prompt. */
    fun unsigned(request: ConfirmRequest, decision: ConfirmDecision, reason: ConfirmReason? = null) = ConfirmAnswerBody(
        cap = request.ref.cap, device = request.ref.device, decision = decision, reason = reason?.wire.orEmpty(),
        decidedAt = now().toEpochMilli(),
    )

    /**
     * Step 3, after one prompt ([keys]): refuses a bundle this phone did not sign (`failed`/`open`), checks the receiver's
     * key and its pin, opens the bundle, checks `expect`, then seals the envelope for the receiver, or hands the values
     * back for `show`; signs the decision. Every refusal here is a signed answer with its reason.
     *
     * An approval with an envelope signs twice, the envelope and then the decision over it. The one signature of [keys] is
     * the envelope's; [again] asks the person for the second one, with nothing sent yet: what it throws (they cancelled,
     * say) passes through, and nothing is sent. Every other answer takes one signature and never calls it.
     *
     * A new receiver is pinned only when the person trusted it ([trust]; else the answer is `denied`/`untrusted`) and only
     * once the approval is signed. A pairing is approved only when one of the codes the person entered on this phone
     * ([kept]) is its key's fingerprint.
     *
     * A mint is checked again ([mintFacts]; else `failed`/`rules`); then this phone makes each value, seals them with the
     * given values and the bound texts as a new bundle of the mint's form to its own key, signed through [signBundle], and
     * seals the same values into the envelope for a receiver. The values it made are never handed back.
     *
     * @throws ReceiverPinException the pins cannot be read or written: nothing to send, the person tries again.
     * @throws ConfirmTrustException a pairing whose code was not entered, or is another one: nothing to send.
     * @throws DeviceKeyException the keys refused: nothing to send. Only [DeviceKeyError.INVALIDATED] says they are gone.
     */
    suspend fun approve(
        request: ConfirmRequest,
        keys: UnlockedDeviceKeys,
        trust: Boolean,
        kept: List<String> = emptyList(),
        signBundle: ((ByteArray) -> ByteArray)? = null,
        again: suspend () -> UnlockedDeviceKeys,
    ): ConfirmApproval {
        val signing = Signing(request, keys, now().toEpochMilli(), again)
        return try {
            when {
                request.item.mint != null -> ConfirmApproval(mint(signing, request.item.mint, trust, signBundle))
                request.item.bundle != null -> bundle(signing, request.item.bundle, trust)
                else -> ConfirmApproval(pairOrPlain(signing, trust, kept))
            }
        } catch (e: Refusal) {
            ConfirmApproval(signing.answer(e.decision, e.reason))
        }
    }

    /** A signed answer that is no approval, thrown out of the steps before anything was signed. */
    private class Refusal(val decision: ConfirmDecision, val reason: ConfirmReason) : Exception(reason.wire)

    private fun failed(reason: ConfirmReason) = Refusal(ConfirmDecision.FAILED, reason)

    /** One answer's signatures: at most the envelope's and then the decision's, one prompt each. */
    private class Signing(
        val request: ConfirmRequest,
        val keys: UnlockedDeviceKeys,
        /** When the person approved, for the envelope and the decision alike. */
        val at: Long,
        private val again: suspend () -> UnlockedDeviceKeys,
    ) {
        suspend fun answer(
            decision: ConfirmDecision,
            reason: ConfirmReason? = null,
            envelope: String? = null,
            bundle: String? = null,
        ): ConfirmAnswerBody {
            val deviceKey = ConfirmFormat.kid(keys.signPublic)
            val statement = ConfirmCrypto.decisionStatement(
                request.requestHash, decision, reason?.wire.orEmpty(), deviceKey, at, envelope,
                mint = request.item.mint != null, bundle = bundle,
            )
            val signer = if (envelope == null) keys else again()
            if (!signer.signPublic.contentEquals(keys.signPublic)) throw DeviceKeyException(DeviceKeyError.FAILED)
            return ConfirmAnswerBody(
                cap = request.ref.cap, device = request.ref.device, decision = decision, reason = reason?.wire.orEmpty(),
                decidedAt = at, deviceKey = deviceKey, envelope = envelope, bundle = bundle,
                sig = ConfirmFormat.encode(signer.sign(statement)),
            )
        }
    }

    private suspend fun pairOrPlain(signing: Signing, trust: Boolean, kept: List<String>): ConfirmAnswerBody {
        val request = signing.request
        val pair = request.trust ?: return signing.answer(ConfirmDecision.APPROVED)
        when (trustCheck(request, kept)) {
            is TrustCheck.Matches -> Unit
            is TrustCheck.Mismatch -> throw ConfirmTrustException(needsCode = false)
            TrustCheck.NeedsCode -> throw ConfirmTrustException(needsCode = true)
            null -> throw failed(ConfirmReason.RECEIVER_KEY)
        }
        val pin = newPin(request, pair.id, pair.identity, pair.name, trust)
        return signing.answer(ConfirmDecision.APPROVED).also { pin?.let(pins::save) }
    }

    private suspend fun bundle(signing: Signing, bundle: ConfirmBundleRef, trust: Boolean): ConfirmApproval {
        val request = signing.request
        if (!bundleSigned(request, signing.keys.bundlePublic)) throw failed(ConfirmReason.OPEN)
        val receiver = bundle.receiver?.let { receiver(request, it, trust) }
        val opened = try {
            signing.keys.open(DeviceBundle.parse(bundle.value), binding(request, bundle.form))
        } catch (_: ConfirmException) {
            throw failed(ConfirmReason.OPEN)
        }
        if (!ConfirmCrypto.expectHolds(bundle.expect, opened.bound)) throw failed(ConfirmReason.MISMATCH)
        if (receiver == null) return ConfirmApproval(signing.answer(ConfirmDecision.APPROVED), shown = opened)
        val envelope = seal(signing, receiver, bundle.context, opened, mint = false)
        val answer = signing.answer(ConfirmDecision.APPROVED, envelope = envelope)
        // Trusted only now that the values opened, matched and were sealed for it.
        receiver.newPin?.let(pins::save)
        return ConfirmApproval(answer)
    }

    private suspend fun mint(
        signing: Signing,
        mint: ConfirmMint,
        trust: Boolean,
        signBundle: ((ByteArray) -> ByteArray)?,
    ): ConfirmAnswerBody {
        val request = signing.request
        if (mintFacts(request) == null) throw failed(ConfirmReason.RULES)
        val receiver = mint.receiver?.let { receiver(request, it, trust) }
        // Without the bundle key nothing can be saved: nothing is made or sent.
        if (signBundle == null) throw DeviceKeyException(DeviceKeyError.UNSUPPORTED)
        val made = OpenedBundle(mint.values + generated(mint), mint.bound.filterValues { it.isNotEmpty() })
        val bundle = try {
            DeviceBundle.seal(made.values, made.bound, signing.keys.agreePublic, binding(request, mint.form), signBundle)
        } catch (e: ConfirmException) {
            throw failed(if (e.error == ConfirmError.TOO_LARGE) ConfirmReason.TOO_LARGE else ConfirmReason.RULES)
        }
        // Marked as a mint's, so the receiver never takes the module's context alone for where fresh values may go.
        val envelope = receiver?.let { seal(signing, it, mint.context, made, mint = true) }
        val answer = signing.answer(ConfirmDecision.APPROVED, envelope = envelope, bundle = bundle)
        receiver?.newPin?.let(pins::save)
        return answer
    }

    /** One random source for the mint's values, in byte order of the keys; their pattern checks share one time budget. */
    private fun generated(mint: ConfirmMint): Map<String, String> {
        val source = random()
        val start = System.nanoTime()
        val expired = { System.nanoTime() - start >= patternBudget.toNanos() }
        return try {
            ConfirmFormat.sortedEntries(mint.generate)
                .associate { it.key to PasswordGenerator.generate(it.value, source, expired) }
        } catch (_: PasswordRulesException) {
            throw failed(ConfirmReason.RULES)
        }
    }

    /** A receiver that may be sealed for: its checked short-lived key, and its pin to save once it was. */
    private class CheckedReceiver(val id: String, val key: ByteArray, val newPin: ReceiverPin?)

    private fun receiver(request: ConfirmRequest, receiver: ConfirmReceiver, trust: Boolean): CheckedReceiver {
        val key = try {
            checkedKey(request, receiver)
        } catch (_: ConfirmException) {
            throw failed(ConfirmReason.RECEIVER_KEY)
        }
        return CheckedReceiver(receiver.id, key, newPin(request, receiver.id, receiver.identity, receiver.name, trust))
    }

    /** The pin to save for a receiver seen first; null for one pinned with this key. Any other is refused. */
    private fun newPin(request: ConfirmRequest, id: String, identity: String, name: String, trust: Boolean): ReceiverPin? {
        val pin = pins.pin(request.ref.origin, request.module, id)
        if (pin != null) {
            if (pin.identity != identity) throw failed(ConfirmReason.RECEIVER_CHANGED)
            return null
        }
        if (!trust) throw Refusal(ConfirmDecision.DENIED, ConfirmReason.UNTRUSTED)
        return ReceiverPin(request.ref.origin, request.module, id, identity, name, now())
    }

    private fun seal(signing: Signing, receiver: CheckedReceiver, context: String, opened: OpenedBundle, mint: Boolean): String {
        val request = signing.request
        val envelope = ConfirmEnvelope(
            confirm = request.item.id, request = ConfirmFormat.encode(request.requestHash), context = context,
            values = opened.values, bound = opened.bound, approvedAt = signing.at, mint = mint,
        )
        return try {
            envelope.seal(receiver.key, request.hub, request.module, receiver.id, signing.keys.signPublic, signing.keys::sign)
        } catch (e: ConfirmException) {
            if (e.error == ConfirmError.TOO_LARGE) throw failed(ConfirmReason.TOO_LARGE)
            // The key's signature may be spent by now, so there is nothing to sign a refusal with.
            throw DeviceKeyException(DeviceKeyError.FAILED, e)
        }
    }

    companion object {
        /**
         * Sends an answer, retried on 408, 429, 5xx and network errors until `expires_at` + 15 s. A retry sends the same
         * answer. Any refusal but "decided" and "expired" is thrown.
         */
        suspend fun send(
            answer: ConfirmAnswerBody,
            request: ConfirmRequest,
            api: PushPublicApi,
            retry: CallRetry = CallRetry(),
        ): ConfirmSendOutcome = try {
            retry.run(request.answerDeadline) { api.answerConfirmation(request.ref, answer) }
            ConfirmSendOutcome.Taken
        } catch (e: HubError) {
            when {
                e.status == 409 || e.code == HubErrorCode.Decided -> ConfirmSendOutcome.Decided(e.decidedState.orEmpty())
                e.status == 410 || e.code == HubErrorCode.Expired -> ConfirmSendOutcome.Expired
                else -> throw e
            }
        }
    }
}
