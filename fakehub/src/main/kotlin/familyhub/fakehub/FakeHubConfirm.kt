package familyhub.fakehub

import familyhub.hubkit.confirm.AgreementKey
import familyhub.hubkit.confirm.BundleBinding
import familyhub.hubkit.confirm.ConfirmAnswerBody
import familyhub.hubkit.confirm.ConfirmBundleRef
import familyhub.hubkit.confirm.ConfirmCrypto
import familyhub.hubkit.confirm.ConfirmDecision
import familyhub.hubkit.confirm.ConfirmEnvelope
import familyhub.hubkit.confirm.ConfirmException
import familyhub.hubkit.confirm.ConfirmFormat
import familyhub.hubkit.confirm.ConfirmItem
import familyhub.hubkit.confirm.ConfirmMint
import familyhub.hubkit.confirm.ConfirmReceiver
import familyhub.hubkit.confirm.DeviceBundle
import familyhub.hubkit.confirm.DeviceKeysWire
import familyhub.hubkit.confirm.GenerateRule
import familyhub.hubkit.confirm.OpenedBundle
import familyhub.hubkit.confirm.ReceiverCode
import java.security.KeyPair
import java.security.KeyPairGenerator
import java.security.Signature
import java.security.interfaces.ECPublicKey
import java.security.spec.ECGenParameterSpec
import java.time.Instant

// FakeHub's confirmations that a device with keys decides (docs/CONTRACT.md "Confirmations", docs/PUSH.md
// "Confirmations"): a fake module that asks (FakeHub.askConfirm), with a receiver of its own whose keys it holds, so a
// test can read what the phone sealed for it, and the hub's checks of an answer.
//
// Ported from ios/HubKit/Sources/HubKit/Fakes/FakeHubConfirm.swift (family-hub v1.23.0). Not real: the module's outbox
// and its result (a test reads FakeHub.confirmResult) and the limits per person. Not here: the demo's words.

/** What the fake module asks. */
enum class FakeConfirmKind {
    /** "Log in to example.com?": a bundle for the receiver, with `expect` on the site. */
    LOGIN,

    /** "Show the login for example.com?": a bundle shown on the phone for 15 seconds. */
    SHOW,

    /** "Send the message?": approve or deny, nothing opened. */
    PLAIN,

    /** A bundle for the receiver whose `expect` names another site: the phone must refuse (`mismatch`). */
    MISMATCH,

    /**
     * "Log in to example.com?" with a bundle the fake module forged: sealed to the phone's public agree key with the right
     * binding, but signed with a key of its own. The phone must refuse it (`open`) and warn.
     */
    FORGED,

    /**
     * "Create a login on example.com?": a mint for the receiver (the login given, a 20-character password made on the
     * phone). Only devices whose registration lists `mint` get it.
     */
    SIGNUP,

    /** A sign-up whose password rule no value fits (`min` above `max`): the phone refuses it before the prompt (`rules`). */
    SIGNUP_RULES,
}

/**
 * The person's phone sealing and signing a bundle for a form, as it does when the person saves a form sealed to the
 * device; null when it cannot. It stands in for a login the person saved on that phone earlier.
 */
typealias PhoneSealer = (bundle: OpenedBundle, binding: BundleBinding) -> String?

/** How a confirmation ended, as the fake module would get it. */
class FakeConfirmResult(
    /** `open` until it ends. */
    val state: String,
    val reason: String,
    /** The answer carried a signature that verified. */
    val signed: Boolean,
    /** What the receiver opened from the envelope, for an approval for a receiver. */
    val envelope: ConfirmEnvelope?,
    /** The bundle the phone made, for the approval of a mint. */
    val bundle: String?,
)

/**
 * The fake module's receiver: a long-term identity key, and the short-lived key agreement keys it made, kept by their key
 * id, so the fake can open what the phone sealed.
 */
