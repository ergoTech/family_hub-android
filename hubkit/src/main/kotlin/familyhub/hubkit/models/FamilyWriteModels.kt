package familyhub.hubkit.models

import familyhub.hubkit.client.InstantSerializer
import kotlinx.serialization.SerialName
import kotlinx.serialization.Serializable
import kotlinx.serialization.SerializationException
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonPrimitive
import java.time.Instant

// The answers of the family's writes: an invite, a recovery link, and the assistant connections the access-restored
// notice lists (`fh:ios/HubKit/Sources/HubKit/Models/NativeModels.swift`, `AccountModels.swift`, family-hub v1.11.0).

/**
 * A link just made, an invite (`POST /api/account/invites`) or a device link: its [url] is answered once and never again,
 * and it is a secret until redeemed. [toString] leaves it out, so a log line that holds the object never holds the link.
 */
@Serializable
data class CreatedLink(
    @SerialName("id") val id: String,
    /** `<public URL>/join#t=<token>`. Never log it. */
    @SerialName("url") val url: String,
    @SerialName("expires_at") @Serializable(with = InstantSerializer::class) val expiresAt: Instant,
) {
    override fun toString(): String = "CreatedLink(id=$id, expiresAt=$expiresAt)"
}

/**
 * A recovery link just made (`POST …/recovery`): the same, and whose access it restores. [toString] leaves the [url]
 * out.
 */
@Serializable
data class CreatedRecoveryLink(
    @SerialName("id") val id: String,
    /** Secret until redeemed. Never log it. */
    @SerialName("url") val url: String,
    @SerialName("expires_at") @Serializable(with = InstantSerializer::class) val expiresAt: Instant,
    /** Whose access it restores. */
    @SerialName("person") val person: PersonRef,
) {
    override fun toString(): String = "CreatedRecoveryLink(id=$id, expiresAt=$expiresAt, person=$person)"
}

/** The resource (in Family Hub a module) a connection is for: the hub sends its id, or an object with one. */
data class ResourceRef(val id: String, val name: String? = null)

/**
 * `GET /api/account/connections` (`Connection` on iOS, renamed: the app has its own): an AI connection (an OAuth grant) of the account, or an application's standing key.
 */
data class AccountConnection(
    /** What `DELETE /api/account/connections/{id}` takes (`grant_id`, else a bare `id`). */
    val id: String,
    val resource: ResourceRef,
    /** "chatgpt", "claude", … */
    val assistant: String,
    val clientName: String,
    val label: String?,
    val person: PersonRef,
    val createdAt: Instant?,
    val lastUsedAt: Instant?,
)

/** Reads the connections list Go may answer as `null`: empty (`list(_:)` of the iOS client). */
internal object ConnectionsJson : WireStrategy<List<AccountConnection>>("familyhub.AccountConnections") {
    override fun read(root: JsonElement): List<AccountConnection> =
        if (root is JsonNull) emptyList() else root.arr().map(ConnectionJson::connection)
}

/** Reads a connection by the rules of the Swift model: `grant_id`, else `id`; a resource as a string or an object. */
internal object ConnectionJson {
    fun connection(root: JsonElement): AccountConnection {
        val o = root.obj()
        val grant = o.optional("grant_id")?.str()
        val bare = o.optional("id")?.str()
        val id = grant?.takeIf { it.isNotEmpty() } ?: bare ?: throw SerializationException("a connection has no id")
        return AccountConnection(
            id = id,
            resource = resource(o.required("resource")),
            assistant = o.string("assistant"),
            clientName = o.string("client_name"),
            label = o.optional("label")?.str(),
            person = person(o.required("person")),
            createdAt = o.optional("created_at")?.time(),
            lastUsedAt = o.optional("last_used_at")?.time(),
        )
    }

    private fun resource(e: JsonElement): ResourceRef {
        if (e is JsonPrimitive) return ResourceRef(e.str())
        val o = e.obj()
        return ResourceRef(o.string("id"), o.optional("name")?.str())
    }

    private fun person(e: JsonElement): PersonRef {
        val o = e.obj()
        return PersonRef(id = o.string("id"), name = o.string("name"))
    }
}
