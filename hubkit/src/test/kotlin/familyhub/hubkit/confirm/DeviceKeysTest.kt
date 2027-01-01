package familyhub.hubkit.confirm

import familyhub.hubkit.client.HubOrigin
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Assert.fail
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.File
import java.time.Instant

/**
 * [DeviceKeyring] over software keys, and the records in files, after the keyring's cases of
 * `fh:ios/HubKit/Tests/HubKitTests/Confirm/ConfirmEngineTests.swift` (without sealing, T8.5) and
 * `DeviceBundleOpenerTests.swift` (family-hub v1.22.0).
 */
class DeviceKeysTest {
    @get:Rule
    val folder = TemporaryFolder()

    private val origin = HubOrigin.parse("https://hub.example.org")!!
    private val device = "dAlice-Android-0001"
    private val binding = BundleBinding(origin.string, "vault", "acc_a", "per_a", "add")
    private val keys = SoftwareDeviceKeys()
    private val keyring = DeviceKeyring(InMemoryDeviceKeyStore(), keys)

    private fun enable(device: String = this.device) = runBlocking { keyring.enable(device, origin, "Turn on") }

    private fun assertRefused(expected: DeviceKeyError, block: suspend () -> Unit) {
        try {
            runBlocking { block() }
            fail("no error, expected $expected")
        } catch (e: DeviceKeyException) {
            assertEquals(expected, e.error)
        }
    }

    @Test
    fun theProofIsTheSigningKeysOverTheHubTheDeviceAndBothKeys() {
        assertNull(keyring.record(device, origin))
        val record = enable()
        assertEquals("one prompt", listOf("Turn on"), keys.unlocks)
        val wire = record.wire!!
        val sign = ConfirmFormat.decodeKey(wire.sign)
        val agree = ConfirmFormat.decodeKey(wire.agree)
        val statement = ConfirmCrypto.keysStatement(origin.string, device, sign, agree)
        ConfirmFormat.verify(sign, statement, ConfirmFormat.decode(wire.proof)!!)
        assertFalse(sign.contentEquals(agree))
        assertEquals(ConfirmFormat.fingerprint(sign), record.signFingerprint)
        assertEquals(record.alias, keyring.record(device, origin)!!.alias)
        assertNull("another hub's", keyring.record(device, HubOrigin.parse("https://other.example.org")!!))
    }

    @Test
    fun aCancelledPromptKeepsTheKeysThereWere() {
        keys.failure = DeviceKeyError.CANCELLED
        assertRefused(DeviceKeyError.CANCELLED) { keyring.enable(device, origin, "Turn on") }
        assertNull(keyring.record(device, origin))
        assertEquals("the unproven keys are deleted", 0, keys.count)

        keys.failure = null
        val first = enable()
        keys.failure = DeviceKeyError.CANCELLED
        assertRefused(DeviceKeyError.CANCELLED) { keyring.enable(device, origin, "New keys") }
        assertEquals(first.alias, keyring.record(device, origin)!!.alias)
        assertFalse(keys.isLost(first))
        assertEquals(1, keys.count)
    }

    @Test
    fun newKeysReplaceTheOldOnes() {
        val first = enable()
        val second = enable()
        assertNotEquals(first.signKid, second.signKid)
        assertEquals(second.alias, keyring.record(device, origin)!!.alias)
        assertTrue("the old private keys are deleted", keys.isLost(first))
        assertEquals(1, keys.count)

        keyring.forget(device)
        assertNull(keyring.record(device, origin))
        assertEquals(0, keys.count)
    }

    @Test
    fun onePromptSignsOnceAndOpens() = runBlocking {
        val record = enable()
        val value = keys.sealedBundle(record, binding, "hunter2")
        keys.unlocks.clear()
        val unlocked = keys.unlock(record, "Approve")
        assertEquals("hunter2", unlocked.open(DeviceBundle.parse(value), binding).values["password"])
        val message = "decision".encodeToByteArray()
        ConfirmFormat.verify(record.signPublic, message, unlocked.sign(message))
        assertRefused(DeviceKeyError.FAILED) { unlocked.sign(message) }
        assertEquals("one prompt", listOf("Approve"), keys.unlocks)
    }

