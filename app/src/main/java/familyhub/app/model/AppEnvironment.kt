package familyhub.app.model

import androidx.annotation.StringRes
import familyhub.hubkit.auth.AppAttester
import familyhub.hubkit.auth.AppAuthenticator
import familyhub.hubkit.auth.RelyingParty
import familyhub.hubkit.client.HubApi
import familyhub.hubkit.client.HubError
import familyhub.hubkit.client.HubOrigin
import familyhub.hubkit.discovery.DiscoveryDocument
import familyhub.hubkit.icons.IconCache
import familyhub.hubkit.models.Account
import familyhub.hubkit.models.AdminModule
import familyhub.hubkit.models.Me
import familyhub.hubkit.models.ModuleAlert
import familyhub.hubkit.models.ModuleState
import familyhub.hubkit.models.SignedIn
import familyhub.hubkit.push.PushOpener
import familyhub.hubkit.push.PushSeenStore
import familyhub.hubkit.snapshot.SnapshotStore
import kotlinx.coroutines.Dispatchers
import java.time.Instant
import java.util.Locale
import kotlin.coroutines.CoroutineContext
import kotlin.coroutines.EmptyCoroutineContext

/**
 * Everything the app takes from the outside world, so tests, previews and the fake launch swap it
 * (`fh:ios/FamilyHub/Model/AppEnvironment.swift`). [LiveAppEnvironment] is the real one; the debug build also has
 * `FakeAppEnvironment`, on `FakeHub`s.
 *
 * Only the part the shell and the onboarding need exists yet: the saved hubs, the hubs this device holds a sign-in key
 * for, a way to reach a hub ([ApiHubConnector], over a [HubAccess]), the sign-in keys, and this phone as a device of the
 * hubs.
 */
interface AppEnvironment {
    /** The hubs saved on this device, the most recently used first (`SavedHubs`). */
    fun savedHubs(): List<SavedHub>

    /**
     * Hubs this device holds a sign-in key for, saved or not, newest key first: O1's «Your hubs» lists those that are
     * not saved (`knownHubs`). On iOS they come from the iCloud Keychain; here from the Keystore's keys
     * (`KeystoreAppKeyStore`), lost ones included ([lostKeyHubs]).
     */
    fun knownHubs(): List<HubOrigin>

    /**
     * The [knownHubs] whose every key is lost: the Keystore invalidated or deleted them when the screen lock was
     * removed. O1 says so on their row instead of offering a sign-in that cannot work. Android only (iOS's keys are
     * not tied to the screen lock). Asks nobody; reads the Keystore.
     */
    fun lostKeyHubs(): Set<HubOrigin> = emptySet()

    /** Whether the device has a network (`AppEnvironment.network`): the connection banner's G2. */
    val network: NetworkMonitor

    /** Where hubs are reached (`HubConnector`). */
    val connector: HubConnector

    /** Discovery and clients of any hub, saved or not: a link's flow and the sign-in reach hubs through it. */
    val access: HubAccess

    /**
     * The app authenticator for a hub (`AppEnvironment.ceremony` on iOS): this device's sign-in keys, and the owner's
     * prompt (strong biometrics or the screen lock) before every ceremony.
     */
    fun authenticator(relyingParty: RelyingParty): AppAuthenticator

    /**
     * Where the [authenticator]'s key work runs: making, signing with, keeping and dropping a key. The Keystore blocks
     * its caller, so the live app runs it off the main thread; the default runs it where it is called.
     */
    val keyContext: CoroutineContext get() = EmptyCoroutineContext

    /** The browser over the app, where app connect opens a hub's page (`AppEnvironment.webSheet` on iOS). */
    val webSheet: WebSheet get() = WebSheet.None

    /**
     * The system's key attestation, which proves to a hub with `android_key_attestation` that this is a genuine copy of
     * the app (`AppEnvironment.attester` on iOS). It blocks as the keys do: the calls run on [keyContext].
     */
    val attester: AppAttester get() = AppAttester.None

