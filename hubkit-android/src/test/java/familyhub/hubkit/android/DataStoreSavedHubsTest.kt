package familyhub.hubkit.android

import androidx.datastore.core.DataStore
import androidx.datastore.preferences.core.PreferenceDataStoreFactory
import androidx.datastore.preferences.core.Preferences
import androidx.datastore.preferences.core.edit
import androidx.datastore.preferences.core.stringPreferencesKey
import familyhub.hubkit.client.HubOrigin
import familyhub.hubkit.client.SavedHub
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.cancelAndJoin
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.File
import java.time.Instant

/** The saved hubs in a DataStore file: `SavedHubsTests.oneRecordPerOriginTheMostRecentFirst`, on the disk. */
class DataStoreSavedHubsTest {
    @get:Rule
    val folder = TemporaryFolder()

    private val a = HubOrigin.parse("https://hub.example.org")!!
    private val b = HubOrigin.parse("https://demo.example.net")!!

    private fun at(seconds: Long) = Instant.ofEpochSecond(seconds)

    private fun withStore(file: File, block: suspend (DataStoreSavedHubs, DataStore<Preferences>) -> Unit) =
        runBlocking {
            val job = Job()
            val dataStore = PreferenceDataStoreFactory.create(scope = CoroutineScope(Dispatchers.IO + job)) { file }
            try {
                block(DataStoreSavedHubs(dataStore), dataStore)
            } finally {
                job.cancelAndJoin()
            }
        }

    @Test
    fun oneRecordPerOriginTheMostRecentFirst() {
        val file = File(folder.root, "saved_hubs.preferences_pb")
        withStore(file) { hubs, _ ->
            hubs.save(SavedHub(a, "Family Hub", "per_a", "Alice", at(100)))
            hubs.save(SavedHub(b, "Demo", "per_d", "Dana", at(200)))
            assertEquals(listOf(b, a), hubs.all().map { it.origin })
            hubs.touch(a, at(300))
            assertEquals(a, hubs.current()?.origin)
            hubs.save(SavedHub(a, "Family Hub", "per_c", "Carlos", at(400)))
            assertEquals(2, hubs.all().size)
            assertEquals("Carlos", hubs.current()?.personName)
        }
        // Another store on the same file, after a restart, reads the same.
        withStore(file) { hubs, dataStore ->
            assertEquals(listOf("per_c", "per_d"), hubs.all().map { it.personId })
            hubs.remove(a)
            assertEquals(listOf(b), hubs.all().map { it.origin })
            // Nothing secret in it.
            assertFalse(dataStore.data.first()[stringPreferencesKey("fh.savedHubs")]!!.contains("token"))
        }
    }

    @Test
    fun aValueThatDoesNotDecodeIsNoHub() = withStore(File(folder.root, "bad.preferences_pb")) { hubs, dataStore ->
        dataStore.edit { it[stringPreferencesKey("fh.savedHubs")] = "garbage" }
        assertEquals(emptyList<SavedHub>(), hubs.all())
        hubs.save(SavedHub(a, "F", "per_a", "A", at(1)))
        assertEquals(listOf(a), hubs.all().map { it.origin })
    }
}
