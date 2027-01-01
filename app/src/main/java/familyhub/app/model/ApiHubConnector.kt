package familyhub.app.model

import familyhub.hubkit.client.ClientIdentity
import familyhub.hubkit.client.HubApi
import familyhub.hubkit.client.HubClient
import familyhub.hubkit.client.HubError
import familyhub.hubkit.client.HubErrorCode
import familyhub.hubkit.client.HubOrigin
import familyhub.hubkit.client.HubTransport
import familyhub.hubkit.client.SessionStore
import familyhub.hubkit.discovery.Discovery
import familyhub.hubkit.discovery.DiscoveryDocument
import familyhub.hubkit.discovery.DiscoveryVerdict
import familyhub.hubkit.models.Account
import familyhub.hubkit.models.AccountModule
import familyhub.hubkit.models.Me
import familyhub.hubkit.models.Role
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.withContext
import okhttp3.OkHttpClient
import familyhub.hubkit.tabs.ModuleTab as HubModuleTab

/**
 * The way to a hub (`HubConnector.discover` and `client(for:origin:personID:)` on iOS): its discovery check, then the
 * client its document describes.
 */
interface HubAccess {
    /**
     * Fetches the discovery document of the hub at [origin] and decides about it (`Discovery.check`).
     *
     * @throws HubError when the hub does not answer.
     */
    suspend fun check(origin: HubOrigin): DiscoveryVerdict

    /**
     * The client of the hub an `Ok` [document] describes, sending the saved session of [personId] (none when null);
     * null when the document names no client the app can make.
     */
    suspend fun client(document: DiscoveryDocument, personId: String?): HubApi?
}

/**
 * The real hubs over HTTPS: [Discovery.check], then [HubClient.fromDiscovery] with the document's `public_url` and
 * `csrf_header` and the person's session from [sessions] (`LiveConnector` on iOS).
 *
 * @param http the base OkHttp client the app's hub clients share.
 * @param isOnline whether the device has a network, asked when a request fails.
 */
class LiveHubAccess(
    private val identity: ClientIdentity,
    private val sessions: SessionStore,
    private val http: OkHttpClient = HubTransport.defaultClient,
    private val isOnline: () -> Boolean = { true },
) : HubAccess {
    override suspend fun check(origin: HubOrigin): DiscoveryVerdict =
        Discovery.check(origin, identity, http = http, isOnline = isOnline)

    /**
     * The client reads the session from the store (a file and the Keystore) when it is made: off the main thread.
     * Its later store calls (a `no_session` answer, a sign-in, a rotation) run where its caller resumes.
     */
    override suspend fun client(document: DiscoveryDocument, personId: String?): HubApi? =
        withContext(Dispatchers.IO) { HubClient.fromDiscovery(document, identity, sessions, personId, http, isOnline) }
}

/**
 * Hubs that are [HubApi]s already (`FakeHub`): the discovery is the hub's own, and so is the client; a hub's session
 * is its own business. [apiFor] gives the hub at an origin, null for one that does not answer.
 */
class DirectHubAccess(private val apiFor: (HubOrigin) -> HubApi?) : HubAccess {
    override suspend fun check(origin: HubOrigin): DiscoveryVerdict =
        Discovery.verdict(api(origin).discovery(), linkOrigin = origin)

    override suspend fun client(document: DiscoveryDocument, personId: String?): HubApi? =
        document.origin?.let(apiFor)

    private fun api(origin: HubOrigin): HubApi = apiFor(origin) ?: throw HubError.unreachable()
}

/**
 * Reaches a saved hub (`ActiveHub.connect` on iOS): the discovery check against the saved origin, then a client for
 * the document with the saved person's session, then the person (`GET /api/me`).
 *
 * Every verdict but `Ok` (hub too old, app too old, not allowed, another origin, not a hub) is [HubProblem.Blocked],
 * and so is a document the app can make no client of. The screens that tell the verdicts apart (G4, G4b, G4c) will
 * need the verdict itself, not only this problem. The hub says whether this device is signed in, by answering
 * `GET /api/me` or `401 no_session`; a session the store has not got (or cannot read now) is no session.
 *
 * @param language the app's language, a BCP 47 tag, for the module tabs' labels.
 */
class ApiHubConnector(
    private val access: HubAccess,
    private val language: () -> String,
) : HubConnector {
    override suspend fun connect(hub: SavedHub): Connection {
        // A saved origin the app cannot read is a hub it has no way to reach.
        val origin = HubOrigin.parse(hub.origin) ?: return Connection.Failed(HubProblem.Unreachable)
        val document = try {
            when (val verdict = access.check(origin)) {
                is DiscoveryVerdict.Ok -> verdict.document
                else -> return Connection.Failed(HubProblem.Blocked)
            }
        } catch (e: CancellationException) {
            throw e
        } catch (e: HubError) {
            // Whatever the error, a hub that does not answer discovery is not reachable (`ActiveHub.connect`).
            return Connection.Failed(HubProblem.Unreachable, e.takeIf { it.isConnectivity })
        }
        val api = access.client(document, hub.personId) ?: return Connection.Failed(HubProblem.Blocked)
        val me = try {
            api.me()
        } catch (e: CancellationException) {
            throw e
        } catch (e: HubError) {
            return when {
                e.code == HubErrorCode.NoSession -> Connection.SignedOut
                else -> Connection.Failed(e.problem(), e)
            }
        }
        return Connection.SignedIn(ApiHubSession(api, document, language = language), me)
    }
}

