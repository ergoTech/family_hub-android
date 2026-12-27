package familyhub.app.model

import android.content.Context
import androidx.fragment.app.FragmentActivity
import familyhub.app.BuildConfig
import familyhub.app.ui.services.CustomTabBrowser
import familyhub.hubkit.android.AndroidClient
import familyhub.hubkit.android.AndroidIcons
import familyhub.hubkit.android.BiometricUserVerifier
import familyhub.hubkit.android.DataStoreSavedHubs
import familyhub.hubkit.android.DeviceKeySupport
import familyhub.hubkit.android.KeystoreAppAttester
import familyhub.hubkit.android.KeystoreAppKeyStore
import familyhub.hubkit.android.KeystorePushEntryStore
import familyhub.hubkit.android.KeystoreSessionStore
import familyhub.hubkit.android.KeystoreSnapshotStore
import familyhub.hubkit.android.OwnerPrompt
import familyhub.hubkit.auth.AppAttester
import familyhub.hubkit.auth.AppAuthenticator
import familyhub.hubkit.auth.AppKeyStore
import familyhub.hubkit.auth.PasskeyException
import familyhub.hubkit.auth.RelyingParty
import familyhub.hubkit.client.HubOrigin
import familyhub.hubkit.client.SavedHubs
import familyhub.hubkit.client.SessionStore
import familyhub.hubkit.models.SignedIn
import familyhub.hubkit.icons.IconCache
import familyhub.hubkit.push.PublicNotifyClient
import familyhub.hubkit.snapshot.SnapshotStore
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withContext
import java.lang.ref.WeakReference
import java.time.Instant
import java.util.Locale
import kotlin.coroutines.CoroutineContext
import familyhub.hubkit.client.SavedHub as StoredHub

/**
 * The real environment (`AppEnvironment.live()` on iOS): the saved hubs in DataStore, the sessions in files sealed by a
 * Keystore key, the sign-in keys in the Keystore, and the hubs over HTTPS ([LiveHubAccess]: discovery, then a client
 * for the document with the saved person's session).
 *
 * A hub is saved once a link's redemption or a sign-in succeeded ([saveHub]); until then the app starts on the
 * onboarding (O1).
 */
class LiveAppEnvironment(context: Context) : AppEnvironment {
    private val context = context.applicationContext

    /** The sessions, one per hub and person (`KeychainSessionStore` on iOS). The Keystore is first used on a read. */
    val sessions: SessionStore = KeystoreSessionStore.of(this.context)

    /** The saved hubs (`SavedHubs` on iOS). */
    val hubs: SavedHubs = DataStoreSavedHubs(this.context)

    /**
     * The snapshots, one per hub and person, in `noBackupFilesDir`, sealed by a Keystore key (`SnapshotStore` on iOS).
     * The Keystore is first used on a read.
     */
    override val snapshots: SnapshotStore = KeystoreSnapshotStore.of(this.context)

    /** The module icons, on disk in the app's cache directory. */
    override val icons: IconCache = AndroidIcons.cache(this.context)

    /**
     * Read when the app model starts and after each change it makes: iOS reads `UserDefaults` there too. DataStore reads
     * on its own thread and keeps the value in memory after that; this one waits for the first small read.
     */
    override fun savedHubs(): List<SavedHub> = runBlocking { hubs.all() }.map { it.forShell() }

    /** The app authenticator's keys (`KeychainAppKeyStore` on iOS): P-256 in the Keystore, records in files. */
    val appKeys: AppKeyStore = KeystoreAppKeyStore(this.context)

    /**
     * The hubs this device holds a sign-in key for, newest key first (no prompt: the store is only read). A store that
     * cannot be read lists none, as on iOS.
     */
    override fun knownHubs(): List<HubOrigin> = try {
        AppAuthenticator.allKeys(appKeys).map { it.origin }.distinct()
    } catch (_: PasskeyException) {
        emptyList()
    }

    /** The known hubs none of whose keys can still sign. */
    override fun lostKeyHubs(): Set<HubOrigin> = try {
        appKeys.allKeys().groupBy { it.origin }
            .filterValues { keys -> keys.all(appKeys::isLost) }
            .keys
    } catch (_: PasskeyException) {
        emptySet()
    }

    /** The system's network, followed for as long as the app's state lives ([AppViewModel][familyhub.app.AppViewModel] stops it). */
    override val network: NetworkMonitor = liveNetworkMonitor(this.context)

    override val access: HubAccess = LiveHubAccess(
        identity = AndroidClient.identity(BuildConfig.VERSION_NAME),
        sessions = sessions,
        isOnline = AndroidClient.isOnline(this.context),
    )

