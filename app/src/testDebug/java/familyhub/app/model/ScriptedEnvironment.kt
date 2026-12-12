package familyhub.app.model

import familyhub.hubkit.client.HubOrigin

/**
 * Hubs that answer what a test scripts, for the tests of the app's own state (the active hub's states, the tab bar)
 * that need answers no hub scenario gives: any badge, a hub that refuses, a person that changes. A hub it does not
 * hold does not answer. The scenarios of `FakeHub` (`:fakehub`) are what `FakeAppEnvironment` runs on.
 */
class ScriptedEnvironment(val hubs: List<ScriptedHub>, private val known: List<HubOrigin> = emptyList()) :
    AppEnvironment {
    constructor(vararg hubs: ScriptedHub) : this(hubs.toList())

    override fun knownHubs(): List<HubOrigin> = known

    override fun savedHubs(): List<SavedHub> = hubs.map { it.saved }

    override val connector: HubConnector = object : HubConnector {
        override suspend fun connect(hub: SavedHub): Connection {
            val fake = hubs.firstOrNull { it.saved.origin == hub.origin }
                ?: return Connection.Failed(HubProblem.Unreachable)
            fake.problem?.let { return Connection.Failed(it) }
            return if (fake.signedIn) Connection.SignedIn(fake.session) else Connection.SignedOut
        }
    }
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
) {
    val saved = SavedHub(origin = origin, name = name)

    internal val session = object : HubSession {
        override suspend fun shell(): ShellInfo {
            problem?.let { throw HubCallException(it) }
            return ShellInfo(person, moduleTabs, badges)
        }
    }
}
