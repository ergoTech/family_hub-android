package familyhub.hubkit.client

import familyhub.hubkit.auth.AppConnectToken
import familyhub.hubkit.auth.KeyAttestation
import familyhub.hubkit.confirm.ConfirmDocument
import familyhub.hubkit.confirm.PendingConfirm
import familyhub.hubkit.discovery.DiscoveryFetch
import familyhub.hubkit.live.LiveConnection
import familyhub.hubkit.models.Account
import familyhub.hubkit.models.AccountConnection
import familyhub.hubkit.models.AdminAccount
import familyhub.hubkit.models.AdminAccountCreated
import familyhub.hubkit.models.AdminModule
import familyhub.hubkit.models.AdminWorkers
import familyhub.hubkit.models.Allowlist
import familyhub.hubkit.models.AuditEntry
import familyhub.hubkit.models.BundleCard
import familyhub.hubkit.models.CreatedLink
import familyhub.hubkit.models.CreatedRecoveryLink
import familyhub.hubkit.models.DeviceLink
import familyhub.hubkit.models.DeviceRegistered
import familyhub.hubkit.models.DeviceRegistration
import familyhub.hubkit.models.DeployRequest
import familyhub.hubkit.models.DeployerJob
import familyhub.hubkit.models.KeptModule
import familyhub.hubkit.models.Me
import familyhub.hubkit.models.ModuleAccess
import familyhub.hubkit.models.ModuleAlert
import familyhub.hubkit.models.ModuleDataChoice
import familyhub.hubkit.models.ModuleRelease
import familyhub.hubkit.models.ModuleStatus
import familyhub.hubkit.models.NotifySettings
import familyhub.hubkit.models.PushDevice
import familyhub.hubkit.models.ModuleVisibility
import familyhub.hubkit.models.Passkey
import familyhub.hubkit.models.PlanRequest
import familyhub.hubkit.models.PlanResponse
import familyhub.hubkit.models.SessionInfo
import familyhub.hubkit.models.SetupState
import familyhub.hubkit.models.SignedIn
import familyhub.hubkit.models.StepUp
import familyhub.hubkit.models.TelegramSettings
import familyhub.hubkit.models.TelegramUpdate
import familyhub.hubkit.models.TokenInfo
import familyhub.hubkit.models.TunnelCheck
import familyhub.hubkit.models.TunnelModuleUpdate
import familyhub.hubkit.models.TunnelScope
import familyhub.hubkit.models.TunnelState
import familyhub.hubkit.models.WebAuthnOptions
import familyhub.hubkit.push.NotifyKind
import familyhub.hubkit.tabs.FormRequest
import familyhub.hubkit.tabs.ModuleForm
import familyhub.hubkit.tabs.TabActionRequest
import familyhub.hubkit.tabs.TabActionResult
import familyhub.hubkit.tabs.TabDocument
import familyhub.hubkit.tabs.TabPage
import familyhub.hubkit.tabs.TabPin

/**
 * Everything the app asks a hub, typed (`fh:ios/HubKit/Sources/HubKit/Client/HubAPI.swift`). [HubClient] implements
 * it over HTTP, `FakeHub` in memory, for debug builds, previews and tests. Every method throws [HubError] (or a
 * cancellation).
 *
 * Only discovery, a link's redemption, the app connect exchange, the sign-in and the step-up, `me`, the account, its
 * invites, people and
 * recovery links, passkeys (adding, renaming, removing), the device links and sessions, the audit logs, the account's
 * deletion, the family's modules, their icons, the "all in one" connector, the tab pins and the module tabs, the list of
 * open confirmations, the person's notification switches, the tunnels and the superadmin's routes
 * (`/api/admin/...`, but the system's log) exist yet; the rest of the iOS interface (other writes, pushes)
 * joins with the tasks that need it.
 */
interface HubApi {
    /** `GET /.well-known/family-hub` of this hub. */
    suspend fun discovery(): DiscoveryFetch

    // Auth (`gk:docs/NATIVE.md`, "One-time links" and "Getting a token")

    /** `POST /api/auth/token`: what a one-time link is, before anything is redeemed. */
    suspend fun tokenInfo(token: String): TokenInfo

    /**
     * `POST /api/auth/app-connect/token` (no session, native headers): the [code] of the page's callback and this
     * attempt's PKCE [verifier] for a device-link token, redeemed as any device link. Every refusal (an unknown, used or
     * expired code, a wrong verifier) is `not_found`; a wrong verifier does not use the code up.
     *
     * A hub that says `android_key_attestation` in discovery wants the [attestation] of this very exchange
     * ([AppAttest][familyhub.hubkit.auth.AppAttest]); without one, or with one it does not accept, the answer is
     * `attestation_invalid`, which does not use the code up either.
     */
    suspend fun exchangeAppConnect(code: String, verifier: String, attestation: KeyAttestation? = null): AppConnectToken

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

