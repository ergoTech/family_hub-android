package familyhub.hubkit.client

import familyhub.hubkit.discovery.DiscoveryFetch
import familyhub.hubkit.models.Account
import familyhub.hubkit.models.Me
import familyhub.hubkit.models.Passkey
import familyhub.hubkit.models.SessionInfo

/**
 * Everything the app asks a hub, typed (`fh:ios/HubKit/Sources/HubKit/Client/HubAPI.swift`). `HubClient` will
 * implement it over HTTP, `FakeHub` in memory, for debug builds, previews and tests. Every method throws [HubError]
 * (or a cancellation).
 *
 * Only the reads of discovery, `me`, the account, passkeys and sessions exist yet; the rest of the iOS interface
 * (auth ceremonies, writes, admin, pushes, tabs) joins with the tasks that need it.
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
}
