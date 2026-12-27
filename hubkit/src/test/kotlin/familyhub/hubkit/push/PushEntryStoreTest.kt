package familyhub.hubkit.push

import familyhub.hubkit.client.HubOrigin
import familyhub.hubkit.client.SessionCipher
import familyhub.hubkit.testing.SoftwareSessionCipher
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.File

/** The device entries in sealed files (the counterpart of `KeychainPushKeyStore`, family-hub v1.22.0). */
class PushEntryStoreTest {
    @get:Rule
    val folder = TemporaryFolder()

    private val hub = HubOrigin.parse("https://hub.example.org")!!
    private val cipher = SoftwareSessionCipher()
    private val directory get() = File(folder.root, "push-devices")
    private val store by lazy { FilePushEntryStore(directory, cipher) }

    @Test
    fun aNewEntryHasARandomIdAndKeyTheHubTakes() {
        val a = PushDeviceEntry.make(hub, "per_a")
        val b = PushDeviceEntry.make(hub, "per_a")
        assertEquals(24, a.deviceId.length)
        assertTrue(PushDeviceEntry.isDeviceId(a.deviceId))
        assertNotEquals(a.deviceId, b.deviceId)
        assertFalse(a.sealKey.contentEquals(b.sealKey))
        assertNull(a.secret)
    }

    @Test
    fun entriesAreKeptPerPersonAndHubWithTheirSecret() {
        val alice = PushDeviceEntry.make(hub, "per_a")
        val bob = PushDeviceEntry.make(hub, "per_b")
        store.save(alice)
        store.save(bob)
        store.save(alice.withSecret("s".repeat(43)))

        val again = FilePushEntryStore(directory, cipher)
        val read = again.entry(hub, "per_a")!!
        assertEquals(alice.deviceId, read.deviceId)
        assertArrayEquals(alice.sealKey, read.sealKey)
        assertEquals("s".repeat(43), read.secret)
        assertEquals("per_a", read.personId)
        assertEquals(2, again.entries().size)
        assertNull(again.entry(HubOrigin.parse("https://other.example.org")!!, "per_a"))

        again.delete(alice.deviceId)
        again.delete(alice.deviceId)
        assertNull(again.entry(alice.deviceId))
        assertEquals(listOf(bob.deviceId), again.entries().map { it.deviceId })
    }

    @Test
    fun theFileHidesTheEntryAndDoesNotOpenUnderAnotherName() {
        val entry = PushDeviceEntry.make(hub, "per_a").withSecret("t".repeat(43))
        store.save(entry)
        val file = File(directory, "${entry.deviceId}.entry")
        assertFalse(String(file.readBytes(), Charsets.ISO_8859_1).contains("per_a"))
        val other = PushDeviceEntry.make(hub, "per_b").deviceId
        file.copyTo(File(directory, "$other.entry"))
        assertNull(store.entry(other))
        assertFalse("a file that never opens is removed", File(directory, "$other.entry").exists())
    }

    @Test
    fun aKeyThatIsGoneMeansNoEntryAndABusyOneDeletesNothing() {
        val entry = PushDeviceEntry.make(hub, "per_a")
        store.save(entry)
        val busy = object : SessionCipher by cipher {
            override fun open(sealed: SessionCipher.Sealed, aad: ByteArray): ByteArray = throw IllegalStateException("busy")
        }
        assertThrows(PushKeyStoreException::class.java) { FilePushEntryStore(directory, busy).entry(entry.deviceId) }
        assertEquals(entry.deviceId, store.entry(entry.deviceId)!!.deviceId)
        cipher.rotate()
        assertNull(store.entry(entry.deviceId))
    }
}
