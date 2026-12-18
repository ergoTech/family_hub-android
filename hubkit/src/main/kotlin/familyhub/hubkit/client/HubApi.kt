package familyhub.hubkit.client

import familyhub.hubkit.discovery.DiscoveryFetch
import familyhub.hubkit.models.Account
import familyhub.hubkit.models.AccountConnection
import familyhub.hubkit.models.CreatedLink
import familyhub.hubkit.models.CreatedRecoveryLink
import familyhub.hubkit.models.DeviceLink
import familyhub.hubkit.models.Me
import familyhub.hubkit.models.ModuleAccess
import familyhub.hubkit.models.ModuleStatus
import familyhub.hubkit.models.Passkey
import familyhub.hubkit.models.SessionInfo
import familyhub.hubkit.models.SetupState
import familyhub.hubkit.models.SignedIn
import familyhub.hubkit.models.StepUp
import familyhub.hubkit.models.TokenInfo
import familyhub.hubkit.models.WebAuthnOptions

/**
 * Everything the app asks a hub, typed (`fh:ios/HubKit/Sources/HubKit/Client/HubAPI.swift`). [HubClient] implements
 * it over HTTP, `FakeHub` in memory, for debug builds, previews and tests. Every method throws [HubError] (or a
 * cancellation).
 *
 * Only discovery, a link's redemption, the sign-in and the step-up, `me`, the account, its invites, people and
 * recovery links, passkeys (adding, renaming, removing) and the device links, sessions, and the family's modules and their icons exist yet; the rest of the iOS interface (other writes, admin, pushes, tabs) joins
 * with the tasks that need it.
 */
interface HubApi {
    /** `GET /.well-known/family-hub` of this hub. */
    suspend fun discovery(): DiscoveryFetch

    // Auth (`gk:docs/NATIVE.md`, "One-time links" and "Getting a token")

    /** `POST /api/auth/token`: what a one-time link is, before anything is redeemed. */
    suspend fun tokenInfo(token: String): TokenInfo

    /**
     * `POST /api/auth/register/begin` with a link's token: the creation options. [name] and [accountName] are the
     * invitee's and the new family's (the hub ignores them for `device` and `recovery`); null ones are left out.
     */
    suspend fun registerBegin(token: String, name: String?, accountName: String?): WebAuthnOptions

    /** `POST /api/auth/register/finish` with `"session_transport": "header"`: the client keeps the session. */
    suspend fun registerFinish(credential: ByteArray): SignedIn

    /** `POST /api/auth/login/begin`: discoverable request options. */
    suspend fun loginBegin(): WebAuthnOptions

    /** `POST /api/auth/login/finish` with `"session_transport": "header"`: the client keeps the session. */
    suspend fun loginFinish(credential: ByteArray): SignedIn

    /** `POST /api/auth/stepup/begin`: request options whose `allowCredentials` lists the person's passkeys. */
    suspend fun stepUpBegin(): WebAuthnOptions

    /** `POST /api/auth/stepup/finish`: the step-up holds until the answer's time; the session and its token stay. */
    suspend fun stepUpFinish(credential: ByteArray): StepUp

    /** `POST /api/auth/logout`; the session is forgotten on this device whatever the answer. */
    suspend fun logout()

    /** `GET /api/me`. */
    suspend fun me(): Me

    /** `GET /api/account`, with the hub's modules. */
    suspend fun account(): Account

    /** `DELETE /api/account/invites/{id}` (owner): revokes an open invite, whose link stops working. */
    suspend fun deleteInvite(id: String)

    /** `DELETE /api/me/recovery-notice`: the access-restored notice was shown, and is not shown again. */
    suspend fun acknowledgeRecoveryNotice()

    /**
     * `POST /api/account/invites` (owner, step-up): an invite for [name] (1–40 characters). The link in the answer is
     * shown once and never read again.
     */
    suspend fun createInvite(name: String): CreatedLink

    /** `DELETE /api/account/members/{id}` (owner, step-up): takes a person out of the family. */
    suspend fun removeMember(id: String)

