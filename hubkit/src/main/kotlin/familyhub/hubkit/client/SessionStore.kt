package familyhub.hubkit.client

import java.time.Instant

/**
 * A session the app keeps for one person on one hub: the token and what the hub said about it. It is never logged:
 * [toString] leaves the token out (`fh:ios/HubKit/Sources/HubKit/Client/SessionStore.swift`, `StoredSession`).
 */
data class StoredSession(
    /** The hub's origin. */
    val origin: HubOrigin,
    /** The person the session belongs to. */
    val personId: String,
    /** The public session id (`ses_…`), to recognise "this device" in the sessions list. */
    val sessionId: String,
    /** The 43-character token. Never log it. */
    val token: String,
    /** The session's absolute end. */
    val expiresAt: Instant,
) {
    /** Never prints the token. */
    override fun toString(): String =
        "StoredSession($origin, $personId, $sessionId, expires ${HubJson.formatTime(expiresAt)})"
}

/**
 * Where the app's session tokens live, one per (hub origin, person id) (`SessionStore.swift`). On the device, files
 * sealed by a Keystore key ([FileSessionStore], `KeystoreSessionStore` in `:hubkit-android`); [InMemorySessionStore]
 * is for tests and the fake hub. A store that cannot be read right now (the device is locked) throws.
 */
interface SessionStore {
    /** The session for this person on this hub, if any. */
    fun session(origin: HubOrigin, personId: String): StoredSession?

    /** Saves (or replaces) a session. */
    fun save(session: StoredSession)

    /** Deletes the session for this person on this hub; nothing happens when there is none. */
    fun delete(origin: HubOrigin, personId: String)
}

/** A [SessionStore] in memory: nothing survives the process. */
class InMemorySessionStore : SessionStore {
    private val sessions = LinkedHashMap<Pair<HubOrigin, String>, StoredSession>()

    /** Every saved session, in the order saved. */
    val all: List<StoredSession> get() = synchronized(sessions) { sessions.values.toList() }

    override fun session(origin: HubOrigin, personId: String): StoredSession? =
        synchronized(sessions) { sessions[origin to personId] }

    override fun save(session: StoredSession) {
        synchronized(sessions) { sessions[session.origin to session.personId] = session }
    }

    override fun delete(origin: HubOrigin, personId: String) {
        synchronized(sessions) { sessions.remove(origin to personId) }
    }
}
