package familyhub.hubkit.client

import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import java.time.Instant

/**
 * A hub the app has signed in to, for the hub switcher (`fh:ios/HubKit/Sources/HubKit/Client/SavedHubs.swift`).
 * Nothing secret: the token is in the [SessionStore], under the same origin and person id.
 */
data class SavedHub(
    val origin: HubOrigin,
    /** The hub's name from discovery ("Family Hub"), or the family's name, as the app chooses to show it. */
    val name: String,
    /** The person signed in there (one person per hub on a device). */
    val personId: String,
    val personName: String,
    val lastUsedAt: Instant,
)

/**
 * The saved hubs: one record per origin, the most recently used first (`SavedHubs` on iOS). A record without a session
 * in the [SessionStore] is a hub to sign in to again.
 *
 * [JsonSavedHubs] keeps them as one JSON value; on Android in DataStore (`DataStoreSavedHubs` in `:hubkit-android`),
 * in memory for tests and fakes ([InMemorySavedHubs]).
 */
interface SavedHubs {
    /** Every saved hub, the most recently used first. */
    suspend fun all(): List<SavedHub>

    /** The most recently used hub. */
    suspend fun current(): SavedHub? = all().firstOrNull()

    /** Saves [hub], replacing the record of the same origin. */
    suspend fun save(hub: SavedHub)

    /** Marks the hub at [origin] as used [at] that time; nothing happens when there is none. */
    suspend fun touch(origin: HubOrigin, at: Instant = Instant.now())

    /** Forgets the hub at [origin]. Its session is the caller's to delete ([SessionStore.delete]). */
    suspend fun remove(origin: HubOrigin)

    companion object {
        /** The key of the JSON value: the iOS app's `UserDefaults` key. */
        const val KEY = "fh.savedHubs"
    }
}

/**
 * The saved hubs as one JSON array in a [Value]: the records with the keys of iOS (`origin`, `name`, `person_id`,
 * `person_name`, `last_used_at`), the most recently used first. A value that does not read as such a list, any record
 * of it included, is no saved hub at all, as on iOS.
 */
class JsonSavedHubs(private val value: Value) : SavedHubs {
    /** Where the JSON lives: one string, read, and changed in one atomic step. */
    interface Value {
        suspend fun read(): String?

        /** Replaces the value with [transform] of the current one, atomically. */
        suspend fun update(transform: (String?) -> String)
    }

    override suspend fun all(): List<SavedHub> = decode(value.read())

    override suspend fun save(hub: SavedHub) = change { list -> list.filter { it.origin != hub.origin } + hub }

    override suspend fun touch(origin: HubOrigin, at: Instant) = change { list ->
        list.map { if (it.origin == origin) it.copy(lastUsedAt = at) else it }
    }

    override suspend fun remove(origin: HubOrigin) = change { list -> list.filter { it.origin != origin } }

    private suspend fun change(transform: (List<SavedHub>) -> List<SavedHub>) =
        value.update { encode(transform(decode(it))) }

    companion object {
        /** The records of [json], the most recently used first; none when it is not such a list. */
        fun decode(json: String?): List<SavedHub> {
            if (json == null) return emptyList()
            val array = try {
                HubJson.parse(json) as? JsonArray
            } catch (_: IllegalArgumentException) {
                null
            } ?: return emptyList()
            val list = array.map { record(it) ?: return emptyList() }
            return list.sortedByDescending { it.lastUsedAt }
        }

        /** [list] as JSON, the most recently used first, keys sorted. */
        fun encode(list: List<SavedHub>): String {
            val array = JsonArray(
                list.sortedByDescending { it.lastUsedAt }.map { h ->
                    JsonObject(
                        sortedMapOf(
                            "origin" to JsonPrimitive(h.origin.string),
                            "name" to JsonPrimitive(h.name),
                            "person_id" to JsonPrimitive(h.personId),
                            "person_name" to JsonPrimitive(h.personName),
                            "last_used_at" to JsonPrimitive(HubJson.formatTime(h.lastUsedAt)),
                        ),
                    )
                },
            )
            return HubJson.json.encodeToString(JsonElement.serializer(), array)
        }

        private fun record(e: JsonElement): SavedHub? {
            val obj = e as? JsonObject ?: return null
            fun string(key: String): String? = (obj[key] as? JsonPrimitive)?.takeIf { it.isString }?.content
            return SavedHub(
                origin = string("origin")?.let(HubOrigin::parse) ?: return null,
                name = string("name") ?: return null,
                personId = string("person_id") ?: return null,
                personName = string("person_name") ?: return null,
                lastUsedAt = string("last_used_at")?.let(HubJson::parseTime) ?: return null,
            )
        }
    }
}

/** Saved hubs in memory: nothing survives the process. For tests, previews and fakes. */
class InMemorySavedHubs private constructor(private val memory: Memory) : SavedHubs by JsonSavedHubs(memory) {
    constructor() : this(Memory())

    /** The JSON value as it would be stored. */
    val json: String? get() = memory.json

    private class Memory : JsonSavedHubs.Value {
        @Volatile
        var json: String? = null

        override suspend fun read(): String? = json

        override suspend fun update(transform: (String?) -> String) {
            synchronized(this) { json = transform(json) }
        }
    }
}