    /**
     * `POST /api/account/members/{id}/recovery` (owner, step-up): a one-time link that gives [personId] their access back;
     * a new one replaces the older. `recovery_refused` when the recovery chain does not allow it.
     */
    suspend fun createMemberRecovery(personId: String): CreatedRecoveryLink

    /** `DELETE /api/account/members/{id}/recovery` (owner): withdraws the person's live recovery link. */
    suspend fun deleteMemberRecovery(personId: String)

    /** `POST /api/admin/owners/{id}/recovery` (the hub's administrator, step-up): the same for an owner of any family. */
    suspend fun createOwnerRecovery(personId: String): CreatedRecoveryLink

    /** `DELETE /api/admin/owners/{id}/recovery` (the hub's administrator). */
    suspend fun deleteOwnerRecovery(personId: String)

    /**
     * `GET /api/account/connections`: the AI connections of the account; an owner reads the whole family's, a member
     * their own.
     */
    suspend fun connections(): List<AccountConnection>

    /** `DELETE /api/account/connections/{id}`: ends a connection (the person's own, or any as an owner; step-up). */
    suspend fun revokeConnection(id: String)

    /** `GET /api/me/passkeys`. */
    suspend fun passkeys(): List<Passkey>

    /** `POST /api/me/passkeys/begin` (step-up): the creation options for one more passkey of the person. */
    suspend fun passkeyBegin(): WebAuthnOptions

    /**
     * `POST /api/me/passkeys/finish`: stores the passkey [credential] (raw JSON of the ceremony) made from
     * [passkeyBegin]'s options, under [name] (null: the hub names it); answers it.
     */
    suspend fun passkeyFinish(credential: ByteArray, name: String?): Passkey

    /** `PATCH /api/me/passkeys/{id}`: the passkey's new name. */
    suspend fun renamePasskey(id: String, name: String): Passkey

    /**
     * `DELETE /api/me/passkeys/{id}` (step-up): `409 conflict` for the person's only passkey. Every other session of the
     * person ends and every live device link is withdrawn; this session continues under a new token, which [HubClient]
     * stores.
     */
    suspend fun deletePasskey(id: String)

    /** `GET /api/me/device-links`: the person's live device links ("Connect a device"). */
    suspend fun deviceLinks(): List<DeviceLink>

    /**
     * `POST /api/me/device-links` (step-up): a one-time link that adds a passkey of a new device to the person. The link
     * in the answer is shown once and never read again; `409 conflict` while five wait already.
     */
    suspend fun createDeviceLink(): CreatedLink

    /** `DELETE /api/me/device-links/{id}`: withdraws a waiting link; `404` when it was used or expired meanwhile. */
    suspend fun deleteDeviceLink(id: String)

    /** `GET /api/me/sessions`. */
    suspend fun sessions(): List<SessionInfo>

    // The family's modules (the hub's `internal/admin`)

    /** `POST /api/account/modules/{id}/enable` or `/disable` (owner, step-up). */
    suspend fun setModuleEnabled(id: String, enabled: Boolean)

    /**
     * `PUT /api/account/modules/{id}/access` (owner, step-up): who of the family may use the module. Answers what the
     * hub stored (the owner's id dropped, sorted).
     */
    suspend fun setModuleAccess(id: String, access: ModuleAccess): ModuleAccess

    /** `GET /api/account/modules/{id}/setup`. */
    suspend fun setup(moduleId: String): SetupState

    /** `PUT /api/account/modules/{id}/setup` (step-up): every key "" signs out of a personal setup. */
    suspend fun putSetup(moduleId: String, values: Map<String, String>): SetupState

    /** `GET /api/account/modules/{id}/status`. */
    suspend fun moduleStatus(id: String): ModuleStatus

    /**
     * `GET /api/account/icons`: module id → the icon's hash, for the modules with an icon whose tiles the viewer
     * sees.
     */
    suspend fun moduleIcons(): Map<String, String>

    /**
     * `GET /api/account/icons/{id}?v=<hash>`: the PNG's bytes, unchecked (see `ModuleIcons`). [HubClient] reads an
     * answer only to one byte past `PngCheck.MAX_BYTES`, which the check then refuses as too large.
     */
    suspend fun moduleIcon(id: String, hash: String): ByteArray
}
