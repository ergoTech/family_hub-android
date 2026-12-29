package familyhub.app.model

import familyhub.fakehub.FakeAppAttester
import familyhub.fakehub.FakeHub
import familyhub.hubkit.auth.AppAttester
import familyhub.hubkit.auth.AppAuthenticator
import familyhub.hubkit.auth.AppKeyStore
import familyhub.hubkit.auth.InMemoryAppKeyStore
import familyhub.hubkit.auth.PasskeyError
import familyhub.hubkit.auth.PasskeyException
import familyhub.hubkit.auth.RelyingParty
import familyhub.hubkit.auth.UserVerifier
import familyhub.hubkit.client.HubApi
import familyhub.hubkit.client.HubOrigin
import familyhub.hubkit.models.SignedIn
import familyhub.hubkit.snapshot.SnapshotStore
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.Dispatchers
import java.security.Signature
import java.util.Locale
import kotlin.coroutines.CoroutineContext

/**
 * Fake hubs in memory, for the demo ([demoEnvironment]), the debug launch, previews and tests (`fh:ios/FamilyHub/Model/FakeEnvironment.swift`). A
 * hub it does not hold does not answer: nothing here reaches the network or the Keystore.
 *
 * Only a hub with somebody signed in when the environment is made is a saved hub, as on iOS (`seedFake`): a
 * `signed-out` hub leaves the app with no hub, on the onboarding. A redemption or a sign-in saves its hub ([saveHub]),
 * and only [removeHub] takes a record away: a saved hub whose session ended stays in the list.
 *
 * The sign-in keys are the app authenticator's own, in memory ([keys]): a registration makes a real P-256 key and a
 * real credential, which `FakeHub` takes without checking its signature. The owner's prompt is [verifier], which
 * answers at once unless told to fail.
 */
class FakeAppEnvironment(
    val hubs: List<FakeHub>,
    /** The hubs this fake device holds a key for (`knownHubs`), besides those of [keys]. */
    private val known: List<HubOrigin> = emptyList(),
    /** Those of the known hubs whose key is lost (`lostKeyHubs`). */
    private val lost: Set<HubOrigin> = emptySet(),
    language: () -> String = { Locale.getDefault().toLanguageTag() },
    /** This fake device's sign-in keys. */
    val keys: AppKeyStore = InMemoryAppKeyStore(),
    /** The owner's prompt. */
    val verifier: FakeUserVerifier = FakeUserVerifier(),
    /**
     * The app's words ([AppEnvironment.text]); tests on Robolectric pass the app's resources. The default names the
     * resource and its arguments: the fake prompt shows no title.
     */
    private val words: (Int, List<Any>) -> String = { id, args -> "#$id$args" },
    /** The snapshots of the fake device; none by default, so a launch connects first. */
    override val snapshots: SnapshotStore? = null,
    /** Where their work runs; tests run it where it is called. */
    override val snapshotContext: CoroutineContext = Dispatchers.IO,
    /** The browser of the fake device: none, unless a test plays the hub's page. */
    override val webSheet: WebSheet = WebSheet.None,
    /** The system's key attestation of the fake device, which `FakeHub` accepts. */
    override val attester: AppAttester = FakeAppAttester(),
    /** This phone as a device of the hubs; none by default, and never in the demo. */
    override val phone: PhoneDevice? = null,
    /** What a tapped notification is checked with; none by default. */
    override val taps: PushTaps? = null,
    /** The permission to show notifications; never asked for by default, nor in the demo. */
    override val notifications: NotificationPermission? = null,
    /** The hubs' clients: the fake hub itself, unless the debug launch wraps it. */
    private val client: (FakeHub) -> HubApi = { it },
) : AppEnvironment {
    constructor(vararg hubs: FakeHub) : this(hubs.toList())

    private val languageTag = language

    override fun knownHubs(): List<HubOrigin> =
        (known + AppAuthenticator.allKeys(keys).map { it.origin }).distinct()

    override fun lostKeyHubs(): Set<HubOrigin> = lost

    /** The records of the saved hubs, the most recently used first. */
    private var saved: List<SavedHub> = hubs.mapNotNull { hub ->
        val family = hub.viewerFamilyName() ?: return@mapNotNull null
        SavedHub(origin = hub.origin, name = family, personId = hub.viewerId(), personName = hub.viewerName().orEmpty())
    }

    override fun savedHubs(): List<SavedHub> = saved

    /** The fake device's network: online until a test or `fakeBreak offline` says otherwise. */
    override val network: NetworkMonitor = NetworkMonitor()

    override val access: HubAccess = DirectHubAccess { origin -> hub(origin)?.let(client) }

    override val connector: HubConnector = ApiHubConnector(access = access, language = languageTag)

    override fun authenticator(relyingParty: RelyingParty): AppAuthenticator =
        AppAuthenticator(relyingParty, keys, verifier)

    override suspend fun saveHub(origin: HubOrigin, signedIn: SignedIn) {
        val hub = SavedHub(origin.string, signedIn.account.name, signedIn.person.id, signedIn.person.name)
        saved = listOf(hub) + saved.filter { it.origin != hub.origin }
    }

    override suspend fun touchHub(hub: SavedHub) {
        saved = saved.sortedByDescending { it.origin == hub.origin }
    }

    override suspend fun removeHub(hub: SavedHub) {
        saved = saved.filter { it.origin != hub.origin }
    }

    override suspend fun hasSession(hub: SavedHub): Boolean =
        hub.personId != null && hub(hub.origin)?.viewerId() == hub.personId

    override suspend fun forgetSession(hub: SavedHub) {
        val fake = hub(hub.origin) ?: return
        // Only that person's: another one may have signed in on the hub meanwhile.
        if (hub.personId != null && fake.viewerId() == hub.personId) fake.forgetSession()
    }

    override fun text(id: Int, vararg args: Any): String = words(id, args.toList())

    override fun language(): String = languageTag()

    private fun hub(origin: HubOrigin): FakeHub? = hub(origin.string)

    private fun hub(origin: String): FakeHub? = hubs.firstOrNull { it.origin == origin }
}

/**
 * The owner's prompt of the fake device: it answers at once, as if the person had confirmed, or fails with [failure].
 * Counts the prompts and keeps their titles.
 */
class FakeUserVerifier(
    /** The error the next prompts end in, if any. */
    @Volatile var failure: PasskeyError? = null,
) : UserVerifier {
    /** The titles of the prompts shown, in order. */
    val reasons: MutableList<String> = mutableListOf()

    /** Set: every prompt waits until it is completed, as a person who has not answered yet. */
    @Volatile var hold: CompletableDeferred<Unit>? = null

    override suspend fun verifyUser(reason: String) {
        answer(reason)
    }

    override suspend fun verifyUser(reason: String, signature: Signature): Signature {
        answer(reason)
        return signature
    }

    private suspend fun answer(reason: String) {
        synchronized(reasons) { reasons += reason }
        hold?.await()
        failure?.let { throw PasskeyException(it) }
    }
}
