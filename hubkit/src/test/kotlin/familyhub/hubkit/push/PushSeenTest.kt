package familyhub.hubkit.push

import familyhub.hubkit.client.HubOrigin
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.File
import java.time.Instant

/**
 * The notifications a device already handled: a duplicate is not shown, acted on or rung twice. The cases of
 * `fh:ios/HubKit/Tests/HubKitTests/Push/PushSeenTests.swift` (family-hub v1.11.0), its Keychain cases on a file.
 */
class PushSeenTest {
    @get:Rule
    val folder = TemporaryFolder()

    private val hub = HubOrigin.parse("https://hub.example.com")!!
    private val other = HubOrigin.parse("https://other.example.org")!!
    private val t0 = Instant.ofEpochSecond(1_765_357_200)
    private val key = PushSeen.key(hub, "ntf_1")

    private fun checkFirstOnceUntilItExpires(store: PushSeenStore) {
        val until = t0.plus(PushSeen.ALERT_WINDOW)
        assertTrue(store.markFirst(key, until, t0))
        assertFalse(store.markFirst(key, until, t0.plusSeconds(60)))
        assertFalse(store.markFirst(key, until, until.minusSeconds(1)))
        assertTrue(store.markFirst(key, until.plus(PushSeen.ALERT_WINDOW), until.plusSeconds(1)))
    }

    @Test
    fun aKeyIsFirstOnceUntilItExpires() {
        checkFirstOnceUntilItExpires(InMemoryPushSeenStore())
        checkFirstOnceUntilItExpires(FilePushSeenStore(File(folder.root, "alerts.json")))
    }

    @Test
    fun theKeyNamesTheHubAndTheIdOnlyHashed() {
        // printf 'https://hub.example.com|ntf_1' | shasum -a 256
        assertEquals("8a04ea3d2a31d0790eb82e181dc65cab", key)
        assertNotEquals("another hub's id is another key", key, PushSeen.key(other, "ntf_1"))
        assertNotEquals(key, PushSeen.key(hub, "ntf_2"))
    }

    @Test
    fun theListStaysBounded() {
        val list = HashMap<String, Long>()
        for (i in 0 until 300) assertTrue(PushSeen.mark(list, "k$i", t0.plusSeconds(1000L + i), t0))
        assertEquals(PushSeen.CAPACITY, list.size)
        assertNull("the key that expires first goes", list["k43"])
        assertEquals(setOf("k44", "k299"), list.keys.filter { it == "k44" || it == "k299" }.toSet())
        // Expired keys go before the capacity counts.
        PushSeen.mark(list, "late", t0.plusSeconds(9000), t0.plusSeconds(2000))
        assertEquals(setOf("late"), list.keys)
    }

    @Test
    fun aMarkNeverGetsShorterAndEndsOnAWholeSecond() {
        val list = HashMap<String, Long>()
        PushSeen.mark(list, "k", t0.plusSeconds(100), t0)
        PushSeen.mark(list, "k", t0.plusSeconds(10), t0)
        assertEquals(t0.epochSecond + 100, list["k"])
        PushSeen.mark(list, "k", t0.plusSeconds(200).plusMillis(1), t0)
        assertEquals("rounded up", t0.epochSecond + 201, list["k"])
    }

    @Test
    fun aListPersistsInItsFile() {
        val file = File(folder.root, "new/taps.json")
        assertTrue(FilePushSeenStore(file).markFirst(key, t0.plusSeconds(60), t0))
        // A later process reads the same file.
        assertFalse(FilePushSeenStore(file).markFirst(key, t0.plusSeconds(60), t0.plusSeconds(1)))
        assertEquals("""{"$key":${t0.epochSecond + 60}}""", file.readText())
        assertEquals("no temporary file stays", listOf("taps.json"), file.parentFile.list()!!.toList())
        val calls = FilePushSeenStore(File(folder.root, "new/calls.json"))
        assertTrue("each list is its own", calls.markFirst(key, t0.plusSeconds(60), t0))
        val short = FilePushSeenStore(File(folder.root, "a"))
        assertTrue("a short file name", short.markFirst(key, t0.plusSeconds(60), t0))
        assertFalse(short.markFirst(key, t0.plusSeconds(60), t0))
    }

    @Test
    fun aDamagedFileIsAnEmptyListAndHeals() {
        val file = File(folder.root, "taps.json")
        for (damaged in listOf("", "not json", "[]", """{"k":"v"}""", """{"k":1""")) {
            file.writeText(damaged)
            val store = FilePushSeenStore(file)
            assertTrue(damaged, store.markFirst(key, t0.plusSeconds(60), t0))
            assertFalse(damaged, store.markFirst(key, t0.plusSeconds(60), t0))
        }
    }

    @Test
    fun aFileThatCannotBeReadOrWrittenNeverLosesANotification() {
        // A directory in the file's place: reading it is an IOException.
        val unreadable = File(folder.root, "directory").apply { mkdirs() }
        // A file in the directory's place: the list is empty and cannot be written.
        val unwritable = File(File(folder.root, "file").apply { writeText("") }, "taps.json")
        for (file in listOf(unreadable, unwritable)) {
            val store = FilePushSeenStore(file)
            repeat(2) { assertTrue(file.name, store.markFirst(key, t0.plusSeconds(60), t0)) }
        }
        assertTrue(unreadable.isDirectory)
    }
}