    /** Saves the hub at [origin] for the person who signed in there, replacing its record (`SavedHubs.save`). */
    suspend fun saveHub(origin: HubOrigin, signedIn: SignedIn)

    /** Marks a saved hub as used now: the first of [savedHubs] from then on (`SavedHubs.touch`). */
    suspend fun touchHub(hub: SavedHub)

    /** Forgets a saved hub's record (`SavedHubs.remove`); its session is [forgetSession]'s. */
    suspend fun removeHub(hub: SavedHub)

    /** Whether this device holds a session for the saved hub's person. Asks nobody. */
    suspend fun hasSession(hub: SavedHub): Boolean

    /** Forgets the saved hub's session on this device, without asking the hub. */
    suspend fun forgetSession(hub: SavedHub)

    /**
     * This device's session for the saved hub's person, as far as a launch from the snapshot needs it; null when there
     * is none (or it cannot be read now). Asks nobody.
     */
    suspend fun localSession(hub: SavedHub): LocalSession? = if (hasSession(hub)) LocalSession(expiresAt = null) else null

    /**
     * The snapshots of the hubs' last answers (`AppEnvironment.snapshots` on iOS); null keeps none, and every launch
     * connects first.
     */
    val snapshots: SnapshotStore? get() = null

    /** Where the [snapshots]' work runs: the store blocks on the disk and the Keystore. */
    val snapshotContext: CoroutineContext get() = Dispatchers.IO

    /** Where module icons are kept (`IconCache.defaultDirectory` on iOS); null keeps them in memory only. */
    val icons: IconCache? get() = null

    /** This phone as a device of the hubs, for their pushes and confirmations; null: it is on none (the demo). */
    val phone: PhoneDevice? get() = null

    /** What a tapped notification is checked with; null where no tap is taken (the demo, most tests). */
    val taps: PushTaps? get() = null

    /** The system's permission to show notifications; null where the app never asks for it (the demo, most tests). */
    val notifications: NotificationPermission? get() = null

    /** Now, by the device's clock: a snapshot past its person's access term or the session's end is not shown. */
    fun now(): Instant = Instant.now()

    /** The app's language, a BCP 47 tag: the module tabs' labels. */
    fun language(): String = Locale.getDefault().toLanguageTag()

    /**
     * The app's words [id] with [args], in the app's language (`Context.getString`): the prompts' titles the model makes
     * itself (the step-up's, the sign-in again's), which no screen is there to resolve.
     */
    fun text(@StringRes id: Int, vararg args: Any): String
}

/** A tapped notification's push is opened again with [opener]; [seen] keeps the taps acted on. */
class PushTaps(val opener: PushOpener, val seen: PushSeenStore)

/** The system's permission to show notifications (`POST_NOTIFICATIONS`, Android 13 and newer), asked for once. */
interface NotificationPermission {
    /** The app never asked, and the system has not allowed it already. */
    val canAsk: Boolean

    /** The person answered the question: it is not asked again. */
    fun asked()

    /** The system shows the app's notifications now. */
    val allowed: Boolean get() = true

    /** A call may light a dark screen with its own (`USE_FULL_SCREEN_INTENT`, which Android 14 and newer may withhold). */
    val fullScreenCalls: Boolean get() = true
}

/** Reaches a hub: discovery, then this device's session for the saved person. */
interface HubConnector {
    suspend fun connect(hub: SavedHub): Connection
}

/** What reaching a hub ended in. */
sealed interface Connection {
    /**
     * The hub answered and this device has a session there. [me] is the `GET /api/me` that said so, if there was one:
     * the first [HubSession.shell] takes it instead of asking again.
     */
    data class SignedIn(val session: HubSession, val me: Me? = null) : Connection

    /** The hub answered, and nobody is signed in on this device. */
    data object SignedOut : Connection