    /**
     * `GET /api/account/bundle`: the viewer's "all in one" connector and the services they can tick into it. `404
     * not_found` on a hub without it (before v1.17).
     */
    suspend fun bundle(): BundleCard

    /**
     * `PUT /api/account/bundle` with `{"modules": [<id>, …]}`: the complete list of the services in the bundle; answers
     * the card as it is then. Step-up only when it adds a service; `400 invalid` for one that is not on the card, and
     * nothing changes.
     */
    suspend fun setBundle(modules: List<String>): BundleCard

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

    // Notifications (`fh:internal/notify/switches.go`; no session of the app is needed, any session of the person does)

    /** `GET /api/me/notify`: whether the hub sends pushes, and the person's switch of every module that notifies. */
    suspend fun notifySettings(): NotifySettings

    /**
     * `PUT /api/me/notify/{module}`: the person's switch of one [kind] of a module. `404 not_found` for a module the
     * person may not use, `400 invalid` for a kind the module does not declare.
     */
    suspend fun setNotify(moduleId: String, kind: NotifyKind, on: Boolean)

    // The person's devices (`fh:docs/PUSH.md`, "Devices")

    /** `PATCH /api/me/devices/{device}`: «Ring this device»; `404 not_found` for a device that is not the person's. */
    suspend fun setDeviceRing(deviceId: String, ring: Boolean): PushDevice

    /**
     * `POST /api/me/devices/{device}/test`: the hub sends a test call or a test alert to the device at once, whatever its
     * «ring». [kind] is a call or an alert. `400 invalid` for an alert to a device without a token, `409 push_off`, `429`
     * after five tests of the person in ten minutes.
     *
     * @return the notification's id.
     */
    suspend fun testDevice(deviceId: String, kind: NotifyKind): String

    // This phone as a device (`fh:docs/PUSH.md`, "Devices" and "Android")

    /**
     * `PUT /api/me/devices/{device}`: puts this phone on the hub under its own random [deviceId], or gives it new values;
     * a new one is answered with its secret. `400 invalid` from a hub whose operator did not name this app, or for keys
     * whose proof does not hold; `409` `device_taken`, `too_many_devices` or `push_off`; `403 step_up_required` for new
     * keys from a session of another passkey than the device's.
     */
    suspend fun registerDevice(deviceId: String, registration: DeviceRegistration): DeviceRegistered

    /** `DELETE /api/me/devices/{device}`: the hub forgets the device and its keys; `404` when it has no such device. */
    suspend fun deleteDevice(deviceId: String)

    /**
     * `DELETE /api/me/sessions/{id}` (step-up for another session; the person's own is a sign-out): ends one session.
     * `404` when it ended meanwhile.
     */
    suspend fun deleteSession(id: String)

    /**
     * `POST /api/me/sessions/revoke` (step-up): ends every other session of the person. The hub answers this device's
     * new session, which the client keeps.
     */
    suspend fun revokeOtherSessions()

    /**
     * `GET /api/account/audit?before=<id>&limit=<n>`: the family's log, newest first (an owner reads all of it, a
     * member only their own entries). [before] is the id of the last entry read; null reads from the newest.
     */
    suspend fun accountAudit(before: String?, limit: Int): List<AuditEntry>

    /** `GET /api/admin/audit?before=<id>&limit=<n>` (the hub's administrator): the hub's own log, paged the same way. */
    suspend fun adminAudit(before: String?, limit: Int): List<AuditEntry>

    /**
     * `DELETE /api/account` (owner, step-up) with `{"confirm": <the family's name>}`: every module erases the family's
     * data, then the family goes; this device's session is forgotten. `502 upstream` names the module that failed
     * ([HubError.module]) and, when it is not installed, says `not_deployed` ([HubError.reason]); the family stays then.
     */
    suspend fun deleteAccount(confirm: String)

    /**
     * `DELETE /api/me` (step-up) with `{"confirm": <the person's own name>}`: the viewer deletes their own account, and
     * this device's session is forgotten; the family and its data stay. Refused before the step-up: `409 last_owner`
     * for the family's last owner, `409 superadmin` for the hub's superadmin. A hub that does not offer it
     * ([Account.selfDelete] is null) answers `404`.
     */
    suspend fun deleteMe(confirm: String)

    // The family's modules (the hub's `internal/admin`)

    /** `POST /api/account/modules/{id}/enable` or `/disable` (owner, step-up). */
    suspend fun setModuleEnabled(id: String, enabled: Boolean)

    /**
     * `PUT /api/account/modules/{id}/access` (owner, step-up): who of the family may use the module. Answers what the
     * hub stored (the owner's id dropped, sorted).
     */
    suspend fun setModuleAccess(id: String, access: ModuleAccess): ModuleAccess

