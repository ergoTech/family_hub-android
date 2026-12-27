package familyhub.fakehub

import familyhub.hubkit.client.HubError
import familyhub.hubkit.client.HubErrorCode
import familyhub.hubkit.client.HubOrigin
import familyhub.hubkit.confirm.DeviceKeyRecord
import familyhub.hubkit.confirm.DeviceKeyring
import familyhub.hubkit.confirm.DeviceKeysWire
import familyhub.hubkit.confirm.InMemoryDeviceKeyStore
import familyhub.hubkit.confirm.SoftwareDeviceKeys
import familyhub.hubkit.discovery.DiscoveryFetch
import familyhub.hubkit.models.DeviceRegistration
import familyhub.hubkit.push.NotifyKind
import familyhub.hubkit.push.PushDeviceEntry
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/** The registration of an Android phone with FakeHub, by the rules of `fh:docs/PUSH.md`, "Device keys" and "Android". */
class FakeHubDeviceTest {
    private val hub = FakeHub(conditions = FakeHub.Conditions(confirm = true), stepUpFresh = true)
    private val origin = HubOrigin.parse(hub.origin)!!
    private val entry = PushDeviceEntry.make(origin, hub.viewerId()!!)
    private val keyring = DeviceKeyring(InMemoryDeviceKeyStore(), SoftwareDeviceKeys())

    private fun keys(device: String = entry.deviceId, origin: HubOrigin = this.origin): DeviceKeyRecord =
        runBlocking { keyring.enable(device, origin, "Turn on") }

    private fun put(keys: DeviceKeysWire?, features: List<String>? = emptyList()) =
        runBlocking { hub.registerDevice(entry.deviceId, DeviceRegistration(entry, "org.example.app", keys, features)) }

    private fun refusal(block: () -> Unit): HubErrorCode? = try {
        block()
        null
    } catch (e: HubError) {
        e.code
    }

    private fun listed() = runBlocking { hub.notifySettings() }.devices.firstOrNull { it.id == entry.deviceId }

    @Test
    fun aNewPhoneGetsItsSecretOnceAndIsListedWithItsFingerprints() {
        val record = keys()
        val first = put(record.wire)
        assertNotNull(first.secret)
        assertEquals("android", first.device.platform)
        assertEquals(record.signFingerprint, listed()!!.keys!!.sign)
        assertNull("only a new device gets one", put(record.wire).secret)
        assertEquals(emptyList<String>(), hub.confirmFeatures(entry.deviceId))
    }

    @Test
    fun aProofForAnotherDeviceOrHubIsRefused() {
        val otherDevice = keys(device = PushDeviceEntry.make(origin, "per_x").deviceId)
        val otherHub = keys(origin = HubOrigin.parse("https://other.example.org")!!)
        val good = keys().wire!!
        for (wire in listOf(otherDevice.wire!!, otherHub.wire!!, good.copy(agree = good.sign), good.copy(proof = "AA"))) {
            assertEquals(HubErrorCode.Invalid, refusal { put(wire) })
        }
        assertNull(listed())
    }

    @Test
    fun aPutWithoutKeysKeepsThem() {
        val record = keys()
        put(record.wire)
        put(null, null)
        assertEquals(record.signFingerprint, listed()!!.keys!!.sign)
    }

    @Test
    fun aHubWithoutPushesOrWithoutTheAppTakesNoPhone() {
        hub.setConditions(FakeHub.Conditions(pushOff = true))
        assertEquals(HubErrorCode.PushOff, refusal { put(null) })
        hub.setConditions(FakeHub.Conditions(android = false))
        assertEquals(HubErrorCode.Invalid, refusal { put(null) })
    }

    @Test
    fun onlyNewKeysNeedTheStepUp() {
        val record = keys()
        put(record.wire)
        hub.setConditions(FakeHub.Conditions(confirm = true, keysNeedStepUp = true))
        hub.expireStepUp()
        assertNull("the same keys", refusal { put(record.wire) })
        assertEquals(HubErrorCode.StepUpRequired, refusal { put(keys().wire) })
        hub.grantStepUp()
        assertNull(refusal { put(keys().wire) })
    }

    @Test
    fun aDeletedPhoneIsGone() = runBlocking {
        put(keys().wire)
        hub.deleteDevice(entry.deviceId)
        assertNull(listed())
        assertEquals(HubErrorCode.NotFound, refusal { runBlocking { hub.deleteDevice(entry.deviceId) } })
    }

    private val token = "fcm-token-of-this-phone:0001"

    private fun putToken(token: String = this.token) =
        runBlocking { hub.registerDevice(entry.deviceId, DeviceRegistration(entry, "org.example.app", lang = "uk", fcmToken = token)) }

    @Test
    fun aHubThatSaysFcmPushesAlertsAndCallsToThePhone() {
        hub.setConditions(FakeHub.Conditions(fcm = true))
        assertTrue(runBlocking { hub.discovery() }.let { (it as DiscoveryFetch.Document).document.fcm })
        assertTrue(putToken().device.alerts)
        assertEquals("uk", hub.lang(entry.deviceId))
        assertEquals(FakeHub.NotifyOutcome.Delivered(1), hub.notify("school", NotifyKind.ALERT, "A new mark"))
        assertEquals(FakeHub.NotifyOutcome.Delivered(1), hub.notify("school", NotifyKind.CALL, "Class starts"))
        assertEquals(listOf(entry.deviceId, entry.deviceId), hub.sentPushes().map { it.device })
    }

    @Test
    fun aHubWithoutFcmIgnoresTheToken() {
        assertFalse(putToken().device.alerts)
        assertNull(hub.fcmToken(entry.deviceId))
        for (off in listOf(FakeHub.Conditions(fcm = true, android = false), FakeHub.Conditions(fcm = true, pushOff = true))) {
            hub.setConditions(off)
            assertFalse(runBlocking { hub.discovery() }.let { (it as DiscoveryFetch.Document).document.fcm })
        }
    }

    @Test
    fun theDevicesSecretChangesItsTokenUntilFcmRefusesTheOldOne() {
        hub.setConditions(FakeHub.Conditions(fcm = true))
        val mine = entry.withSecret(putToken().secret)
        runBlocking { hub.updateFcmToken(mine, "fcm-token-of-this-phone:0002") }
        assertEquals("fcm-token-of-this-phone:0002", hub.fcmToken(entry.deviceId))
        assertEquals(HubErrorCode.Invalid, refusal { runBlocking { hub.updateFcmToken(mine, "no") } })

        hub.dropUnregistered(entry.deviceId)
        assertNull(listed())
        assertEquals(HubErrorCode.NotFound, refusal { runBlocking { hub.updateFcmToken(mine, token) } })
        assertNotNull("a new device, with a new secret", putToken().secret)
    }

    @Test
    fun aReinstallOnTheSamePhoneTakesThePlaceOfTheOldDevice() {
        hub.setConditions(FakeHub.Conditions(fcm = true))
        putToken()
        val again = PushDeviceEntry.make(origin, hub.viewerId()!!)
        runBlocking { hub.registerDevice(again.deviceId, DeviceRegistration(again, "org.example.app", fcmToken = token)) }
        assertNull(listed())
        assertEquals(token, hub.fcmToken(again.deviceId))
    }
}
