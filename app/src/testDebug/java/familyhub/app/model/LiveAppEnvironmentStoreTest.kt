package familyhub.app.model

import android.content.Context
import androidx.test.core.app.ApplicationProvider
import familyhub.hubkit.android.KeystoreAppKeyStore
import familyhub.hubkit.auth.WebAuthnWire
import familyhub.hubkit.client.HubOrigin
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import java.io.File
import java.time.Instant
import familyhub.hubkit.client.SavedHub as StoredHub

/** The live environment reads the saved hubs from the real DataStore and the known hubs from the sign-in keys' records. */
@RunWith(RobolectricTestRunner::class)
class LiveAppEnvironmentStoreTest {
    private val context: Context = ApplicationProvider.getApplicationContext()
    private val env = LiveAppEnvironment(context)
    private val a = HubOrigin.parse("https://hub.example.org")!!
    private val b = HubOrigin.parse("https://demo.example.net")!!
    private val keys = File(context.noBackupFilesDir, KeystoreAppKeyStore.DIRECTORY)

    /** The app's DataStore outlives the test in this process: a later test must start with no saved hub. */
    @After
    fun forget() = runBlocking {
        env.hubs.remove(a)
        env.hubs.remove(b)
        keys.deleteRecursively()
        assertEquals(emptyList<SavedHub>(), env.savedHubs())
    }

    @Test
    fun theSavedHubsAreReadTheMostRecentFirstAndAreNotKnownHubs() {
        runBlocking {
            env.hubs.save(StoredHub(a, "Our family", "per_a", "Alice", Instant.ofEpochSecond(100)))
            env.hubs.save(StoredHub(b, "Demo", "per_d", "Dana", Instant.ofEpochSecond(200)))
        }

        assertEquals(
            listOf(
                SavedHub(b.string, "Demo", personId = "per_d", personName = "Dana"),
                SavedHub(a.string, "Our family", personId = "per_a", personName = "Alice"),
            ),
            env.savedHubs(),
        )
        // A saved hub had a session here, not necessarily a key: only a key makes a hub known.
        assertEquals(emptyList<HubOrigin>(), env.knownHubs())
        assertEquals(emptySet<HubOrigin>(), env.lostKeyHubs())
    }

    @Test
    fun aHubUsedNowComesFirstAndARemovedOneIsGone() = runBlocking {
        env.hubs.save(StoredHub(a, "Our family", "per_a", "Alice", Instant.ofEpochSecond(100)))
        env.hubs.save(StoredHub(b, "Demo", "per_d", "Dana", Instant.ofEpochSecond(200)))

        env.touchHub(env.savedHubs().last())
        assertEquals(listOf(a.string, b.string), env.savedHubs().map { it.origin })

        env.removeHub(env.savedHubs().first())
        assertEquals(listOf(b.string), env.savedHubs().map { it.origin })
    }

    @Test
    fun theKnownHubsAreTheHubsOfTheKeysNewestFirst() {
        record(a, id = 1, createdAt = 100)
        record(b, id = 2, createdAt = 300)
        record(a, id = 3, createdAt = 200)
        keys.resolve("damaged.json").writeText("{")

        assertEquals(listOf(b, a), env.knownHubs())
        // Robolectric has no Keystore: a key that cannot be read is not called lost.
        assertEquals(emptySet<HubOrigin>(), env.lostKeyHubs())
    }

    /** A key's record as `KeystoreAppKeyStore` writes it; its Keystore entry does not exist here. */
    private fun record(origin: HubOrigin, id: Int, createdAt: Long) {
        val credentialId = WebAuthnWire.base64Url(ByteArray(32) { id.toByte() })
        keys.mkdirs()
        keys.resolve("$credentialId.json").writeText(
            """{"created_at":$createdAt,"credential_id":"$credentialId","keystore_alias":"fh.appkey.v1.$id",""" +
                """"origin":"${origin.string}","pending":false,"rp_id":"${origin.host}","user_display_name":"Alice",""" +
                """"user_handle":"cGVyX2E","user_name":"Alice","v":1}""",
        )
    }
}