    @Test
    fun thePrefillAsksForTheAgreementKeyAloneAndEndsIt() = runBlocking {
        val record = enable()
        val value = keys.sealedBundle(record, binding, "hunter2")
        keys.unlocks.clear()
        assertEquals("hunter2", keyring.openBundle(value, record, binding, "Fill in").values["password"])
        assertEquals("one prompt, for the opener", listOf("Fill in"), keys.openers)
        assertTrue("no signature was authorized", keys.unlocks.isEmpty())

        val opener = keys.unlockOpener(record, "Fill in")
        opener.close()
        assertRefused(DeviceKeyError.INVALIDATED) { opener.open(DeviceBundle.parse(value), binding) }
    }

    @Test
    fun aBundleOfAnotherFormOrAnotherSealerDoesNotOpenAndTheKeysStay() {
        val record = enable()
        val value = keys.sealedBundle(record, binding, "hunter2")
        fun refused(value: String, binding: BundleBinding) = try {
            runBlocking { keyring.openBundle(value, record, binding, "Fill in") }
            null
        } catch (e: ConfirmException) {
            e.error
        }
        assertEquals(ConfirmError.SIGNATURE, refused(value, binding.copy(form = "edit")))
        // Another phone's bundle key over a bundle sealed to this phone's public key.
        val other = enable("dMallory-Android-01")
        val forger = DeviceKeyRecord(
            device, origin, other.alias, other.signPublic, record.agreePublic, other.bundlePublic, Instant.now(),
        )
        assertEquals(ConfirmError.SIGNATURE, refused(keys.sealedBundle(forger, binding, "evil"), binding))
        assertEquals(record.alias, keyring.record(device, origin)!!.alias)
    }

    @Test
    fun aSubmissionIsSealedToThisPhoneWithItsTextBoundInAndNoPrompt() = runBlocking {
        val record = enable()
        keys.unlocks.clear()
        val parts = OpenedBundle(mapOf("password" to "hunter2", "pin" to ""), mapOf("site" to "https://a.example", "alias" to ""))
        val value = keyring.sealBundle(parts, record, binding)!!
        assertEquals(record.agreeKid, DeviceBundle.parse(value).kid)
        assertTrue("sealing asks nobody", keys.unlocks.isEmpty() && keys.openers.isEmpty())
        val opened = keyring.openBundle(value, record, binding, "Fill in")
        assertEquals(mapOf("password" to "hunter2"), opened.values)
        assertEquals(mapOf("site" to "https://a.example"), opened.bound)
    }

    @Test
    fun nothingIsSealedWithoutAValueOrWithLostKeysOrPastTheLimit() {
        val record = enable()
        fun seal(password: String) = keyring.sealBundle(OpenedBundle(mapOf("password" to password), emptyMap()), record, binding)
        assertNull(seal(""))
        val tooLarge = assertThrows(ConfirmException::class.java) { seal("x".repeat(2100)) }
        assertEquals(ConfirmError.TOO_LARGE, tooLarge.error)
        keys.lost += record.alias
        assertRefused(DeviceKeyError.INVALIDATED) { seal("hunter2") }
    }

    @Test
    fun invalidatedKeysAreLost() {
        val record = enable()
        val value = keys.sealedBundle(record, binding, "x")
        assertFalse(keys.isLost(record))
        keys.lost += record.alias
        assertTrue(keys.isLost(record))
        assertRefused(DeviceKeyError.INVALIDATED) { keys.unlock(record, "Approve") }
        assertRefused(DeviceKeyError.INVALIDATED) { keyring.openBundle(value, record, binding, "Fill in") }
    }

    @Test
    fun theRecordsAreKeptInFiles() {
        val directory = File(folder.root, "device-keys")
        val store = FileDeviceKeyStore(directory)
        assertNull(store.record(device))
        val now = Instant.ofEpochMilli(1_800_000_000_123)
        val record = runBlocking { DeviceKeyring(store, keys).enable(device, origin, "Turn on", now) }

        val read = FileDeviceKeyStore(directory).record(device)!!
        assertEquals(record.wire, read.wire)
        assertArrayEquals(record.bundlePublic, read.bundlePublic)
        assertEquals(record.alias, read.alias)
        assertEquals(record.createdAt, read.createdAt)
        assertEquals("no temporary file is left", listOf("$device.json"), directory.list()!!.toList())

        val file = File(directory, "$device.json")
        file.copyTo(File(directory, "dStolen-Android-001.json"))
        assertNull("a file under another name", store.record("dStolen-Android-001"))
        file.writeText("{")
        assertNull("a damaged file", store.record(device))
        store.delete(device)
        assertFalse(file.exists())
        store.delete(device)
        assertNull("no path out of the folder", store.record("../../../../etc/passwd"))
    }
}
