package familyhub.hubkit.client

import familyhub.hubkit.discovery.DiscoveryFetch
import familyhub.hubkit.models.Account
import familyhub.hubkit.models.Me
import familyhub.hubkit.models.ModuleAccess
import familyhub.hubkit.models.ModuleStatus
import familyhub.hubkit.models.Passkey
import familyhub.hubkit.models.SessionInfo
import familyhub.hubkit.models.SetupState

/**
 * Everything the app asks a hub, typed (`fh:ios/HubKit/Sources/HubKit/Client/HubAPI.swift`). [HubClient] implements
 * it over HTTP, `FakeHub` in memory, for debug builds, previews and tests. Every method throws [HubError] (or a
 * cancellation).
 *
 * Only discovery, `me`, the account, passkeys and sessions, and the family's modules and their icons exist yet; the
 * rest of the iOS interface (auth ceremonies, other writes, admin, pushes, tabs) joins with the tasks that need it.
 */
interface HubApi {
    /** `GET /.well-known/family-hub` of this hub. */
    suspend fun discovery(): DiscoveryFetch

    /** `GET /api/me`. */
    suspend fun me(): Me

    /** `GET /api/account`, with the hub's modules. */
    suspend fun account(): Account

    /** `GET /api/me/passkeys`. */
    suspend fun passkeys(): List<Passkey>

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
