package familyhub.app.model

import familyhub.hubkit.client.HubApi
import familyhub.hubkit.client.HubError
import familyhub.hubkit.client.HubErrorCode
import familyhub.hubkit.client.HubOrigin
import familyhub.hubkit.discovery.Discovery
import familyhub.hubkit.discovery.DiscoveryVerdict
import familyhub.hubkit.models.AccountModule
import familyhub.hubkit.models.Role
import kotlinx.coroutines.CancellationException
import familyhub.hubkit.tabs.ModuleTab as HubModuleTab

/**
 * Reaches a hub through its [HubApi]: discovery, then the person (`ActiveHub.connect` on iOS).
 *
 * Discovery is decided by [Discovery.verdict] against the saved hub's origin: every verdict but `Ok` (hub too old,
 * app too old, not allowed, another origin, not a hub) is [HubProblem.Blocked]. The screens that tell the verdicts
 * apart (G4, G4b, G4c) will need the verdict itself, not only this problem.
 *
 * Not done yet, and what stands in for it:
 * - There is no session store: the hub says whether this device is signed in, by answering `GET /api/me` or
 *   `401 no_session`.
 *
 * @param apiFor the client of a saved hub, or null for a hub the app has no way to reach.
 * @param language the app's language, a BCP 47 tag, for the module tabs' labels.
 */
class ApiHubConnector(
    private val apiFor: (SavedHub) -> HubApi?,
    private val language: () -> String,
) : HubConnector {
    override suspend fun connect(hub: SavedHub): Connection {
        val api = apiFor(hub) ?: return Connection.Failed(HubProblem.Unreachable)
        // A saved origin the app cannot read is a hub it has no way to reach.
        val origin = HubOrigin.parse(hub.origin) ?: return Connection.Failed(HubProblem.Unreachable)
        val document = try {
            when (val verdict = Discovery.verdict(api.discovery(), linkOrigin = origin)) {
                is DiscoveryVerdict.Ok -> verdict.document
                else -> return Connection.Failed(HubProblem.Blocked)
            }
        } catch (e: CancellationException) {
            throw e
        } catch (_: HubError) {
            // Whatever the error, a hub that does not answer discovery is not reachable (`ActiveHub.connect`).
            return Connection.Failed(HubProblem.Unreachable)
        }
        try {
            api.me()
        } catch (e: CancellationException) {
            throw e
        } catch (e: HubError) {
            return when {
                e.code == HubErrorCode.NoSession -> Connection.SignedOut
                else -> Connection.Failed(e.problem())
            }
        }
        return Connection.SignedIn(ApiHubSession(api, pins = document.tabPins, language = language))
    }
}

/**
 * The shell's reads over a [HubApi]: the person (`GET /api/me`) and the account's modules (`GET /api/account`) give
 * the module tabs and the Services badge.
 *
 * The Admin badge (failed modules plus active alerts) needs `GET /api/admin/modules` and `GET /api/admin/alerts`,
 * which `HubApi` does not have yet: it stays 0 until the admin calls join it.
 *
 * @param pins the hub keeps per-person tab pins (discovery's `tab_pins`): the bar shows the pinned tabs only.
 */
class ApiHubSession(
    private val api: HubApi,
    private val pins: Boolean,
    private val language: () -> String,
) : HubSession {
    override suspend fun shell(): ShellInfo {
        try {
            val me = api.me()
            val account = api.account()
            return ShellInfo(
                person = Person(name = me.person.name, superadmin = me.person.superadmin),
                moduleTabs = moduleTabs(account.modules, language(), pins),
                badges = Badges(services = servicesBadge(account.modules, owner = me.person.role == Role.Owner)),
            )
        } catch (e: HubError) {
            throw HubCallException(e.problem())
        }
    }
}

/**
 * The tab bar's module tabs (`ModuleTabItem.list` and `bar`): the modules that are switched on and declare a tab, in
 * the account's order. With [pins] only the ones the person pinned; without, every one. The label is the tab's title
 * in [language], else the module's name.
 */
fun moduleTabs(modules: List<AccountModule>, language: String, pins: Boolean): List<ModuleTab> =
    modules.mapNotNull { module ->
        val tab: HubModuleTab = module.tab?.takeIf { module.enabled } ?: return@mapNotNull null
        if (pins && tab.pinned != true) return@mapNotNull null
        ModuleTab(id = module.id, label = tab.label(language).ifEmpty { module.name })
    }

/**
 * The Services badge (`ActiveHub.Badges.services`), the web's rule: a personal service marks only when down; another
 * when (for the owner) it is not configured, or when it is configured and not healthy.
 */
fun servicesBadge(modules: List<AccountModule>, owner: Boolean): Int = modules.count { m ->
    m.enabled && if (m.isPersonal) !m.healthy else (owner && !m.configured) || (m.configured && !m.healthy)
}

/** What the root shows for a failed call: no network or no answer is [HubProblem.Unreachable], else [HubProblem.Failed]. */
private fun HubError.problem(): HubProblem = if (isConnectivity) HubProblem.Unreachable else HubProblem.Failed
