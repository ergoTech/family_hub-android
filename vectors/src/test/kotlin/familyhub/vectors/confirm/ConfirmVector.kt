package familyhub.vectors.confirm

import familyhub.hubkit.client.HubJson
import familyhub.hubkit.confirm.AgreementKey
import familyhub.hubkit.confirm.BundleBinding
import familyhub.hubkit.confirm.ConfirmBundleRef
import familyhub.hubkit.confirm.ConfirmCrypto
import familyhub.hubkit.confirm.ConfirmDecision
import familyhub.hubkit.confirm.ConfirmEnvelope
import familyhub.hubkit.confirm.ConfirmError
import familyhub.hubkit.confirm.ConfirmException
import familyhub.hubkit.confirm.ConfirmFormat
import familyhub.hubkit.confirm.ConfirmItem
import familyhub.hubkit.confirm.ConfirmMint
import familyhub.hubkit.confirm.ConfirmReceiver
import familyhub.hubkit.confirm.ConfirmTrust
import familyhub.hubkit.confirm.DeviceBundle
import familyhub.hubkit.confirm.GenerateRule
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.int
import kotlinx.serialization.json.long
import java.io.File
import java.math.BigInteger
import java.security.AlgorithmParameters
import java.security.KeyFactory
import java.security.PrivateKey
import java.security.Signature
import java.security.spec.ECGenParameterSpec
import java.security.spec.ECParameterSpec
import java.security.spec.ECPrivateKeySpec

// Reads the vectors of confirmations in vectors/confirm/ and checks answers as a module does. The vectors hold only
// the shapes below, so a missing member fails the test that reads it.

/** The vectors of confirmations, in vectors/confirm/ (the tests run with vectors/ as the working directory). */
object ConfirmVectorFiles {
    fun file(name: String): File = File("confirm", name)

    fun json(name: String): JsonObject = HubJson.parse(file(name).readBytes()) as JsonObject
}

fun JsonObject.obj(name: String): JsonObject = getValue(name) as JsonObject

fun JsonObject.objects(name: String): List<JsonObject> = (getValue(name) as JsonArray).map { it as JsonObject }

fun JsonObject.textOrNull(name: String): String? = get(name)?.let {
    it as JsonPrimitive
    check(it.isString) { "$name is not a string" }
    it.content
}

fun JsonObject.text(name: String): String = checkNotNull(textOrNull(name)) { "no $name" }

fun JsonObject.number(name: String): Long = (getValue(name) as JsonPrimitive).long

fun JsonObject.texts(): Map<String, String> = mapValues { (name, _) -> text(name) }

fun JsonObject.receiver() = ConfirmReceiver(
    id = text("id"), name = text("name"), identity = text("identity"), key = text("key"), keyExp = number("key_exp"),
    keyNonce = textOrNull("key_nonce") ?: "", keySig = text("key_sig"),
)

/** A rule of a mint's value; a member it leaves out is no limit, but its length and symbols are always there. */
fun JsonObject.rule(): GenerateRule {
    fun limit(name: String) = (get(name) as JsonPrimitive?)?.int ?: 0
    return GenerateRule(
        length = number("length").toInt(), symbols = text("symbols"), min = limit("min"), max = limit("max"),
        maxConsecutive = limit("max_consecutive"), pattern = textOrNull("pattern") ?: "",
    )
}

fun JsonObject.item() = ConfirmItem(
    id = text("id"), account = text("acc"), person = text("person"), title = text("title"),
    lines = (get("lines") as JsonArray?).orEmpty().map { (it as JsonPrimitive).content },
    code = text("code"), requires = text("requires"), createdAt = text("created_at"), expiresAt = text("expires_at"),
    bundle = (get("bundle") as JsonObject?)?.let { b ->
        ConfirmBundleRef(
            form = b.text("form"), value = b.text("value"),
            expect = (b["expect"] as JsonObject?)?.texts().orEmpty(),
            receiver = (b["receiver"] as JsonObject?)?.receiver(), context = b.textOrNull("context") ?: "",
            show = (b["show"] as JsonPrimitive?)?.int ?: 0,
        )
    },
    trust = (get("trust") as JsonObject?)?.let { t ->
        ConfirmTrust(id = t.text("id"), name = t.text("name"), identity = t.text("identity"))
    },
    mint = (get("mint") as JsonObject?)?.let { m ->
        ConfirmMint(
            form = m.text("form"), values = (m["values"] as JsonObject?)?.texts().orEmpty(),
            generate = m.obj("generate").mapValues { (_, rule) -> (rule as JsonObject).rule() },
            bound = (m["bound"] as JsonObject?)?.texts().orEmpty(),
            receiver = (m["receiver"] as JsonObject?)?.receiver(), context = m.textOrNull("context") ?: "",
        )
    },
)

