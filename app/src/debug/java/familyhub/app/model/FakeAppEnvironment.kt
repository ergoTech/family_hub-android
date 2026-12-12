package familyhub.app.model

/**
 * Hubs in memory, for tests and previews (`fh:ios/FamilyHub/Model/FakeEnvironment.swift`). A hub it does not hold
 * does not answer. Debug builds only. FakeHub (`:fakehub`) takes over the hubs' side when it has a client API.
 */
class FakeAppEnvironment(val hubs: List<FakeHubData>) : AppEnvironment {
    constructor(vararg hubs: FakeHubData) : this(hubs.toList())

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
 * One fake hub and its signed-in person. Tests change the fields and read again ([ActiveHub.refresh]); the next
 * answer follows them.
 */
class FakeHubData(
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
