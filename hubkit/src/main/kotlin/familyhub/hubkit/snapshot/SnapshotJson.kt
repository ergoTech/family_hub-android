package familyhub.hubkit.snapshot

import familyhub.hubkit.client.HubJson
import familyhub.hubkit.client.HubOrigin
import familyhub.hubkit.discovery.DiscoveryJson
import familyhub.hubkit.models.AccountJson
import familyhub.hubkit.models.AdminJson
import familyhub.hubkit.models.Me
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.intOrNull
import kotlinx.serialization.json.jsonObject

/**
 * A snapshot's plaintext: `{"schema": <version>, "snapshot": {...}}`, the schema version first, so a file of another
 * layout is recognised before the snapshot is read. The snapshot holds `origin`, `person_id`, and the hub's answers in
 * the hub's own JSON (`document`, `me`, `account`), each read back by the reader of that answer.
 */
internal object SnapshotJson {
    /** What a plaintext holds. */
    sealed interface Decoded {
        data class Snapshot(val snapshot: HubSnapshot) : Decoded

        /** A readable file of another schema version. */
        data object OtherSchema : Decoded

        /** Not a snapshot this version can read. */
        data object Damaged : Decoded
    }

    private const val RECOVERY_NOTICE = "recovery_notice"

    fun encode(snapshot: HubSnapshot, schema: Int): ByteArray {
        val body = buildMap {
            put("origin", JsonPrimitive(snapshot.origin.string))
            put("person_id", JsonPrimitive(snapshot.personId))
            snapshot.document?.let { put("document", DiscoveryJson.write(it)) }
            snapshot.me?.let { put("me", me(it)) }
            snapshot.account?.let { put("account", AccountJson.write(it)) }
            admin(snapshot.admin)?.let { put("admin", it) }
        }
        val root = JsonObject(mapOf("schema" to JsonPrimitive(schema), "snapshot" to JsonObject(body)))
        return HubJson.json.encodeToString(JsonElement.serializer(), root).encodeToByteArray()
    }

    /** The superadmin's lists that are read, in the hub's own JSON; null when none is. */
    private fun admin(admin: AdminSnapshot): JsonObject? {
        val body = buildMap {
            admin.modules?.let { put("modules", JsonArray(it.map(AdminJson::writeModule))) }
            admin.kept?.let { put("kept", JsonArray(it.map(AdminJson::writeKept))) }
            admin.alerts?.let { put("alerts", JsonArray(it.map(AdminJson::writeAlert))) }
            admin.accounts?.let { put("accounts", JsonArray(it.map(AdminJson::writeAccount))) }
            admin.allowlist?.let { put("allowlist", AdminJson.writeAllowlist(it)) }
        }
        return if (body.isEmpty()) null else JsonObject(body)
    }

    private fun readAdmin(o: JsonObject): AdminSnapshot = AdminSnapshot(
        modules = o.present("modules")?.let { AdminJson.list(it, AdminJson::module) },
        kept = o.present("kept")?.let { AdminJson.list(it, AdminJson::kept) },
        alerts = o.present("alerts")?.let { AdminJson.list(it, AdminJson::alert) },
        accounts = o.present("accounts")?.let { AdminJson.list(it, AdminJson::account) },
        allowlist = o.present("allowlist")?.let(AdminJson::allowlist),
    )

    /** The person without the recovery notice's key: the snapshot never holds it, not even as `null`. */
    private fun me(me: Me): JsonObject =
        JsonObject(HubJson.json.encodeToJsonElement(Me.serializer(), me).jsonObject.filterKeys { it != RECOVERY_NOTICE })

    fun decode(bytes: ByteArray, schema: Int): Decoded = try {
        val root = HubJson.parse(bytes) as? JsonObject ?: return Decoded.Damaged
        val version = (root["schema"] as? JsonPrimitive)?.takeIf { !it.isString }?.intOrNull ?: return Decoded.Damaged
        if (version != schema) return Decoded.OtherSchema
        val o = root["snapshot"] as? JsonObject ?: return Decoded.Damaged
        val origin = o.string("origin")?.let(HubOrigin::parse) ?: return Decoded.Damaged
        val personId = o.string("person_id") ?: return Decoded.Damaged
        var snapshot = HubSnapshot(origin, personId)
        o.present("document")?.let { snapshot = snapshot.withDocument(DiscoveryJson.read(it) ?: return Decoded.Damaged) }
        o.present("me")?.let { snapshot = snapshot.withMe(HubJson.json.decodeFromJsonElement(Me.serializer(), it)) }
        o.present("account")?.let { snapshot = snapshot.withAccount(AccountJson.read(it)) }
        o.present("admin")?.let { admin ->
            val lists = readAdmin(admin as? JsonObject ?: return Decoded.Damaged)
            snapshot = snapshot.withAdmin { lists }
        }
        Decoded.Snapshot(snapshot)
    } catch (_: IllegalArgumentException) {
        // Not UTF-8 JSON, or an answer of another shape (kotlinx.serialization's SerializationException).
        Decoded.Damaged
    }

    private fun JsonObject.present(key: String): JsonElement? = this[key]?.takeIf { it !is JsonNull }

    private fun JsonObject.string(key: String): String? = (this[key] as? JsonPrimitive)?.takeIf { it.isString }?.content
}
