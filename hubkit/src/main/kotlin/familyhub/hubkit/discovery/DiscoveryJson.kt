package familyhub.hubkit.discovery

import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.booleanOrNull
import kotlinx.serialization.json.intOrNull
import java.nio.ByteBuffer
import java.nio.charset.CharacterCodingException
import java.nio.charset.CodingErrorAction

/**
 * Reads the discovery document's JSON key by key, with explicit wire names, by the same required, optional, `null` and
 * type rules as the iOS `Codable` (`Discovery.swift`); the JSON syntax itself is kotlinx.serialization's, a little
 * laxer than Foundation's on text that is not valid JSON. A required key must be there with its type; an optional one
 * that is missing or `null` takes its default; a key of the wrong type, or text that is not JSON, makes the whole
 * document unreadable (null).
 */
internal object DiscoveryJson {
    private class Unreadable : Exception()

    fun parse(body: ByteArray): DiscoveryDocument? {
        val text = try {
            Charsets.UTF_8.newDecoder()
                .onMalformedInput(CodingErrorAction.REPORT)
                .onUnmappableCharacter(CodingErrorAction.REPORT)
                .decode(ByteBuffer.wrap(body))
                .toString()
        } catch (_: CharacterCodingException) {
            return null
        }
        return parse(text)
    }

    fun parse(text: String): DiscoveryDocument? = try {
        document(Json.parseToJsonElement(text))
    } catch (_: Unreadable) {
        null
    } catch (_: IllegalArgumentException) {
        // kotlinx.serialization's SerializationException: the text is not JSON.
        null
    }

    private fun document(root: JsonElement): DiscoveryDocument {
        val o = root.asObject()
        return DiscoveryDocument(
            name = o.string("name"),
            version = o.string("version"),
            apiLevel = o.int("api_level"),
            gatekeeper = gatekeeper(o.required("gatekeeper").asObject()),
            app = o.optional("app")?.asObject()?.let(::appLinks),
            push = o.flag("push"),
            watchAlerts = o.flag("watch_alerts"),
            tabPins = o.flag("tab_pins"),
            confirm = o.flag("confirm"),
        )
    }

    private fun gatekeeper(o: JsonObject) = DiscoveryDocument.Gatekeeper(
        nativeLevel = o.int("native_level"),
        publicUrl = o.string("public_url"),
        rpId = o.string("rp_id"),
        csrfHeader = o.string("csrf_header"),
        sessionScheme = o.string("session_scheme"),
        nativeSessions = o.flag("native_sessions"),
        deviceLinks = o.flag("device_links"),
        recovery = o.flag("recovery"),
        appConnect = o.flag("app_connect"),
        appAttest = o.flag("app_attest"),
    )

    private fun appLinks(o: JsonObject) = DiscoveryDocument.AppLinks(
        scheme = o.optional("scheme")?.asString(),
        appStoreUrl = o.optional("app_store_url")?.asString(),
    )

    private fun JsonElement.asObject(): JsonObject = this as? JsonObject ?: throw Unreadable()

    private fun JsonElement.asString(): String {
        val p = this as? JsonPrimitive ?: throw Unreadable()
        if (!p.isString) throw Unreadable()
        return p.content
    }

    private fun JsonElement.asInt(): Int {
        val p = this as? JsonPrimitive ?: throw Unreadable()
        if (p.isString) throw Unreadable()
        return p.intOrNull ?: throw Unreadable()
    }

    private fun JsonElement.asBoolean(): Boolean {
        val p = this as? JsonPrimitive ?: throw Unreadable()
        if (p.isString) throw Unreadable()
        return p.booleanOrNull ?: throw Unreadable()
    }

    /** The key's value; a missing key or `null` is absent. */
    private fun JsonObject.optional(key: String): JsonElement? = this[key]?.takeIf { it !is JsonNull }

    private fun JsonObject.required(key: String): JsonElement = optional(key) ?: throw Unreadable()

    private fun JsonObject.string(key: String): String = required(key).asString()

    private fun JsonObject.int(key: String): Int = required(key).asInt()

    private fun JsonObject.flag(key: String): Boolean = optional(key)?.asBoolean() ?: false
}
