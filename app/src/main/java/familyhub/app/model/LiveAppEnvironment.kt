package familyhub.app.model

import android.content.Context
import familyhub.app.BuildConfig
import familyhub.hubkit.android.AndroidClient
import familyhub.hubkit.android.DataStoreSavedHubs
import familyhub.hubkit.android.KeystoreAppKeyStore
import familyhub.hubkit.android.KeystoreSessionStore
import familyhub.hubkit.auth.AppAuthenticator
import familyhub.hubkit.auth.AppKeyStore
import familyhub.hubkit.auth.PasskeyException
import familyhub.hubkit.client.HubOrigin
import familyhub.hubkit.client.SavedHubs
import familyhub.hubkit.client.SessionStore
import kotlinx.coroutines.runBlocking
import java.util.Locale
import familyhub.hubkit.client.SavedHub as StoredHub

/**
 * The real environment (`AppEnvironment.live()` on iOS): the saved hubs in DataStore, the sessions in files sealed by a
 * Keystore key, the sign-in keys in the Keystore, and the hubs over HTTPS ([LiveHubAccess]: discovery, then a client
 * for the document with the saved person's session).
 *
 * Nothing saves a hub yet (the sign-in screens will), so the app starts on the onboarding (O1).
 */
class LiveAppEnvironment(context: Context) : AppEnvironment {
    private val context = context.applicationContext

    /** The sessions, one per hub and person (`KeychainSessionStore` on iOS). The Keystore is first used on a read. */
    val sessions: SessionStore = KeystoreSessionStore.of(this.context)

    /** The saved hubs (`SavedHubs` on iOS). */
    val hubs: SavedHubs = DataStoreSavedHubs(this.context)

    /**
     * Read once, when the app model starts: iOS reads `UserDefaults` there too. DataStore reads on its own thread; this
     * one waits for that first small read.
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

    override val connector: HubConnector = ApiHubConnector(
        access = LiveHubAccess(
            identity = AndroidClient.identity(BuildConfig.VERSION_NAME),
            sessions = sessions,
            isOnline = AndroidClient.isOnline(this.context),
        ),
        language = { Locale.getDefault().toLanguageTag() },
    )
}

/** The shell's part of a saved hub's record. */
internal fun StoredHub.forShell(): SavedHub = SavedHub(origin = origin.string, name = name, personId = personId)