    /** The hub could not be used; [error] is the hub's own error when there is one. */
    data class Failed(val problem: HubProblem, val error: HubError? = null) : Connection
}

/** This device's session on a hub, without its token: when it ends, if the store says. */
data class LocalSession(val expiresAt: Instant?)

/** A signed-in person's session on a hub: the reads the shell makes, and the client the screens call through. */
interface HubSession {
    /** The hub's client, with this person's session: [ActiveHub.call] runs the screens' calls on it. Null: none. */
    val api: HubApi? get() = null

    /** The hub's verified discovery document, whose relying party the step-up and the sign-in again use. */
    val document: DiscoveryDocument? get() = null

    /**
     * The same session with a fresh [document] and the [api] made for it ([ActiveHub.sceneBecameActive] read discovery
     * again). A session that has no client of its own stays as it is.
     */
    fun with(api: HubApi, document: DiscoveryDocument): HubSession = this

    /**
     * The person, the module tabs and the badges (`GET /api/me`, `GET /api/account`, and for the superadmin
     * `GET /api/admin/modules` and `GET /api/admin/alerts`; a failed read of those two leaves the Admin badge as it was).
     *
     * @param me the person when they have just been read ([Connection.SignedIn.me]): not asked for again.
     * @throws HubCallException when the hub did not answer or refused.
     */
    suspend fun shell(me: Me? = null): ShellInfo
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

/**
 * A hub call that failed, and how. [error] is the hub's own error when there is one: the connection banner tells
 * "no network" from "the hub does not answer" by its code.
 */
class HubCallException(val problem: HubProblem, val error: HubError? = null) : Exception(problem.name, error)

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
    /** That person's name, as the hub said at the sign-in. */
    val personName: String = "",
)

/** The signed-in person, as far as the shell needs it. */
data class Person(val name: String, val superadmin: Boolean)

/**
 * A module's tab in the tab bar (`ModuleTabItem`). [icon] is the name the manifest gives ([familyhub.hubkit.tabs.TabIcons]);
 * "" for one that did not say.
 */
data class ModuleTab(val id: String, val label: String, val icon: String = "")

/**
 * A module that has a tab, whether the person pinned it or not (`ModuleTabItem` with its `pinned` flag): the bar holds
 * the pinned ones, and a service's page opens the others («Open»).
 */
data class ModuleScreen(val id: String, val label: String, val pinned: Boolean = true, val icon: String = "")

/**
 * The tab badges (IA §1.2): counts. The hub's session computes them for now; the rules of `ActiveHub.Badges` move
 * here with the account and admin models.
 */
data class Badges(
    /** Enabled services that need attention. */
    val services: Int = 0,
    /** Failed modules plus active alerts (the superadmin only). */
    val admin: Int = 0,
) {
    companion object {
        /** The Admin badge (`ActiveHub.Badges.admin`): the failed modules and the active alerts. */
        fun admin(modules: List<AdminModule>, alerts: List<ModuleAlert>): Int =
            modules.count { it.state == ModuleState.Failed } + alerts.size
    }
}

/** The superadmin's modules and alerts, as the Admin badge and the Admin tab's snapshot take them. */
data class AdminLists(val modules: List<AdminModule>, val alerts: List<ModuleAlert>)

/** What the shell reads from a hub once signed in. */
data class ShellInfo(
    val person: Person,
    /** The pinned module tabs, in the account's module order. */
    val moduleTabs: List<ModuleTab>,
    val badges: Badges,
    /** The answers they come from, which the snapshot keeps; null for a session that has none (scripted tests). */
    val me: Me? = null,
    val account: Account? = null,
    /**
     * The superadmin's modules and alerts, when they were read (or the snapshot has them): the Admin badge counts them.
     * Null: not read, and the badge stays as it was.
     */
    val admin: AdminLists? = null,
    /** The superadmin's lists were not read (a read failed): the Admin badge stays as it was, [Badges.admin] is not it. */
    val keepsAdminBadge: Boolean = false,
)
