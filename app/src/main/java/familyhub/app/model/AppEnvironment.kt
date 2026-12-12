package familyhub.app.model

import familyhub.hubkit.client.HubOrigin

/**
 * Everything the app takes from the outside world, so tests, previews and the fake launch swap it
 * (`fh:ios/FamilyHub/Model/AppEnvironment.swift`). [LiveAppEnvironment] is the real one; the debug build also has
 * `FakeAppEnvironment`, on `FakeHub`s.
 *
 * Only the part the shell needs exists yet: the saved hubs and a way to reach a hub ([ApiHubConnector], over a
 * [HubAccess]). Keys and pushes join it with the tasks that build them.
 */
interface AppEnvironment {
    /** The hubs saved on this device, the most recently used first (`SavedHubs`). */
    fun savedHubs(): List<SavedHub>

    /**
     * Hubs this device holds a sign-in key for, saved or not: O1's «Your hubs» lists those that are not saved
     * (`knownHubs`). On iOS they come from the iCloud Keychain; here they will come from the Keystore's keys. Until
     * then the live environment answers its saved hubs: see [LiveAppEnvironment.knownHubs] before reading it as "has a
     * key".
     */
    fun knownHubs(): List<HubOrigin>

    /** Where hubs are reached (`HubConnector`). */
    val connector: HubConnector
}

/** Reaches a hub: discovery, then this device's session for the saved person. */
interface HubConnector {
    suspend fun connect(hub: SavedHub): Connection
}

/** What reaching a hub ended in. */
sealed interface Connection {
    /** The hub answered and this device has a session there. */
    data class SignedIn(val session: HubSession) : Connection

    /** The hub answered, and nobody is signed in on this device. */
    data object SignedOut : Connection

    /** The hub could not be used. */
    data class Failed(val problem: HubProblem) : Connection
}

/** A signed-in person's session on a hub: the reads the shell makes. */
interface HubSession {
    /**
     * The person, the module tabs and the badges (`GET /api/me`, `GET /api/account`, and for the superadmin
     * `GET /api/admin/modules` and `GET /api/admin/alerts`).
     *
     * @throws HubCallException when the hub did not answer or refused.
     */
    suspend fun shell(): ShellInfo
}

/** Why a hub cannot be used (`ActiveHub.State` on iOS: `unreachable`, `blocked`, `failed`). */
enum class HubProblem {
    /** No network, or the hub does not answer (G2, G3). */
    Unreachable,

    /** Discovery refused the hub (G4, G4b, G4c, not a hub, another origin). */
    Blocked,

    /** Another error on the first read. */
    Failed,
}

/** A hub call that failed, and how. */
class HubCallException(val problem: HubProblem) : Exception(problem.name)

/**
 * A hub saved on this device: the switcher's record (`SavedHub`). The stored record is HubKit's
 * `familyhub.hubkit.client.SavedHub` ([LiveAppEnvironment] reads it from `SavedHubs`); this is the part the shell uses.
 */
data class SavedHub(
    /** The hub's origin, e.g. `https://hub.example.org`. */
    val origin: String,
    /** The family's name on that hub. */
    val name: String,
    /** The person signed in there, whose session the connector sends; null for a hub that keeps its own (fakes). */
    val personId: String? = null,
)

/** The signed-in person, as far as the shell needs it. */
data class Person(val name: String, val superadmin: Boolean)

/** A module's tab in the tab bar (`ModuleTabItem`). */
data class ModuleTab(val id: String, val label: String)

/**
 * The tab badges (IA §1.2): counts. The hub's session computes them for now; the rules of `ActiveHub.Badges` move
 * here with the account and admin models.
 */
data class Badges(
    /** Enabled services that need attention. */
    val services: Int = 0,
    /** Failed modules plus active alerts (the superadmin only). */
    val admin: Int = 0,
)

/** What the shell reads from a hub once signed in. */
data class ShellInfo(
    val person: Person,
    /** The pinned module tabs, in the account's module order. */
    val moduleTabs: List<ModuleTab>,
    val badges: Badges,
)
