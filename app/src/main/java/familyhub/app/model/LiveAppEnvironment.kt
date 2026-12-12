package familyhub.app.model

import android.content.Context
import familyhub.app.BuildConfig
import familyhub.hubkit.android.AndroidClient
import familyhub.hubkit.android.DataStoreSavedHubs
import familyhub.hubkit.android.KeystoreSessionStore
import familyhub.hubkit.client.SavedHubs
import familyhub.hubkit.client.SessionStore
import kotlinx.coroutines.runBlocking
import java.util.Locale
import familyhub.hubkit.client.SavedHub as StoredHub

/**
 * The real environment (`AppEnvironment.live()` on iOS): the saved hubs in DataStore, the sessions in files sealed by a
 * Keystore key, and the hubs over HTTPS ([LiveHubAccess]: discovery, then a client for the document with the saved
 * person's session).
 *
 * Nothing saves a hub yet (the sign-in screens will), so the app shows its no-hub screen.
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