internal class FakeReceiver(
    private val identity: KeyPair = pair(),
    private val keys: Map<String, AgreementKey> = emptyMap(),
) {
    val identityKey: ByteArray get() = identity.point()

    /** The same receiver with a new short-lived key for one use, and that key signed by the identity. */
    fun withKey(hub: String, module: String, nonce: String, now: Instant): Pair<FakeReceiver, ConfirmReceiver> {
        val key = pair()
        val pub = key.point()
        val exp = now.epochSecond + KEY_LIFE_SECONDS
        val statement = ConfirmCrypto.receiverKeyStatement(hub, module, ID, pub, exp, nonce)
        val receiver = ConfirmReceiver(
            id = ID, name = NAME, identity = ConfirmFormat.encode(identityKey), key = ConfirmFormat.encode(pub),
            keyExp = exp, keyNonce = nonce, keySig = ConfirmFormat.encode(sign(identity, statement)),
        )
        return FakeReceiver(identity, keys + (ConfirmFormat.kid(pub) to AgreementKey(pub, key.private))) to receiver
    }

    /** Opens [envelope] as the receiver, and the receiver without the key it took: used once, then destroyed. */
    fun open(envelope: String, hub: String, module: String, confirm: String): Pair<FakeReceiver, ConfirmEnvelope>? = try {
        val kid = ConfirmEnvelope.kid(envelope)
        keys[kid]?.let { FakeReceiver(identity, keys - kid) to ConfirmEnvelope.open(envelope, it, hub, module, ID, confirm) }
    } catch (_: ConfirmException) {
        null
    }

    companion object {
        const val ID = "rcv_mac_1"
        const val NAME = "Mac (Paseo)"
        private const val KEY_LIFE_SECONDS = 300

        fun pair(): KeyPair =
            KeyPairGenerator.getInstance("EC").run { initialize(ECGenParameterSpec("secp256r1")); generateKeyPair() }

        fun KeyPair.point(): ByteArray = ConfirmFormat.x963(public as ECPublicKey)

        fun sign(pair: KeyPair, message: ByteArray): ByteArray = ConfirmFormat.signatureFromDer(
            Signature.getInstance("SHA256withECDSA").run { initSign(pair.private); update(message); sign() },
        )
    }
}

/** The fake module's items, and the hub's checks of the phone's answers to them. */
internal object FakeConfirms {
    /** The made-up login the fake module's bundles hold, as if the person had filled the module's form on the phone. */
    val login = mapOf("login" to "alice@example.com", "password" to "correct horse battery staple")
    val bound = mapOf("site" to "https://login.example.com", "alias" to "example.com")
    const val FORM = "add"

    /** Texts of an item before its kind's own part. */
    class Base(val id: String, val account: String, val person: String, val code: String, val created: Instant, val expires: Instant) {
        fun item(title: String, lines: List<String> = emptyList(), bundle: ConfirmBundleRef? = null, mint: ConfirmMint? = null) =
            ConfirmItem(
                id = id, account = account, person = person, title = title, lines = lines, code = code, requires = "device",
                createdAt = created.toString(), expiresAt = expires.toString(), bundle = bundle, mint = mint,
            )
    }

    fun plain(base: Base) = base.item("Send the message?", listOf("To: Bella's teacher", "Subject: Field trip"))

    fun show(base: Base, value: String) =
        base.item("Show the login for example.com?", bundle = ConfirmBundleRef(FORM, value, show = 15))

    fun login(base: Base, value: String, receiver: ConfirmReceiver, mismatch: Boolean): ConfirmItem {
        val site = if (mismatch) "https://login.example.net" else bound.getValue("site")
        return base.item(
            if (mismatch) "Log in to example.net?" else "Log in to example.com?",
            listOf("Site: $site", "Receiver: ${receiver.name}"),
            bundle = ConfirmBundleRef(
                FORM, value, expect = mapOf("site" to site), receiver = receiver,
                context = """{"v":1,"req":"${receiver.keyNonce}","exp":${base.expires.epochSecond}}""",
            ),
        )
    }

