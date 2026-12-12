package familyhub.hubkit.client

import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Test
import java.time.Instant

/** The saved hubs: `SavedHubsTests` of `fh:ios/HubKit/Tests/HubKitTests/Client/SessionStoreTests.swift` (v1.11.0). */
class SavedHubsTest {
    private val a = HubOrigin.parse("https://hub.example.org")!!
    private val b = HubOrigin.parse("https://demo.example.net")!!

    private fun at(seconds: Long) = Instant.ofEpochSecond(seconds)

    @Test
    fun oneRecordPerOriginTheMostRecentFirst() = runBlocking {
        val hubs = InMemorySavedHubs()
        hubs.save(SavedHub(a, "Family Hub", "per_a", "Alice", at(100)))
        hubs.save(SavedHub(b, "Demo", "per_d", "Dana", at(200)))
        assertEquals(listOf(b, a), hubs.all().map { it.origin })
        hubs.touch(a, at(300))
        assertEquals(a, hubs.current()?.origin)
        hubs.save(SavedHub(a, "Family Hub", "per_c", "Carlos", at(400)))
        assertEquals(2, hubs.all().size)
        assertEquals("Carlos", hubs.current()?.personName)
        // Another reader of the same value reads the same.
        assertEquals(listOf("per_c", "per_d"), JsonSavedHubs.decode(hubs.json).map { it.personId })
        hubs.remove(a)
        assertEquals(listOf(b), hubs.all().map { it.origin })
        // Nothing secret in it.
        assertFalse(hubs.json!!.contains("token"))
    }

    @Test
    fun theJsonHasTheKeysOfIos() = runBlocking {
        val hubs = InMemorySavedHubs()
        hubs.save(SavedHub(a, "Family Hub", "per_a", "Alice", at(1_800_000_000)))
        assertEquals(
            """[{"last_used_at":"2027-01-15T08:00:00.000Z","name":"Family Hub","origin":"https://hub.example.org",""" +
                """"person_id":"per_a","person_name":"Alice"}]""",
            hubs.json,
        )
    }

    @Test
    fun touchingOrRemovingAHubThatIsNotSavedChangesNothing() = runBlocking {
        val hubs = InMemorySavedHubs()
        assertNull(hubs.current())
        hubs.touch(a, at(1))
        hubs.remove(a)
        assertEquals(emptyList<SavedHub>(), hubs.all())
        hubs.save(SavedHub(b, "Demo", "per_d", "Dana", at(200)))
        hubs.touch(a, at(300))
        assertEquals(listOf(SavedHub(b, "Demo", "per_d", "Dana", at(200))), hubs.all())
    }

    @Test
    fun aValueThatIsNotAListOfHubsIsNoHub() {
        val good = """{"origin":"https://hub.example.org","name":"F","person_id":"per_a","person_name":"A",""" +
            """"last_used_at":"2026-12-12T10:00:00Z"}"""
        assertEquals(1, JsonSavedHubs.decode("[$good]").size)
        for (bad in listOf(
            null,
            "",
            "garbage",
            "{}",
            good,
            "[$good,1]",
            "[$good,{}]",
            "[${good.replace("https://hub.example.org", "http://hub.example.org")}]",
            "[${good.replace("\"per_a\"", "7")}]",
            "[${good.replace("2026-12-12T10:00:00Z", "yesterday")}]",
        )) {
            assertEquals("$bad", emptyList<SavedHub>(), JsonSavedHubs.decode(bad))
        }
    }

    @Test
    fun aBadValueIsReplacedByTheNextSave() = runBlocking {
        val hubs = InMemorySavedHubs()
        hubs.save(SavedHub(a, "F", "per_a", "A", at(1)))
        // Stands for a value an older or newer app wrote: the next save writes a good list over it.
        val reader = JsonSavedHubs(object : JsonSavedHubs.Value {
            var json: String? = "garbage"
            override suspend fun read() = json
            override suspend fun update(transform: (String?) -> String) {
                json = transform(json)
            }
        })
        assertEquals(emptyList<SavedHub>(), reader.all())
        reader.save(SavedHub(b, "D", "per_d", "D", at(2)))
        assertEquals(listOf(b), reader.all().map { it.origin })
    }
}