    /**
     * `PUT /api/me/tabs/{id}` with `{"pinned": <bool>}` (`fh:docs/DESIGN.md`, "Tab pins"): the viewer's own pin of a
     * module's tab, which puts it in their tab bar. `404 not_found` for a module the viewer does not see, one that is
     * switched off or one without a tab.
     */
    suspend fun setTabPin(moduleId: String, pinned: Boolean)

    /**
     * `GET /api/me/tabs`: the modules the viewer sees among the family's services that declare a tab, each with whether
     * it is pinned to their tab bar (a pin never set is off). Hubs whose discovery says `tab_pins`.
     */
    suspend fun tabPins(): List<TabPin>

    /**
     * `GET /api/account/modules/{id}/tab?lang=<language>`: the module's tab for the viewer, in [language] (the one the
     * app is in). `404 not_found` for a module without a tab, `403 module_off` for one that is off, `502 upstream` for
     * one that is down or sent a document that breaks a rule.
     */
    suspend fun tab(moduleId: String, language: String): TabDocument

    /**
     * `POST /api/account/modules/{id}/tab/action?lang=<language>`: runs an action of a row, or of the document
     * ([TabActionRequest.document]); the module answers with the tab as it is now and perhaps a toast. A refusal is
     * `action_refused` (422): [HubError.refusal] is the module's sentence.
     */
    suspend fun tabAction(moduleId: String, language: String, request: TabActionRequest): TabActionResult

    /**
     * `GET /api/account/modules/{id}/tab/page?lang=&section=&row=`: the page of a row that says `page` (hubs whose
     * discovery says `tab_pages`). A row that is gone for the person is `gone` (404): [HubError.isGone].
     */
    suspend fun tabPage(moduleId: String, language: String, section: String, row: String): TabPage

    /**
     * `GET /api/account/modules/{id}/live/{session}` with a WebSocket upgrade: the viewer of a module's live [session]
     * (hubs whose discovery says `live`; `fh:docs/CONTRACT.md`, "Live sessions"). Returns once the upgrade is done. A
     * refusal before it is a [HubError] (`no_session`, `forbidden`, `rate_limited`, else `unreachable`); after it, a
     * close code ([familyhub.hubkit.live.LiveClose]). A new viewer closes the session's former one.
     */
    suspend fun openLive(moduleId: String, session: String): LiveConnection

    /**
     * `GET /api/account/modules/{id}/forms/{form}?lang=&section=&row=&action=`: the form [opener] opens, with the
     * module's key, prefill and notice. A module's refusal to open it is `form_refused` (422): [HubError.refusal].
     */
    suspend fun form(moduleId: String, formId: String, language: String, opener: TabActionRequest): ModuleForm

    /**
     * `POST /api/account/modules/{id}/forms/{form}?lang=`: the form's values (sealed ones only sealed) and the action
     * that opened it; the module answers like a tab action. A refusal is `form_refused` (422): [HubError.refusal],
     * [HubError.refusalField] and [HubError.refusalCode].
     */
    suspend fun submitForm(moduleId: String, formId: String, language: String, request: FormRequest): TabActionResult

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

    // Superadmin: families (gatekeeper `people`)

    /** `GET /api/admin/accounts`. */
    suspend fun adminAccounts(): List<AdminAccount>

    /** `POST /api/admin/accounts` (step-up): a new family and its owner's invite. */
    suspend fun createAdminAccount(name: String, ownerName: String): AdminAccountCreated

    /** `DELETE /api/admin/accounts/{id}` (step-up); [confirm] is the account's name. */
    suspend fun deleteAdminAccount(id: String, confirm: String)

    // Superadmin: modules (the hub's `internal/admin`)

    /** `GET /api/admin/modules`. */
    suspend fun adminModules(): List<AdminModule>

    /** `GET /api/admin/modules/kept`. */
    suspend fun keptModules(): List<KeptModule>

    /** `GET /api/admin/modules/{id}/release[?refresh=1]`. */
    suspend fun release(moduleId: String, refresh: Boolean = false): ModuleRelease

    /** `POST /api/admin/modules/plan`: may take minutes. */
    suspend fun plan(request: PlanRequest): PlanResponse

    /** `POST /api/admin/modules/{id}/deploy` (step-up). */
    suspend fun deploy(moduleId: String, request: DeployRequest): DeployerJob

    /** `POST /api/admin/modules/{id}/rollback` (step-up). */
    suspend fun rollback(moduleId: String): DeployerJob

    /** `POST /api/admin/modules/{id}/start` (step-up). */
    suspend fun start(moduleId: String): DeployerJob

    /** `POST /api/admin/modules/{id}/stop` (step-up). */
    suspend fun stop(moduleId: String): DeployerJob

