package familyhub.fakehub

import familyhub.hubkit.client.HubApi
import familyhub.hubkit.client.HubError
import familyhub.hubkit.client.HubErrorCode
import familyhub.hubkit.discovery.DiscoveryDocument
import familyhub.hubkit.discovery.DiscoveryFetch
import familyhub.hubkit.models.Account
import familyhub.hubkit.models.AccountModule
import familyhub.hubkit.models.AccountRef
import familyhub.hubkit.models.InviteRow
import familyhub.hubkit.models.Me
import familyhub.hubkit.models.MePerson
import familyhub.hubkit.models.Member
import familyhub.hubkit.models.ModuleAccess
import familyhub.hubkit.models.Passkey
import familyhub.hubkit.models.PendingRecovery
import familyhub.hubkit.models.PersonRef
import familyhub.hubkit.models.RecoveryLinkInfo
import familyhub.hubkit.models.RecoveryState
import familyhub.hubkit.models.Role
import familyhub.hubkit.models.SessionInfo
import familyhub.hubkit.models.SessionKind
import kotlinx.coroutines.delay
import java.time.Duration
import java.time.Instant

/**
 * A whole hub in memory, for debug builds, previews and tests (`fh:ios/HubKit/Sources/HubKit/Fakes/FakeHub.swift`):
 * [HubApi] with the hub's rules where the app can see them (a session, the owner and superadmin marks), seeded from
 * the hub web's mocks, made-up people included (`FakeHubSeed.kt`). The global states the app must show are switches
 * ([Conditions]). Never part of a release build.
 *
 * Not real: sign-in (there is no ceremony yet), and time: nothing moves on its own.
 *
 * @param scenario the web mocks' scenario.
 * @param conditions the global states.
 * @param origin the hub's address.
 * @param latency a delay before every answer, for previews that show loading states.
 * @param now the clock.
 */