/** docs/snippets/confirm-vector.json of family-hub, which Go's `confirm.TestVector` writes. */
class ConfirmVector(val json: JsonObject = ConfirmVectorFiles.json("confirm-vector.json")) {
    val hub = json.text("hub")
    val module = json.text("module")
    val now = json.number("now")
    val keys = json.obj("keys")
    val login = json.obj("login")
    val show = json.obj("show")
    val bundle = json.obj("bundle")

    val binding = BundleBinding(hub, module, bundle.text("acc"), bundle.text("person"), bundle.text("form"))

    /** The 65 bytes of the throwaway key [name]. */
    fun public(name: String): ByteArray = ConfirmFormat.decodeKey(keys.obj(name).text("public"))

    /** Signs as the phone does: the platform's `SHA256withECDSA`, then DER to `r || s`. */
    fun sign(name: String, message: ByteArray): ByteArray = ConfirmFormat.signatureFromDer(
        Signature.getInstance("SHA256withECDSA").run {
            initSign(private(name))
            update(message)
            sign()
        },
    )

    /** The throwaway key [name] as a key agreement key, in software. */
    fun agreement(name: String): AgreementKey = AgreementKey(public(name), private(name))

    private fun private(name: String): PrivateKey {
        val scalar = checkNotNull(ConfirmFormat.decode(keys.obj(name).text("private")))
        return KeyFactory.getInstance("EC").generatePrivate(ECPrivateKeySpec(BigInteger(1, scalar), p256))
    }

    private val p256: ECParameterSpec = AlgorithmParameters.getInstance("EC").run {
        init(ECGenParameterSpec("secp256r1"))
        getParameterSpec(ECParameterSpec::class.java)
    }
}

/**
 * What the decision of [result] signs, for the request hash [request] of an item with a mint or without one; a state
 * that is no decision is FORMAT.
 */
fun decisionStatement(result: JsonObject, request: ByteArray, mint: Boolean = false): ByteArray {
    val answer = result.obj("confirm")
    return ConfirmCrypto.decisionStatement(
        request = request,
        decision = ConfirmDecision.entries.singleOrNull { it.wire == result.text("state") }
            ?: throw ConfirmException(ConfirmError.FORMAT),
        reason = result.textOrNull("reason") ?: "",
        deviceKey = answer.text("device_key"),
        decidedAt = answer.number("decided_at"),
        envelope = answer.textOrNull("envelope"),
        mint = mint,
        bundle = answer.textOrNull("bundle"),
    )
}

/**
 * Go's `VerifyAnswer`, what a module checks of a [result] of [item] that a device signed: the envelope exactly on an
 * approval for a receiver, the new bundle exactly on an approval of a mint. False for an answer that does not verify. A result without the members of a device's answer throws instead, so a broken vector (a misspelt
 * member, say) fails its test rather than counting as a refusal.
 */
fun answerVerifies(hub: String, module: String, item: ConfirmItem, result: JsonObject): Boolean = try {
    val answer = result.obj("confirm")
    val key = ConfirmFormat.decodeKey(answer.text("device_pub"))
    val request = ConfirmCrypto.requestHash(hub, module, item)
    val envelope = answer.textOrNull("envelope").orEmpty()
    val approved = result.text("state") == ConfirmDecision.APPROVED.wire
    val receiver = (item.bundle?.receiver ?: item.mint?.receiver).takeIf { approved }
    val envelopeFits = if (receiver == null) {
        envelope.isEmpty()
    } else {
        ConfirmEnvelope.kid(envelope) == ConfirmFormat.kid(ConfirmFormat.decodeKey(receiver.key))
    }
    val bundle = answer.textOrNull("bundle").orEmpty()
    val bundleFits = if (approved && item.mint != null) {
        DeviceBundle.parse(bundle)
        true
    } else {
        bundle.isEmpty()
    }
    val signature = ConfirmFormat.decode(answer.text("sig")) ?: throw ConfirmException(ConfirmError.SIGNATURE)
    ConfirmFormat.verify(key, decisionStatement(result, request, item.mint != null), signature)
    answer.text("via") == "device" && envelopeFits && bundleFits &&
        ConfirmFormat.kid(key) == answer.text("device_key") && ConfirmFormat.encode(request) == answer.text("request")
} catch (_: ConfirmException) {
    false
}
