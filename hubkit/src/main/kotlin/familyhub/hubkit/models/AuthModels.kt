package familyhub.hubkit.models

import familyhub.hubkit.client.InstantSerializer
import familyhub.hubkit.client.StrictBoolean
import familyhub.hubkit.client.StrictInt
import familyhub.hubkit.client.strictBoolean
import kotlinx.serialization.ExperimentalSerializationApi
import kotlinx.serialization.KSerializer
import kotlinx.serialization.SerialName
import kotlinx.serialization.Serializable
import kotlinx.serialization.builtins.nullable
import kotlinx.serialization.builtins.serializer
import kotlinx.serialization.descriptors.PrimitiveKind
import kotlinx.serialization.descriptors.PrimitiveSerialDescriptor
import kotlinx.serialization.descriptors.SerialDescriptor
import kotlinx.serialization.encoding.Decoder
import kotlinx.serialization.encoding.Encoder
import java.time.Instant

// The models of auth and `me`, as the hub writes them (`fh:ios/HubKit/Sources/HubKit/Models/AuthModels.swift`,
// `NativeModels.swift`, family-hub v1.11.0; `gk:docs/NATIVE.md` v0.9.0). Every wire name is spelled out with
// `@SerialName`. A key the Swift model reads with `decodeIfPresent` has a default here; the others are required, and
// `null` for one of them is an error, as in Swift.

/** A person's role in their account. */
@Serializable
enum class Role(val wire: String) {
    @SerialName("owner")
    Owner("owner"),

    @SerialName("member")
    Member("member"),
}

/** The signed-in person (`person` of `GET /api/me` and of a sign-in). */
@Serializable
data class MePerson(
    @SerialName("id") val id: String,
    @SerialName("name") val name: String,
    @SerialName("role") val role: Role,
    @SerialName("superadmin") @Serializable(with = StrictBoolean::class) val superadmin: Boolean,
)

/** An account's id and name. */
@Serializable
data class AccountRef(@SerialName("id") val id: String, @SerialName("name") val name: String)

/** A person's id and name. */
@Serializable
data class PersonRef(@SerialName("id") val id: String, @SerialName("name") val name: String)

/** The once-shown notice after a recovery link of the person was redeemed (`gk:docs/NATIVE.md`, "The notice"). */
@Serializable
data class RecoveryNotice(
    /** `at`: when the access was restored. */
    @SerialName("at") @Serializable(with = InstantSerializer::class) val at: Instant,
    /** Who restored it. */
    @SerialName("by") val by: PersonRef,
)

/**
 * A recovery link someone made for the signed-in person that is still live (`pending_recovery` of `GET /api/me`).
 */
@Serializable
data class PendingRecovery(
    /** `created_by`: who made the link. */
    @SerialName("created_by") val createdBy: PersonRef,
    /** `expires_at`: when the link stops working. */
    @SerialName("expires_at") @Serializable(with = InstantSerializer::class) val expiresAt: Instant,
)

/** `GET /api/me`. */
@Serializable
data class Me(
    @SerialName("person") val person: MePerson,
    @SerialName("account") val account: AccountRef,
    /** `step_up_until`: until when the session's step-up holds; null when it does not. */
    @SerialName("step_up_until") @Serializable(with = InstantSerializer::class) val stepUpUntil: Instant? = null,
    /** `recovery_notice`: present after a recovery, until acknowledged. */
    @SerialName("recovery_notice") val recoveryNotice: RecoveryNotice? = null,
    /** `pending_recovery`: present while a recovery link made for this person is live. */
    @SerialName("pending_recovery") val pendingRecovery: PendingRecovery? = null,
)

/** How a session's token travels (`gk:docs/NATIVE.md`, "Kind and label"). */
@Serializable
enum class SessionKind(val wire: String) {
    /** The session cookie. */
    @SerialName("browser")
    Browser("browser"),

    /** `Authorization: Session <token>`. */
    @SerialName("app")
    App("app"),
}

/** `GET /api/me/passkeys`: one of the person's passkeys. */
@Serializable
data class Passkey(
    @SerialName("id") val id: String,
    @SerialName("name") val name: String,
    /** `created_at`. */
    @SerialName("created_at") @Serializable(with = InstantSerializer::class) val createdAt: Instant,
    /** `last_used_at`. */
    @SerialName("last_used_at") @Serializable(with = InstantSerializer::class) val lastUsedAt: Instant? = null,
    /** The app's name when the passkey's AAGUID is a known app's ("Family Hub AI"); null otherwise. */
    @SerialName("app") val app: String? = null,
)

/** `GET /api/me/device-links`: a device link of the person that waits to be opened (no URL: it is answered once, at creation). */
@Serializable
data class DeviceLink(
    @SerialName("id") val id: String,
    /** `created_at`. */
    @SerialName("created_at") @Serializable(with = InstantSerializer::class) val createdAt: Instant,
    /** `expires_at`. */
    @SerialName("expires_at") @Serializable(with = InstantSerializer::class) val expiresAt: Instant,
)

/** `GET /api/me/sessions`: one of the person's live sessions, browser or app (`gk:docs/NATIVE.md`). */
@Serializable
data class SessionInfo(
    /** The public session id (`ses_…`). */
    @SerialName("id") val id: String,
    @SerialName("kind") val kind: SessionKind,
    /** English, for logs: "Family Hub AI on iPhone". A localized UI builds its own text from the other fields. */
    @SerialName("label") val label: String,
    /** The browser or the app ("Chrome", "Family Hub AI"); null when unknown. */
    @SerialName("client") val client: String? = null,
    /** "iPhone", "Mac", ...; null when unknown. */
    @SerialName("platform") val platform: String? = null,
    /** `created_at`. */
    @SerialName("created_at") @Serializable(with = InstantSerializer::class) val createdAt: Instant,
    /** `last_seen_at`. */
    @SerialName("last_seen_at") @Serializable(with = InstantSerializer::class) val lastSeenAt: Instant,
    /** `expires_at`. */
    @SerialName("expires_at") @Serializable(with = InstantSerializer::class) val expiresAt: Instant,
    /** The session of this request. */
    @SerialName("current") @Serializable(with = StrictBoolean::class) val current: Boolean,
)