    override val connector: HubConnector = ApiHubConnector(
        access = access,
        language = { Locale.getDefault().toLanguageTag() },
    )

    /**
     * The activity the owner's prompt shows over: the one in front ([MainActivity][familyhub.app.MainActivity] sets
     * it). Held weakly: a closed activity is never kept alive by the environment.
     */
    var promptHost: FragmentActivity?
        get() = host.get()
        set(value) {
            host = WeakReference(value)
        }

    @Volatile
    private var host = WeakReference<FragmentActivity>(null)

    private val prompt = OwnerPrompt { promptHost }

    private val verifier = BiometricUserVerifier(prompt)

    /**
     * This phone's keys for confirmations (`fh:docs/PUSH.md`, "Android"). Debug builds only until T8.4: a phone with keys
     * gets the confirmations only a device may approve, and the sheet that answers them with the keys comes there. T8.4
     * drops the condition.
     */
    override val phone: PhoneDevice? = if (BuildConfig.DEBUG) livePhone() else null

    private fun livePhone() = PhoneDevice(
        entries = KeystorePushEntryStore.of(context),
        keyring = DeviceKeySupport.keyring(context, prompt, softwareKeys = BuildConfig.DEBUG),
        publicApi = PublicNotifyClient(
            AndroidClient.identity(BuildConfig.VERSION_NAME),
            isOnline = AndroidClient.isOnline(context),
        ),
        bundle = context.packageName,
        language = ::language,
        availability = { DeviceKeySupport.availability(context) },
    )

    override fun authenticator(relyingParty: RelyingParty): AppAuthenticator =
        AppAuthenticator(relyingParty, appKeys, verifier)

    /** The prompt moves itself to the UI thread ([OwnerPrompt]); the Keystore calls stay off it. */
    override val keyContext: CoroutineContext = Dispatchers.IO

    /**
     * The Custom Tab over the activity in front, the one the prompt shows over too. Only app connect opens it, on the
     * hub's own `/connect-app` or `/join`, so it names the app to the page.
     */
    override val webSheet: WebSheet = CustomTabSheet { promptHost?.let { CustomTabBrowser(it, namesApp = true) } }

    /**
     * Debug builds try without secure hardware too: on an emulator the hub's page opens, and the hub then refuses the
     * software key's proof.
     */
    override val attester: AppAttester = KeystoreAppAttester(softwareKeys = BuildConfig.DEBUG)

    override suspend fun saveHub(origin: HubOrigin, signedIn: SignedIn) = hubs.save(
        StoredHub(
            origin = origin,
            name = signedIn.account.name,
            personId = signedIn.person.id,
            personName = signedIn.person.name,
            lastUsedAt = Instant.now(),
        ),
    )

    override suspend fun touchHub(hub: SavedHub) {
        HubOrigin.parse(hub.origin)?.let { hubs.touch(it) }
    }

    override suspend fun removeHub(hub: SavedHub) {
        HubOrigin.parse(hub.origin)?.let { hubs.remove(it) }
    }

    /** A session the store cannot read now is no session, as on iOS (`try?`). */
    override suspend fun hasSession(hub: SavedHub): Boolean {
        val origin = HubOrigin.parse(hub.origin) ?: return false
        val person = hub.personId ?: return false
        return withContext(Dispatchers.IO) {
            try {
                sessions.session(origin, person) != null
            } catch (_: Exception) {
                false
            }
        }
    }

    /** One read of the store: whether there is a session, and when it ends. */
    override suspend fun localSession(hub: SavedHub): LocalSession? {
        val origin = HubOrigin.parse(hub.origin) ?: return null
        val person = hub.personId ?: return null
        return withContext(Dispatchers.IO) {
            try {
                sessions.session(origin, person)?.let { LocalSession(expiresAt = it.expiresAt) }
            } catch (_: Exception) {
                null
            }
        }
    }

    override suspend fun forgetSession(hub: SavedHub) {
        val origin = HubOrigin.parse(hub.origin) ?: return
        val person = hub.personId ?: return
        withContext(Dispatchers.IO) {
            // As Swift's `try?`: a session that cannot be deleted does not stop what comes next.
            try {
                sessions.delete(origin, person)
            } catch (_: Exception) {
            }
        }
    }

    override fun text(id: Int, vararg args: Any): String = context.getString(id, *args)
}

/** The shell's part of a saved hub's record. */
internal fun StoredHub.forShell(): SavedHub =
    SavedHub(origin = origin.string, name = name, personId = personId, personName = personName)