    /** "Log in" of a login the person saved with the module's form: its bundle as it came. */
    fun savedLogin(base: Base, login: MSavedLogin, receiver: ConfirmReceiver) = base.item(
        "Log in to ${login.host}?",
        listOf("Site: ${login.site}", "Receiver: ${receiver.name}"),
        bundle = ConfirmBundleRef(
            login.form, login.bundle, expect = mapOf("site" to login.site), receiver = receiver,
            context = """{"v":1,"req":"${receiver.keyNonce}","exp":${base.expires.epochSecond}}""",
        ),
    )

    fun signup(base: Base, receiver: ConfirmReceiver, impossible: Boolean): ConfirmItem {
        val rule = if (impossible) GenerateRule(20, GenerateRule.BASIC, min = 40, max = 30) else GenerateRule(20, GenerateRule.BASIC, max = 32)
        return base.item(
            "Create a login on example.com?",
            listOf("Through: ${receiver.name}", "Agent: Shop helper", "Asked by: Claude"),
            mint = ConfirmMint(
                FORM, values = mapOf("login" to "alice@example.com"), generate = mapOf("password" to rule),
                bound = mapOf("site" to "https://example.com", "alias" to "example.com"), receiver = receiver,
                context = """{"v":1,"req":"${receiver.keyNonce}","mode":"signup"}""",
            ),
        )
    }

    /** A bundle sealed to [agreeKey] and signed by nobody the phone knows: another device's, or a forged one. */
    fun strangers(agreeKey: ByteArray, bound: Map<String, String>, binding: BundleBinding): String {
        val own = FakeReceiver.pair()
        return DeviceBundle.seal(mapOf("password" to "another phone's password"), bound, agreeKey, binding) {
            FakeReceiver.sign(own, it)
        }
    }

    /** All a module or a hub has is the phone's public agree key: sealed to it, and signed with a key of its own. */
    fun forged(agreeKey: String, binding: BundleBinding): String {
        val own = FakeReceiver.pair()
        return DeviceBundle.seal(login, bound, ConfirmFormat.decodeKey(agreeKey), binding) { FakeReceiver.sign(own, it) }
    }

    /**
     * The hub's rules for an answer to [item] from a device with [keys] (`fh:pkg/contract/confirm`, `CheckAnswer`): what is
     * wrong with it, or null. Whether the answer is signed is [ConfirmAnswerBody.isSigned] then.
     */
    fun problem(hub: String, module: String, item: ConfirmItem, keys: DeviceKeysWire, answer: ConfirmAnswerBody): String? {
        val approved = answer.decision == ConfirmDecision.APPROVED
        val receiver = item.bundle?.receiver ?: item.mint?.receiver
        if ((answer.envelope != null) != (approved && receiver != null)) return "an envelope where none belongs"
        if ((answer.bundle != null) != (approved && item.mint != null)) return "a bundle where none belongs"
        return try {
            val minted = answer.bundle
            if (minted != null && DeviceBundle.parse(minted).kid != ConfirmFormat.kid(ConfirmFormat.decodeKey(keys.agree))) {
                return "the bundle is not sealed to the approving device"
            }
            if (!approved && !answer.isSigned) return null
            val sign = ConfirmFormat.decodeKey(keys.sign)
            val signature = answer.sig?.let(ConfirmFormat::decode)
            if (signature == null || answer.deviceKey != ConfirmFormat.kid(sign)) return "an approval is signed with the device's key"
            val statement = ConfirmCrypto.decisionStatement(
                ConfirmCrypto.requestHash(hub, module, item), answer.decision, answer.reason, answer.deviceKey.orEmpty(),
                answer.decidedAt, answer.envelope, mint = item.mint != null, bundle = answer.bundle,
            )
            ConfirmFormat.verify(sign, statement, signature)
            null
        } catch (_: ConfirmException) {
            "the signature does not verify"
        }
    }

    /** A pairing's code in groups, or null for a key that is none. */
    fun fingerprint(identity: String): String? = ReceiverCode.of(identity)?.let(ReceiverCode::grouped)
}