class FakeHub(
    scenario: Scenario = Scenario.Default,
    conditions: Conditions = Conditions(),
    val origin: String = DEFAULT_ORIGIN,
    private val latency: Duration = Duration.ZERO,
    private val now: () -> Instant = Instant::now,
    stepUpFresh: Boolean = false,
) : HubApi {
    /** The global states (`fh:ios/design/IA.md` §8) as switches. */
    data class Conditions(
        /** Every call throws [HubErrorCode.Offline]. */
        val offline: Boolean = false,
        /** Every call throws [HubErrorCode.Unreachable] (a proxy's 502 page). */
        val unreachable: Boolean = false,
        /** What discovery answers. */
        val discovery: DiscoveryMode = DiscoveryMode.Current,
        /** Discovery says `app_connect: true`. */
        val appConnect: Boolean = false,
        /** Discovery says `app_attest: true`: App Connect needs an Apple attestation an Android app cannot make. */
        val appAttest: Boolean = false,
    )

    /** What `discovery()` answers (`FakeHub.DiscoveryMode` on iOS). */
    sealed interface DiscoveryMode {
        /** A hub at API and native level 1 with every native feature on. */
        data object Current : DiscoveryMode

        /** `404`: a hub from before the app ("hub too old"). */
        data object Missing : DiscoveryMode

        /** A hub whose API level is [level] (above 1: "app too old"; 0: "hub too old"). */
        data class ApiLevel(val level: Int) : DiscoveryMode

        /** A hub with the native transport off ("not allowed"). */
        data object NativeSessionsOff : DiscoveryMode
    }

    /** The CSRF header the discovery document names. */
    val csrfHeader = "X-Family-Hub"

    private val lock = Any()
    private var conditions = conditions
    private var db: State

    init {
        val t = now()
        val seed = FakeData.seed(scenario, t)
        db = if (stepUpFresh) seed.copy(stepUpUntil = t.plus(STEP_UP_WINDOW)) else seed
    }

    // Switches

    /** The current conditions. */
    fun conditions(): Conditions = synchronized(lock) { conditions }

    /** Replaces the conditions. */
    fun setConditions(c: Conditions) = synchronized(lock) { conditions = c }

    /** Sets one condition. */
    fun update(change: (Conditions) -> Conditions) = synchronized(lock) { conditions = change(conditions) }

    /** Ends the step-up. */
    fun expireStepUp() = synchronized(lock) { db = db.copy(stepUpUntil = Instant.MIN) }

    /** Grants a fresh step-up. */
    fun grantStepUp() = synchronized(lock) { db = db.copy(stepUpUntil = now().plus(STEP_UP_WINDOW)) }

    /** Ends the session on the hub's side: the next call answers `no_session`. */
    fun endSession() = synchronized(lock) {
        db = db.copy(sessions = db.sessions.filter { it.id != db.sessionId }, viewer = null, sessionId = null)
    }

    /** Forgets the session on this device without asking the hub: the next call answers `no_session` as well. */
    fun forgetSession() = synchronized(lock) { db = db.copy(viewer = null, sessionId = null) }

    /**
     * The name of the viewer's family, or null with nobody signed in. A hub with a viewer is one the app has saved
     * (`seedFake` on iOS): the family's name is the saved hub's name.
     */
    fun viewerFamilyName(): String? = synchronized(lock) {
        val person = db.people.firstOrNull { it.id == db.viewer } ?: return null
        db.accounts.firstOrNull { it.id == person.account }?.name
    }

    /** The scenario the hub was seeded with. */
    val scenario: Scenario get() = synchronized(lock) { db.scenario }

    // Gates

    private suspend fun gate() {
        if (latency > Duration.ZERO) delay(latency.toMillis())
        val c = conditions()
        if (c.offline) throw HubError.offline()
        if (c.unreachable) throw HubError.unreachable(status = 502, message = "the hub answered 502 without JSON")
    }

    private fun fail(status: Int, code: String, message: String) = HubError(HubErrorCode.fromWire(code), status, message)

    /** The rules of a route: a session. Moves the session's last-seen mark. */
    private fun viewer(): MPerson {
        val id = db.viewer
        val person = id?.let { v -> db.people.firstOrNull { it.id == v } } ?: throw fail(401, "no_session", "no session")
        val session = db.sessionId
        db = db.copy(sessions = db.sessions.map { if (it.id == session) it.copy(lastSeenAt = now()) else it })
        return person
    }

    // Discovery

    override suspend fun discovery(): DiscoveryFetch {
        gate()
        val conditions = conditions()
        val mode = conditions.discovery
        if (mode == DiscoveryMode.Missing) return DiscoveryFetch.Missing
        val gatekeeper = DiscoveryDocument.Gatekeeper(
            nativeLevel = 1,
            publicUrl = origin,
            rpId = origin.substringAfter("://").substringBefore('/').substringBefore(':'),
            csrfHeader = csrfHeader,
            nativeSessions = mode != DiscoveryMode.NativeSessionsOff,
            deviceLinks = true,
            recovery = true,
            appConnect = conditions.appConnect,
            appAttest = conditions.appAttest,
        )
        return DiscoveryFetch.Document(
            DiscoveryDocument(
                name = "Family Hub",
                version = "1.5.0",
                apiLevel = (mode as? DiscoveryMode.ApiLevel)?.level ?: 1,
                gatekeeper = gatekeeper,
                app = DiscoveryDocument.AppLinks(scheme = "familyhub", appStoreUrl = null),
                push = true,
                watchAlerts = true,
                // Every person starts with every tab pinned (`TabPinMode.startsOn` of the iOS fake).
                tabPins = true,
            ),
        )
    }

    // Me

    override suspend fun me(): Me {
        gate()
        return synchronized(lock) { me(viewer()) }
    }

    private fun me(v: MPerson): Me {
        val account = db.accounts.firstOrNull { it.id == v.account }
        val t = now()
        return Me(
            person = MePerson(v.id, v.name, v.role, v.superadmin),
            account = AccountRef(v.account, account?.name.orEmpty()),
            stepUpUntil = db.stepUpUntil.takeIf { it > t },
            pendingRecovery = liveRecovery(v)?.let { PendingRecovery(it.createdBy, it.expiresAt) },
        )
    }

    override suspend fun passkeys(): List<Passkey> {
        gate()
        return synchronized(lock) {
            val v = viewer()
            db.passkeys.filter { it.person == v.id }
                .map { Passkey(it.id, it.name, it.createdAt, it.lastUsedAt, it.app) }
        }
    }

    override suspend fun sessions(): List<SessionInfo> {
        gate()
        return synchronized(lock) {
            val v = viewer()
            val t = now()
            db.sessions
                .filter { it.person == v.id && it.expiresAt > t && Duration.between(it.lastSeenAt, t) < IDLE_TIMEOUT }
                .map { s ->
                    SessionInfo(
                        id = s.id, kind = s.kind, label = label(s), client = s.client, platform = s.platform,
                        createdAt = s.createdAt, lastSeenAt = s.lastSeenAt, expiresAt = s.expiresAt,
                        current = s.id == db.sessionId,
                    )
                }
                // The current one first, then by `last_seen_at`, newest first.
                .sortedWith(compareByDescending<SessionInfo> { it.current }.thenByDescending { it.lastSeenAt })
        }
    }

    /** The label as the hub builds it (`gk:docs/NATIVE.md`, "Kind and label"). */
    private fun label(s: MSession): String = when {
        s.client != null && s.platform != null -> "${s.client} on ${s.platform}"
        s.client != null -> s.client
        s.platform != null -> "${if (s.kind == SessionKind.App) "App" else "Browser"} on ${s.platform}"
        else -> if (s.kind == SessionKind.App) "App" else "Browser"
    }

    // Account

    override suspend fun account(): Account {
        gate()
        return synchronized(lock) {
            val v = viewer()
            val account = db.accounts.firstOrNull { it.id == v.account }
            val members = db.people.filter { it.account == v.account }.map { p ->
                Member(p.id, p.name, p.role, p.joinedAt, you = p.id == v.id, recovery = recoveryState(p, v))
            }
            val t = now()
            // Invites are the owners' business: a member sees the account but not its pending invites.
            val invites = if (v.role != Role.Owner) {
                emptyList()
            } else {
                db.invites
                    .filter { it.account == v.account && it.kind == InviteKind.Member && !it.used && it.expiresAt > t }
                    .map { InviteRow(it.id, it.name, it.expiresAt) }
            }
            val modules = visible(v.account)
                .map { it to switchOf(v.account, it.id) }
                .filter { (_, s) -> v.role == Role.Owner || (s.enabled && allows(s.access, v)) }
                .map { (m, s) ->
                    val module = accountModule(m, s)
                    // The owner reads who may use each module; a member never does. The tab carries the viewer's pin.
                    module.copy(
                        access = if (v.role == Role.Owner) s.access else null,
                        tab = module.tab?.copy(pinned = true),
                    )
                }
            // Person-scoped services the viewer left (`leaving`) join with the personal setups.
            Account(v.account, account?.name.orEmpty(), members, invites, modules, leaving = emptyList())
        }
    }

    private fun visible(account: String): List<MModule> =
        db.modules.filter { it.visibleToAll || account in it.visibleTo }

    /** The account's switch of a module; one that was never set is off (the hub creates it on first read). */
    private fun switchOf(account: String, module: String): MSwitch =
        db.switches.firstOrNull { it.account == account && it.module == module }
            ?: MSwitch(account, module, enabled = false, set = emptyMap(), healthy = true)

    private fun configured(m: MModule, s: MSwitch): Boolean =
        m.manifest.requiredSetup.all { s.set[it] == true } && s.error == null

    private fun accountModule(m: MModule, s: MSwitch): AccountModule = AccountModule(
        id = m.id,
        name = m.manifest.name,
        description = m.manifest.description,
        enabled = s.enabled,
        configured = configured(m, s),
        healthy = s.healthy && m.state == ModuleState.Running,
        mcpUrl = "$origin/mcp/${m.id}",
        setupScope = m.manifest.setupScope,
        // A tab is for the people who see the module among the family's services: on only.
        tab = if (s.enabled) FakeData.tabs[m.id] else null,
    )

    private fun allows(access: ModuleAccess, person: MPerson): Boolean =
        person.role == Role.Owner || access.mode == ModuleAccess.Mode.All || person.id in access.people

    // Recovery

    /** `core.MayRecover`: an owner recovers a member or a co-owner of their account; the superadmin recovers owners. */
    private fun mayRecover(issuer: MPerson, target: MPerson): Boolean {
        if (issuer.id == target.id || target.superadmin) return false
        if (issuer.role == Role.Owner && issuer.account == target.account) return true
        return issuer.superadmin && target.role == Role.Owner
    }

    /** The person a recovery link belongs to, while its rules still hold. */
    private fun linkTarget(inv: MInvite): MPerson? {
        val person = db.people.firstOrNull { it.id == inv.personId } ?: return null
        if (person.account != inv.account) return null
        if (inv.kind == InviteKind.Recovery) {
            val issuer = db.people.firstOrNull { it.id == inv.createdBy } ?: return null
            if (!mayRecover(issuer, person)) return null
        }
        return person
    }

    private fun liveRecovery(person: MPerson): RecoveryLinkInfo? {
        val t = now()
        val inv = db.invites.lastOrNull {
            it.kind == InviteKind.Recovery && it.personId == person.id && !it.used && it.expiresAt > t
        } ?: return null
        if (linkTarget(inv) == null) return null
        val issuer = db.people.firstOrNull { it.id == inv.createdBy } ?: return null
        return RecoveryLinkInfo(inv.id, inv.createdAt, inv.expiresAt, PersonRef(issuer.id, issuer.name))
    }

    /** What the hub says about the viewer recovering a person: the key only when they may (the link, or `null`). */
    private fun recoveryState(person: MPerson, viewer: MPerson): RecoveryState =
        if (mayRecover(viewer, person)) RecoveryState.Allowed(liveRecovery(person)) else RecoveryState.NotAllowed

    companion object {
        const val DEFAULT_ORIGIN = "https://hub.example.org"

        /** The step-up window. */
        val STEP_UP_WINDOW: Duration = Duration.ofMinutes(5)

        /** A session idle for this long is gone from the list. */
        private val IDLE_TIMEOUT: Duration = Duration.ofHours(12)
    }
}
