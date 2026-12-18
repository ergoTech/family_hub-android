package familyhub.app.model

import familyhub.hubkit.auth.AppAuthenticator
import familyhub.hubkit.auth.InMemoryAppKeyStore
import familyhub.hubkit.auth.RelyingParty
import familyhub.hubkit.client.HubApi
import familyhub.hubkit.client.HubError
import familyhub.hubkit.client.HubOrigin
import familyhub.hubkit.discovery.DiscoveryDocument
import familyhub.hubkit.discovery.DiscoveryVerdict
import familyhub.hubkit.models.Me
import familyhub.hubkit.models.SignedIn

/**
 * Hubs that answer what a test scripts, for the tests of the app's own state (the active hub's states, the tab bar)
 * that need answers no hub scenario gives: any badge, a hub that refuses, a person that changes. A hub it does not
 * hold does not answer. The scenarios of `FakeHub` (`:fakehub`) are what `FakeAppEnvironment` runs on.
 *
 * No hub of it answers a link or a sign-in ([access] finds none): the link flow's tests run on `FakeHub`.
 */
class ScriptedEnvironment(val hubs: List<ScriptedHub>, private val known: List<HubOrigin> = emptyList()) :
    AppEnvironment {
    constructor(vararg hubs: ScriptedHub) : this(hubs.toList())

    override fun knownHubs(): List<HubOrigin> = known

    private var records: List<SavedHub> = hubs.map { it.saved }

    override fun savedHubs(): List<SavedHub> = records

    override val network: NetworkMonitor = NetworkMonitor()

    override val connector: HubConnector = object : HubConnector {
        override suspend fun connect(hub: SavedHub): Connection {
            val fake = hubs.firstOrNull { it.saved.origin == hub.origin }
                ?: return Connection.Failed(HubProblem.Unreachable)
            fake.problem?.let { return Connection.Failed(it) }
            return if (fake.signedIn) Connection.SignedIn(fake.session) else Connection.SignedOut
        }
    }

    override val access: HubAccess = object : HubAccess {
        override suspend fun check(origin: HubOrigin): DiscoveryVerdict = throw HubError.unreachable()

        override suspend fun client(document: DiscoveryDocument, personId: String?): HubApi? = null
    }

    override fun authenticator(relyingParty: RelyingParty): AppAuthenticator =
        AppAuthenticator(relyingParty, InMemoryAppKeyStore(), verifier = FakeUserVerifier())

    override suspend fun saveHub(origin: HubOrigin, signedIn: SignedIn) = Unit

    override suspend fun touchHub(hub: SavedHub) {
        records = records.sortedByDescending { it.origin == hub.origin }
    }

    override suspend fun removeHub(hub: SavedHub) {
        records = records.filter { it.origin != hub.origin }
    }

    override suspend fun hasSession(hub: SavedHub): Boolean =
        hubs.firstOrNull { it.saved.origin == hub.origin }?.signedIn == true

    override suspend fun forgetSession(hub: SavedHub) {
        hubs.firstOrNull { it.saved.origin == hub.origin }?.signedIn = false
    }

    override fun text(id: Int, vararg args: Any): String = "#$id${args.toList()}"
}

/**
 * One scripted hub and its signed-in person. Tests change the fields and read again ([ActiveHub.refresh]); the next
 * answer follows them.
 */
class ScriptedHub(
    origin: String = "https://hub.example.org",
    name: String = "Smiths",
    var person: Person = Person(name = "Alice", superadmin = false),
    var moduleTabs: List<ModuleTab> = emptyList(),
    var badges: Badges = Badges(),
    /** This device has a session on the hub. */
    var signedIn: Boolean = true,
    /** Set: the hub cannot be reached or used, and says so on every call. */
    var problem: HubProblem? = null,
    /** The client the screens' calls go through ([ActiveHub.call]); none: such a call is dropped. */
    val api: HubApi? = null,
    /** The hub's discovery document, which says what it can do (`confirm`); none: nothing it adds is on. */
    val document: DiscoveryDocument? = null,
) {
    val saved = SavedHub(origin = origin, name = name)

    internal val session = object : HubSession {
        override val api: HubApi? get() = this@ScriptedHub.api

        override val document: DiscoveryDocument? get() = this@ScriptedHub.document

        override suspend fun shell(me: Me?): ShellInfo {
            problem?.let { throw HubCallException(it) }
            return ShellInfo(person, moduleTabs, badges)
        }
    }
}
