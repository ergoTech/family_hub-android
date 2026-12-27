package familyhub.hubkit.discovery

import familyhub.hubkit.client.HubJson
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.booleanOrNull
import kotlinx.serialization.json.intOrNull

/**
 * Reads the discovery document's JSON key by key, with explicit wire names, by the same required, optional, `null` and
 * type rules as the iOS `Codable` (`Discovery.swift`); the JSON syntax and the UTF-8 rules are [HubJson]'s. A required
 * key must be there with its type; an optional one that is missing or `null` takes its default; a key of the wrong
 * type, or text that is not JSON, makes the whole document unreadable (null). `form_fields` is the exception: anything
 * but an array of strings reads as empty.
 */
internal object DiscoveryJson {
    private class Unreadable : Exception()

    fun parse(body: ByteArray): DiscoveryDocument? {
        val text = try {
            HubJson.utf8(body)
        } catch (_: IllegalArgumentException) {
            return null
        }
        return parse(text)
    }

    fun parse(text: String): DiscoveryDocument? = try {
        document(HubJson.parse(text))
    } catch (_: Unreadable) {
        null
    } catch (_: IllegalArgumentException) {
        // kotlinx.serialization's SerializationException: the text is not JSON.
        null
    }

    /** [document] from a value already parsed; null when it is not one. */
    fun read(root: JsonElement): DiscoveryDocument? = try {
        document(root)
    } catch (_: Unreadable) {
        null
    }

    /**
     * The document as the hub writes it, for the snapshot (`HubSnapshot`): [read] gives the same document back. Only
     * what the model holds is written.
     */
    fun write(d: DiscoveryDocument): JsonObject = JsonObject(
        buildMap {
            put("name", JsonPrimitive(d.name))
            put("version", JsonPrimitive(d.version))
            put("api_level", JsonPrimitive(d.apiLevel))
            put("gatekeeper", gatekeeper(d.gatekeeper))
            d.app?.let { app ->
                put(
                    "app",
                    JsonObject(
                        buildMap {
                            app.scheme?.let { put("scheme", JsonPrimitive(it)) }
                            app.appStoreUrl?.let { put("app_store_url", JsonPrimitive(it)) }
                        },
                    ),
                )
            }
            put("push", JsonPrimitive(d.push))
            put("watch_alerts", JsonPrimitive(d.watchAlerts))
            put("tab_pins", JsonPrimitive(d.tabPins))
            put("confirm", JsonPrimitive(d.confirm))
            put("tab_pages", JsonPrimitive(d.tabPages))
            put("form_fields", JsonArray(d.formFields.map(::JsonPrimitive)))
            put("live", JsonPrimitive(d.live))
            put("fcm", JsonPrimitive(d.fcm))
        },
    )

    private fun gatekeeper(g: DiscoveryDocument.Gatekeeper): JsonObject = JsonObject(
        mapOf(
            "native_level" to JsonPrimitive(g.nativeLevel),
            "public_url" to JsonPrimitive(g.publicUrl),
            "rp_id" to JsonPrimitive(g.rpId),
            "csrf_header" to JsonPrimitive(g.csrfHeader),
            "session_scheme" to JsonPrimitive(g.sessionScheme),
            "native_sessions" to JsonPrimitive(g.nativeSessions),
            "device_links" to JsonPrimitive(g.deviceLinks),
            "recovery" to JsonPrimitive(g.recovery),
            "app_connect" to JsonPrimitive(g.appConnect),
            "app_attest" to JsonPrimitive(g.appAttest),
            "android_key_attestation" to JsonPrimitive(g.androidKeyAttestation),
        ),
    )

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
            tabPages = o.flag("tab_pages"),
            formFields = o.stringsOrEmpty("form_fields"),
            live = o.flag("live"),
            fcm = o.flag("fcm"),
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
        androidKeyAttestation = o.flag("android_key_attestation"),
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

    private fun JsonObject.stringsOrEmpty(key: String): List<String> {
        val array = this[key] as? JsonArray ?: return emptyList()
        return array.map { item -> (item as? JsonPrimitive)?.takeIf { it.isString }?.content ?: return emptyList() }
    }
}
