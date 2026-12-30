package familyhub.hubkit.confirm

import familyhub.hubkit.client.HubJson
import familyhub.hubkit.models.bool
import familyhub.hubkit.models.obj
import familyhub.hubkit.models.optional
import familyhub.hubkit.models.str
import familyhub.hubkit.models.string
import kotlinx.serialization.SerializationException
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put

// The plaintexts of bundles and envelopes: UTF-8 JSON, then zero bytes up to a multiple of the padding (Go's
// `dsealed.go` and `envelope.go`). They are read by the rules of the Swift `Codable` models (`DeviceBundle` and
// `ConfirmEnvelope` of ios/HubKit/Sources/HubKit/Confirm/ConfirmCrypto.swift, family-hub v1.23.0): unknown members
// are ignored, a member of the wrong type refuses the whole text.

internal object ConfirmPlain {
    private const val VERSION = 1

    /** A form field's key: `^[a-z][a-z0-9_]{0,31}$`. */
    val KEY = Regex("[a-z][a-z0-9_]{0,31}")

    private val INTEGER = Regex("-?(0|[1-9][0-9]*)")

    /** [plain] with zero bytes up to the next multiple of [block], at least one block. */
    fun pad(plain: ByteArray, block: Int): ByteArray = plain.copyOf(maxOf(block, (plain.size + block - 1) / block * block))

    /** The bytes without the trailing zero bytes [pad] added. */
    private fun unpad(padded: ByteArray): ByteArray {
        var end = padded.size
        while (end > 0 && padded[end - 1] == 0.toByte()) end--
        return padded.copyOf(end)
    }

    /** A bundle's plaintext: the version, at least one value, keys of a field's form, no NUL; else OPEN. */
    fun bundle(padded: ByteArray): OpenedBundle = read(padded) { o ->
        val values = o.texts("values")
        val bound = o.texts("bound")
        if (o.integer("v") != VERSION.toLong() || !isValid(values, bound)) throw ConfirmException(ConfirmError.OPEN)
        OpenedBundle(values, bound)
    }

    private fun isValid(values: Map<String, String>, bound: Map<String, String>): Boolean = values.isNotEmpty() &&
        listOf(values, bound).all { map -> map.all { (key, value) -> KEY.matches(key) && '\u0000' !in value } }

    /** The JSON of a bundle as it is sealed; one that [bundle] would not read is [ConfirmError.FORMAT]. */
    fun json(bundle: OpenedBundle): ByteArray {
        if (!isValid(bundle.values, bundle.bound)) throw ConfirmException(ConfirmError.FORMAT)
        val json = buildJsonObject {
            put("v", VERSION)
            put("values", texts(bundle.values))
            if (bundle.bound.isNotEmpty()) put("bound", texts(bundle.bound))
        }
        return ConfirmFormat.utf8(json.toString())
    }

    /** An envelope's plaintext, of this version; else OPEN. Its confirmation and signature are the caller's to check. */
    fun envelope(padded: ByteArray): ConfirmEnvelope = read(padded) { o ->
        if (o.integer("v") != VERSION.toLong()) throw ConfirmException(ConfirmError.OPEN)
        fun text(key: String) = o.optional(key)?.str() ?: ""
        ConfirmEnvelope(
            confirm = o.string("confirm"),
            request = text("request"),
            context = text("context"),
            values = o.texts("values"),
            bound = o.texts("bound"),
            approvedAt = if (o.optional("approved_at") == null) 0 else o.integer("approved_at"),
            devicePub = text("device_pub"),
            sig = text("sig"),
            mint = o.optional("mint")?.bool() ?: false,
        )
    }

    /** The JSON of [envelope] as it is sealed, its members in Go's order and its maps in byte order of the keys. */
    fun json(envelope: ConfirmEnvelope): ByteArray {
        val json = buildJsonObject {
            put("v", VERSION)
            put("confirm", envelope.confirm)
            put("request", envelope.request)
            put("context", envelope.context)
            put("values", texts(envelope.values))
            if (envelope.bound.isNotEmpty()) put("bound", texts(envelope.bound))
            put("approved_at", envelope.approvedAt)
            if (envelope.mint) put("mint", true)
            put("device_pub", envelope.devicePub)
            put("sig", envelope.sig)
        }
        return ConfirmFormat.utf8(json.toString())
    }

    private fun texts(map: Map<String, String>) =
        JsonObject(ConfirmFormat.sortedEntries(map).associate { (key, value) -> key to JsonPrimitive(value) })

    private fun <T> read(padded: ByteArray, model: (JsonObject) -> T): T {
        val plain = unpad(padded)
        return try {
            model(HubJson.parse(plain).obj())
        } catch (_: SerializationException) {
            // No cause: the parser's message could quote a value.
            throw ConfirmException(ConfirmError.OPEN)
        } finally {
            plain.fill(0)
        }
    }

    private fun JsonObject.texts(key: String): Map<String, String> =
        optional(key)?.obj()?.mapValues { (_, value: JsonElement) -> value.str() } ?: emptyMap()

    private fun JsonObject.integer(key: String): Long {
        val p = this[key] as? JsonPrimitive
        if (p == null || p.isString || !INTEGER.matches(p.content)) throw SerializationException("not an integer")
        return p.content.toLongOrNull() ?: throw SerializationException("an integer out of range")
    }
}
