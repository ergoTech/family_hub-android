package familyhub.hubkit.android

import familyhub.hubkit.auth.AppKey
import familyhub.hubkit.auth.WebAuthnWire
import familyhub.hubkit.client.HubOrigin
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.booleanOrNull
import kotlinx.serialization.json.doubleOrNull
import kotlinx.serialization.json.intOrNull
import kotlinx.serialization.json.jsonObject
import java.time.Instant
import kotlin.math.roundToLong

/**
 * The record [KeystoreAppKeyStore] keeps next to a Keystore key, one JSON file per key, not secret: the members of
 * iOS's `kSecAttrGeneric` (`fh:ios/HubKit/Sources/HubKit/Auth/KeychainAppKeyStore.swift:8-20`, family-hub v1.11.0) —
 * `v` (1), `credential_id`, `rp_id`, `origin`, `user_handle` (base64url), `user_name`, `user_display_name`,
 * `created_at` (seconds since 1970), `pending` — plus `keystore_alias`, the Keystore entry that holds the private key
 * (iOS keeps the key in the item itself). Sorted keys, `/` not escaped.
 */
internal object AppKeyRecord {
    /** A record read back: the key, and the alias of its private key. */
    class Read(val key: AppKey, val alias: String)

    fun encode(key: AppKey, alias: String): ByteArray {
        val members = sortedMapOf<String, JsonElement>(
            "v" to JsonPrimitive(VERSION),
            "credential_id" to JsonPrimitive(WebAuthnWire.base64Url(key.credentialId)),
            "rp_id" to JsonPrimitive(key.rpId),
            "origin" to JsonPrimitive(key.origin.string),
            "user_handle" to JsonPrimitive(WebAuthnWire.base64Url(key.userHandle)),
            "user_name" to JsonPrimitive(key.userName),
            "user_display_name" to JsonPrimitive(key.userDisplayName),
            "created_at" to JsonPrimitive(key.createdAt.toEpochMilli() / 1000.0),
            "pending" to JsonPrimitive(key.isPending),
            "keystore_alias" to JsonPrimitive(alias),
        )
        return json.encodeToString(JsonElement.serializer(), JsonObject(members)).encodeToByteArray()
    }

    /**
     * The record of [bytes], or null when they do not hold one: another version, a missing member, a credential id
     * that is not 32 bytes or not [credentialId] (the file's name), an empty user handle, an origin that does not
     * parse. One bad record must not lock the person out of every hub, so the caller skips it.
     */
    fun decode(bytes: ByteArray, credentialId: String): Read? {
        val root = try {
            json.parseToJsonElement(bytes.decodeToString(throwOnInvalidSequence = true)).jsonObject
        } catch (_: Exception) {
            return null
        }
        fun string(name: String): String? = (root[name] as? JsonPrimitive)?.takeIf { it.isString }?.content
        fun primitive(name: String): JsonPrimitive? = (root[name] as? JsonPrimitive)?.takeIf { !it.isString }

        if (primitive("v")?.intOrNull != VERSION) return null
        val id = string("credential_id") ?: return null
        if (id != credentialId) return null
        val idBytes = WebAuthnWire.decodeBase64Url(id)?.takeIf { it.size == 32 } ?: return null
        val handle = string("user_handle")?.let(WebAuthnWire::decodeBase64Url)?.takeIf { it.isNotEmpty() } ?: return null
        val origin = string("origin")?.let(HubOrigin::parse) ?: return null
        val createdAt = primitive("created_at")?.doubleOrNull?.takeIf { it.isFinite() } ?: return null
        val pending = primitive("pending")?.booleanOrNull ?: return null
        val key = AppKey(
            credentialId = idBytes,
            rpId = string("rp_id") ?: return null,
            origin = origin,
            userHandle = handle,
            userName = string("user_name") ?: return null,
            userDisplayName = string("user_display_name") ?: return null,
            createdAt = Instant.ofEpochMilli((createdAt * 1000).roundToLong()),
            isPending = pending,
        )
        return Read(key, string("keystore_alias")?.takeIf { it.isNotEmpty() } ?: return null)
    }

    private const val VERSION = 1

    private val json = Json { prettyPrint = false }
}
