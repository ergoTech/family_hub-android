package familyhub.hubkit.models

import java.time.Instant

/** A person's role in their account. */
enum class Role(val wire: String) {
    Owner("owner"),
    Member("member"),
}

/** The signed-in person (`person` of `GET /api/me`). */
data class MePerson(val id: String, val name: String, val role: Role, val superadmin: Boolean)

/** An account's id and name. */
data class AccountRef(val id: String, val name: String)

/** A person's id and name. */
data class PersonRef(val id: String, val name: String)

/** The once-shown notice after a recovery link of the person was redeemed (`gk:docs/NATIVE.md`, "The notice"). */
data class RecoveryNotice(
    /** `at`: when the access was restored. */
    val at: Instant,
    /** Who restored it. */
    val by: PersonRef,
)

/**
 * A recovery link someone made for the signed-in person that is still live (`pending_recovery` of `GET /api/me`).
 */
data class PendingRecovery(
    /** `created_by`: who made the link. */
    val createdBy: PersonRef,
    /** `expires_at`: when the link stops working. */
    val expiresAt: Instant,
)

/** `GET /api/me`. */
data class Me(
    val person: MePerson,
    val account: AccountRef,
    /** `step_up_until`: until when the session's step-up holds; null when it does not. */
    val stepUpUntil: Instant? = null,
    /** `recovery_notice`: present after a recovery, until acknowledged. */
    val recoveryNotice: RecoveryNotice? = null,
    /** `pending_recovery`: present while a recovery link made for this person is live. */
    val pendingRecovery: PendingRecovery? = null,
)

/** How a session's token travels (`gk:docs/NATIVE.md`, "Kind and label"). */
enum class SessionKind(val wire: String) {
    /** The session cookie. */
    Browser("browser"),

    /** `Authorization: Session <token>`. */
    App("app"),
}

/** `GET /api/me/passkeys`: one of the person's passkeys. */
data class Passkey(
    val id: String,
    val name: String,
    /** `created_at`. */
    val createdAt: Instant,
    /** `last_used_at`. */
    val lastUsedAt: Instant? = null,
    /** The app's name when the passkey's AAGUID is a known app's ("Family Hub AI"); null otherwise. */
    val app: String? = null,
)

/** `GET /api/me/sessions`: one of the person's live sessions, browser or app (`gk:docs/NATIVE.md`). */
data class SessionInfo(
    /** The public session id (`ses_…`). */
    val id: String,
    val kind: SessionKind,
    /** English, for logs: "Family Hub AI on iPhone". A localized UI builds its own text from the other fields. */
    val label: String,
    /** The browser or the app ("Chrome", "Family Hub AI"); null when unknown. */
    val client: String?,
    /** "iPhone", "Mac", ...; null when unknown. */
    val platform: String?,
    /** `created_at`. */
    val createdAt: Instant,
    /** `last_seen_at`. */
    val lastSeenAt: Instant,
    /** `expires_at`. */
    val expiresAt: Instant,
    /** The session of this request. */
    val current: Boolean,
)
