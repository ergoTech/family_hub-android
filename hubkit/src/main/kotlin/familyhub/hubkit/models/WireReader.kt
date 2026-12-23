package familyhub.hubkit.models

import familyhub.hubkit.client.HubJson
import kotlinx.serialization.DeserializationStrategy
import kotlinx.serialization.SerializationException
import kotlinx.serialization.descriptors.SerialDescriptor
import kotlinx.serialization.descriptors.buildClassSerialDescriptor
import kotlinx.serialization.encoding.Decoder
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonDecoder
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.booleanOrNull
import kotlinx.serialization.json.intOrNull
import java.time.Instant

// The readers the hand-written model decoders share ([AccountJson], [ModuleJson]): they follow the rules of the Swift
// `Codable` models, not kotlinx.serialization's. Every failure is a [SerializationException]; none of them quotes the
// body, which may hold a session token.

/** A reader of one model from the JSON of an answer. */
internal abstract class WireStrategy<T>(name: String) : DeserializationStrategy<T> {
    final override val descriptor: SerialDescriptor = buildClassSerialDescriptor(name)

    final override fun deserialize(decoder: Decoder): T {
        val json = decoder as? JsonDecoder ?: throw SerializationException("a hub model reads only from JSON")
        return read(json.decodeJsonElement())
    }

    abstract fun read(root: JsonElement): T
}

internal fun JsonElement.obj(): JsonObject = this as? JsonObject ?: throw SerializationException("not an object")

internal fun JsonElement.arr(): JsonArray = this as? JsonArray ?: throw SerializationException("not a list")

internal fun JsonElement.str(): String {
    val p = this as? JsonPrimitive
    if (p == null || !p.isString) throw SerializationException("not a string")
    return p.content
}

internal fun JsonElement.bool(): Boolean {
    val p = this as? JsonPrimitive
    if (p == null || p.isString) throw SerializationException("not a boolean")
    return p.booleanOrNull ?: throw SerializationException("not a boolean")
}

internal fun JsonElement.int(): Int {
    val p = this as? JsonPrimitive
    if (p == null || p.isString) throw notNumber()
    return p.intOrNull ?: throw notNumber()
}

internal fun notNumber() = SerializationException("not a number")

internal fun JsonElement.time(): Instant =
    HubJson.parseTime(str()) ?: throw SerializationException("not an RFC 3339 time")

/** The key's value; a missing key or `null` is absent. */
internal fun JsonObject.optional(key: String): JsonElement? = this[key]?.takeIf { it !is JsonNull }

internal fun JsonObject.required(key: String): JsonElement =
    optional(key) ?: throw SerializationException("no $key")

internal fun JsonObject.string(key: String): String = required(key).str()

/** A list Go may send as `null` or leave out: both are empty. */
internal fun <T> JsonObject.list(key: String, item: (JsonElement) -> T): List<T> =
    optional(key)?.arr()?.map(item) ?: emptyList()

/** `try?` of Swift: what this app cannot read is none. */
internal fun <T> orNull(read: () -> T?): T? = try {
    read()
} catch (_: SerializationException) {
    null
}
