package familyhub.app.model

import androidx.test.core.app.ApplicationProvider
import familyhub.hubkit.client.HubOrigin
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import java.time.Instant
import familyhub.hubkit.client.SavedHub as StoredHub

/** The live environment reads the saved hubs and the known hubs from the real DataStore. */
@RunWith(RobolectricTestRunner::class)
class LiveAppEnvironmentStoreTest {
    private val env = LiveAppEnvironment(ApplicationProvider.getApplicationContext())
    private val a = HubOrigin.parse("https://hub.example.org")!!
    private val b = HubOrigin.parse("https://demo.example.net")!!

    /** The app's DataStore outlives the test in this process: a later test must start with no saved hub. */
    @After
    fun forget() = runBlocking {
        env.hubs.remove(a)
        env.hubs.remove(b)
        assertEquals(emptyList<SavedHub>(), env.savedHubs())
    }

    @Test
    fun theSavedHubsAreTheKnownHubsTheMostRecentFirst() {
        runBlocking {
            env.hubs.save(StoredHub(a, "Our family", "per_a", "Alice", Instant.ofEpochSecond(100)))
            env.hubs.save(StoredHub(b, "Demo", "per_d", "Dana", Instant.ofEpochSecond(200)))
        }

        assertEquals(listOf(b, a), env.knownHubs())
        assertEquals(
            listOf(SavedHub(b.string, "Demo", personId = "per_d"), SavedHub(a.string, "Our family", personId = "per_a")),
            env.savedHubs(),
        )
    }
}