    /**
     * `DELETE /api/admin/modules/{id}?data=keep|wipe` (step-up). Wiping the kept data of a module that is not installed
     * needs [confirm] = its id. Null when nothing was left to do (`204`).
     */
    suspend fun removeModule(id: String, data: ModuleDataChoice, confirm: String?): DeployerJob?

    /** `PUT /api/admin/modules/{id}/secrets` (step-up). The values are never read back. */
    suspend fun setSecrets(moduleId: String, values: Map<String, String>)

    /** `PUT /api/admin/modules/{id}/visibility` (step-up). */
    suspend fun setVisibility(moduleId: String, visibility: ModuleVisibility): AdminModule

    // Superadmin: a module's workers (the hub's `internal/workers`)

    /** `GET /api/admin/modules/{id}/workers`; `404` for a module that declares none. */
    suspend fun adminWorkers(moduleId: String): AdminWorkers

    /** `PUT /api/admin/modules/{id}/workers` (step-up): how many run at once, 1..max. */
    suspend fun setWorkerLimit(moduleId: String, limit: Int): AdminWorkers

    /** `POST /api/admin/modules/{id}/workers/{wid}/stop` (step-up): the worker goes within the grace (`202`). */
    suspend fun stopWorker(moduleId: String, id: String)

    /** `GET /api/admin/jobs/{id}`. */
    suspend fun job(id: String): DeployerJob

    /** `GET /api/admin/allowlist`. */
    suspend fun allowlist(): Allowlist

    /** `GET /api/admin/alerts`. */
    suspend fun alerts(): List<ModuleAlert>

    /** `GET /api/admin/alerts/telegram`. */
    suspend fun telegramSettings(): TelegramSettings

    /** `PUT /api/admin/alerts/telegram` (step-up). */
    suspend fun updateTelegramSettings(update: TelegramUpdate): TelegramSettings

    /** `POST /api/admin/alerts/telegram/test`. */
    suspend fun testTelegram()

    // Confirmations (`fh:docs/PUSH.md`, "Session routes")

    /**
     * `GET /api/me/confirms`: the viewer's open confirmations, newest first. A hub that has no such route answers `404`:
     * that is no confirmations, an empty list, not an error.
     */
    suspend fun pendingConfirms(): List<PendingConfirm>

    /**
     * `POST /api/me/confirms/{id}` with `{"decision": "approved"}` (step-up): only a confirmation the list marks
     * [PendingConfirm.web]; any other answers `403 device_required`, before the step-up is asked for. `409 decided` when it
     * has an answer already ([HubError.decidedState]), `410 expired` past its `expires_at`, `404` when it is not the
     * viewer's.
     */
    suspend fun approveConfirm(id: String)

    /** `POST /api/me/confirms/{id}` with `{"decision": "denied"}`: any confirmation, with no step-up; refused as [approveConfirm]. */
    suspend fun denyConfirm(id: String)

    /**
     * `GET /api/me/confirms/{id}?device=`: the confirmation as [device], a phone of the viewer's with device keys, answers
     * it: with that device's own capability ([ConfirmDocument.cap]) when the hub sent it there.
     */
    suspend fun confirmDocument(id: String, device: String): ConfirmDocument

    // Tunnels (`fh:docs/DESIGN.md` §8.12): the family's for its owner, the hub's for the superadmin

    /** `GET …/tunnel`: the whole card. A hub from before tunnels has no such route: [HubErrorCode.NotFound]. */
    suspend fun tunnel(scope: TunnelScope): TunnelState

    /**
     * `PUT …/tunnel/profile` (step-up): the text of a WireGuard profile, with its private key in it: the caller keeps no
     * copy, and nothing logs it. `400 invalid_profile` carries the problems (`TunnelProblem.of`). The hub may take up to
     * 45 seconds.
     */
    suspend fun uploadTunnelProfile(scope: TunnelScope, conf: String): TunnelState

    /** `DELETE …/tunnel` (step-up): the profile, the ticks and the settings. */
    suspend fun removeTunnel(scope: TunnelScope)

    /** `PUT …/tunnel/settings`: the general kill switch. */
    suspend fun setTunnelKillSwitch(scope: TunnelScope, on: Boolean): TunnelState

    /**
     * `PUT …/tunnel/modules/{id}`: the row, whole. Step-up only for one that opens the home network
     * ([TunnelModuleUpdate.opensHome]).
     */
    suspend fun setTunnelModule(scope: TunnelScope, moduleId: String, update: TunnelModuleUpdate): TunnelState

    /**
     * `POST …/tunnel/check`: the address the tunnel exits with, now. `409 no_profile` or `not_applied`, `429
     * rate_limited` past 6 a minute.
     */
    suspend fun checkTunnel(scope: TunnelScope): TunnelCheck

    /** `DELETE /api/admin/tunnel/families/{account}` (superadmin, step-up): a family's tunnel the hub left out. */
    suspend fun removeBrokenTunnel(account: String)
}