/** The kind of a one-time link. A kind of a newer contract is kept as [Other]. */
@Serializable(with = InviteKind.Serializer::class)
sealed interface InviteKind {
    /** The kind as the hub writes it. */
    val wire: String

    data object Setup : InviteKind { override val wire = "setup" }

    data object Owner : InviteKind { override val wire = "owner" }

    data object Member : InviteKind { override val wire = "member" }

    data object Device : InviteKind { override val wire = "device" }

    data object Recovery : InviteKind { override val wire = "recovery" }

    data class Other(override val wire: String) : InviteKind

    companion object {
        private val known = listOf(Setup, Owner, Member, Device, Recovery).associateBy { it.wire }

        /** Reads the hub's `kind`. */
        fun fromWire(wire: String): InviteKind = known[wire] ?: Other(wire)
    }

    /** A JSON string. */
    object Serializer : KSerializer<InviteKind> {
        override val descriptor: SerialDescriptor =
            PrimitiveSerialDescriptor("familyhub.InviteKind", PrimitiveKind.STRING)

        override fun deserialize(decoder: Decoder): InviteKind = fromWire(decoder.decodeString())

        override fun serialize(encoder: Encoder, value: InviteKind) = encoder.encodeString(value.wire)
    }
}

/** `POST /api/auth/token`: what a link is, before anything is redeemed. */
@Serializable
data class TokenInfo(
    @SerialName("kind") val kind: InviteKind,
    /** The invitee's name; for `device` and `recovery`, the person the link belongs to. */
    @SerialName("name") val name: String,
    @SerialName("account_name") val accountName: String? = null,
    /** An owner invite into an account that has an owner already. A missing key or `null` is false. */
    @SerialName("co_owner") @Serializable(with = NullAsFalse::class) val coOwner: Boolean = false,
    /** For `recovery`: who made the link. */
    @SerialName("issued_by") val issuedBy: String? = null,
)

/**
 * The WebAuthn options of a ceremony's begin, exactly as the hub sent them (the JSON object of `options`). HubKit does
 * not read them: the platform passkey API or the app authenticator does.
 */
class WebAuthnOptions(json: ByteArray) {
    private val bytes = json.copyOf()

    /** The JSON object of `options`, UTF-8. */
    val json: ByteArray get() = bytes.copyOf()

    override fun equals(other: Any?): Boolean = other is WebAuthnOptions && other.bytes.contentEquals(bytes)

    override fun hashCode(): Int = bytes.contentHashCode()

    override fun toString(): String = "WebAuthnOptions(${bytes.size} bytes)"
}

/**
 * A session's secret, handed to a native client by a sign-in or a rotation (`gk:docs/NATIVE.md`, `SessionToken`).
 * [toString] never prints the token.
 */
@Serializable
data class SessionToken(
    /** The public session id (`ses_…`). */
    @SerialName("id") val id: String,
    /** The 43-character token. Never log it. */
    @SerialName("token") val token: String,
    /** Required on the wire, as in Swift's `Codable`. */
    @SerialName("kind") val kind: SessionKind,
    /** The absolute end (7 days after sign-in). */
    @SerialName("expires_at") @Serializable(with = InstantSerializer::class) val expiresAt: Instant,
    /** The session also ends after this long without a request. */
    @SerialName("idle_timeout_seconds") @Serializable(with = StrictInt::class) val idleTimeoutSeconds: Int,
) {
    override fun toString(): String = "SessionToken($id, ${kind.wire}, expires $expiresAt)"

    companion object {
        /** A well-formed token: 43 characters of base64url. */
        fun isWellFormed(token: String): Boolean = token.length == 43 &&
            token.all { it in 'A'..'Z' || it in 'a'..'z' || it in '0'..'9' || it == '-' || it == '_' }
    }
}

/**
 * The answer of `login/finish` and `register/finish`: who signed in. With the header transport the hub also hands
 * over the session; the client keeps it.
 */
@Serializable
data class SignedIn(
    @SerialName("person") val person: MePerson,
    @SerialName("account") val account: AccountRef,
    /** The session, with `"session_transport": "header"`. */
    @SerialName("session") val session: SessionToken? = null,
)

/** The answer of `stepup/finish`. */
@Serializable
data class StepUp(
    /** Until when the step-up holds (5 minutes). */
    @SerialName("step_up_until") @Serializable(with = InstantSerializer::class) val stepUpUntil: Instant,
)

/** The answer of a rotation (`POST /api/me/sessions/revoke`, `DELETE /api/me/passkeys/{id}`) to a native client. */
@Serializable
internal data class RotatedSession(@SerialName("session") val session: SessionToken)

/** A Boolean the hub may leave out or send as `null`: both are false (Swift's `decodeIfPresent(Bool.self) ?? false`). */
@OptIn(ExperimentalSerializationApi::class)
internal object NullAsFalse : KSerializer<Boolean> {
    override val descriptor: SerialDescriptor = Boolean.serializer().nullable.descriptor

    override fun deserialize(decoder: Decoder): Boolean {
        if (decoder.decodeNotNullMark()) return strictBoolean(decoder)
        decoder.decodeNull()
        return false
    }

    override fun serialize(encoder: Encoder, value: Boolean) = encoder.encodeBoolean(value)
}