/**
 * The shell's reads over a [HubApi]: the person (`GET /api/me`) and the account's modules (`GET /api/account`) give
 * the module tabs and the Services badge.
 *
 * The Admin badge (failed modules plus active alerts) is for the superadmin only: it needs `GET /api/admin/modules` and
 * `GET /api/admin/alerts`. Either one failing leaves the badge as it was (`refreshBadges` of the iOS `ActiveHub`).
 *
 * @param document the hub's verified discovery document. With `tab_pins` the hub keeps per-person tab pins: the bar
 *   shows the pinned tabs only.
 */
class ApiHubSession(
    override val api: HubApi,
    override val document: DiscoveryDocument,
    private val language: () -> String,
) : HubSession {
    override fun with(api: HubApi, document: DiscoveryDocument): HubSession = ApiHubSession(api, document, language)

    override suspend fun shell(me: Me?): ShellInfo {
        try {
            val person = me ?: api.me()
            // The lists of the Admin badge are read beside the account: they do not hold the shell back.
            val (account, admin) = coroutineScope {
                val lists = if (person.person.superadmin) async { adminLists() } else null
                api.account() to lists?.await()
            }
            return shellInfo(person, account, document.tabPins, language(), admin)
        } catch (e: HubError) {
            throw HubCallException(e.problem(), e)
        }
    }

    /** `try?` of Swift: the lists, or null when either read failed. */
    private suspend fun adminLists(): AdminLists? = try {
        coroutineScope {
            val modules = async { api.adminModules() }
            val alerts = async { api.alerts() }
            AdminLists(modules.await(), alerts.await())
        }
    } catch (e: CancellationException) {
        throw e
    } catch (_: HubError) {
        null
    }
}

/** The shell's part of [me] and [account] (fresh answers, or a snapshot's): the person, the module tabs, the badges. */
fun shellInfo(me: Me, account: Account, tabPins: Boolean, language: String, admin: AdminLists? = null): ShellInfo = ShellInfo(
    person = Person(name = me.person.name, superadmin = me.person.superadmin),
    moduleTabs = moduleTabs(account.modules, language, tabPins),
    badges = Badges(services = servicesBadge(account.modules, owner = me.person.role == Role.Owner)),
    me = me,
    account = account,
    admin = admin,
    keepsAdminBadge = me.person.superadmin && admin == null,
)

/**
 * Every module's tab (`ModuleTabItem.list`), in the account's order: the modules that are switched on and declare a
 * tab. With [pins] (discovery says `tab_pins`) a tab is pinned when the person pinned it, and a pin the hub did not send
 * is off; without, every tab is pinned. The label is the module's [AccountModule.displayName].
 */
fun moduleScreens(modules: List<AccountModule>, language: String, pins: Boolean): List<ModuleScreen> =
    modules.mapNotNull { module ->
        val tab: HubModuleTab = module.tab?.takeIf { module.enabled } ?: return@mapNotNull null
        ModuleScreen(
            id = module.id,
            label = module.displayName(language),
            pinned = !pins || tab.pinned == true,
            icon = tab.icon,
        )
    }

/** What the tab bar holds of [screens] (`ModuleTabItem.bar`): the pinned ones. */
fun tabBar(screens: List<ModuleScreen>): List<ModuleTab> = screens.filter { it.pinned }.map { ModuleTab(it.id, it.label, it.icon) }

/** The tab bar's module tabs (`ModuleTabItem.list` and `bar`): [moduleScreens] that are pinned. */
fun moduleTabs(modules: List<AccountModule>, language: String, pins: Boolean): List<ModuleTab> =
    tabBar(moduleScreens(modules, language, pins))

/**
 * The Services badge (`ActiveHub.Badges.services`), the web's rule: a personal service marks only when down; another
 * when (for the owner) it is not configured, or when it is configured and not healthy. A service with nothing to set
 * up (`has_setup: false`) counts as configured.
 */
fun servicesBadge(modules: List<AccountModule>, owner: Boolean): Int = modules.count { m ->
    val configured = m.configured || !m.showsSetup
    m.enabled && if (m.isPersonal) !m.healthy else (owner && !configured) || (configured && !m.healthy)
}

/** What the root shows for a failed call: no network or no answer is [HubProblem.Unreachable], else [HubProblem.Failed]. */
private fun HubError.problem(): HubProblem = if (isConnectivity) HubProblem.Unreachable else HubProblem.Failed
