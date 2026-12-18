package familyhub.hubkit.models

import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import java.time.Instant

// The audit log's answers (`GET /api/account/audit`, `GET /api/admin/audit`): `AuditEntry` of
// `fh:ios/HubKit/Sources/HubKit/Models/AccountModels.swift` and `audit(_:before:limit:)` of
// `fh:ios/HubKit/Sources/HubKit/Client/HubClient.swift`, family-hub v1.11.0.

/** One line of the family's or the hub's audit log. */
data class AuditEntry(
    /** The cursor of paging: the entries come newest first, and `before` is the last one's id. */
    val id: String,
    val at: Instant,
    /** "auth.login", "module.deploy", … */
    val action: String,
    /** The person who did it; null for the system. */
    val actorId: String? = null,
    val actorName: String? = null,
    val target: String? = null,
    val detail: Map<String, String> = emptyMap(),
    val ip: String? = null,
)

/**
 * Reads an audit answer: a list (Go's `null` is empty), or an object holding one under `entries` or `items`, as the web
 * accepts. An entry's `actor` is a person's id, an object with an `id` and maybe a `name`, or none; anything else is
 * none (`try?` of the Swift model). A `detail` whose values are not all strings makes the answer unreadable there too.
 */
internal object AuditJson : WireStrategy<List<AuditEntry>>("familyhub.AuditEntries") {
    override fun read(root: JsonElement): List<AuditEntry> = when (root) {
        is JsonNull -> emptyList()
        is JsonObject -> (root.optional("entries") ?: root.optional("items"))?.arr()?.map(::entry) ?: emptyList()
        else -> root.arr().map(::entry)
    }

    private fun entry(e: JsonElement): AuditEntry {
        val o = e.obj()
        var actorId: String? = null
        var actorName = o.optional("actor_name")?.str()
        when (val actor = o.optional("actor")) {
            is JsonPrimitive -> if (actor.isString) actorId = actor.content
            is JsonObject -> {
                actorId = actor.string("id")
                actorName = actor.optional("name")?.str() ?: actorName
            }
            else -> Unit
        }
        return AuditEntry(
            id = o.string("id"),
            at = o.required("at").time(),
            action = o.string("action"),
            actorId = actorId,
            actorName = actorName,
            target = o.optional("target")?.str(),
            detail = o.optional("detail")?.obj()?.mapValues { (_, value) -> value.str() } ?: emptyMap(),
            ip = o.optional("ip")?.str(),
        )
    }
}
