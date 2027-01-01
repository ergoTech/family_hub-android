package familyhub.app.model

import familyhub.app.R
import familyhub.fakehub.FakeHub
import familyhub.fakehub.Scenario
import familyhub.hubkit.client.HubApi
import familyhub.hubkit.client.HubError
import familyhub.hubkit.client.HubErrorCode
import familyhub.hubkit.client.HubOrigin
import familyhub.hubkit.confirm.DeviceKeyError
import familyhub.hubkit.confirm.DeviceKeyring
import familyhub.hubkit.confirm.InMemoryDeviceKeyStore
import familyhub.hubkit.confirm.SoftwareDeviceKeys
import familyhub.hubkit.discovery.DiscoveryFetch
import familyhub.hubkit.models.NotifySettings
import familyhub.hubkit.models.PushDevice
import familyhub.hubkit.push.InMemoryPushEntryStore
import familyhub.hubkit.push.NotifyKind
import familyhub.hubkit.push.PushDeviceEntry
import familyhub.hubkit.push.PushKind
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.cancel
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * «Notifications and calls» → «My devices» on a `FakeHub`: the cases of `NotifySettingsModelTests`
 * (`fh:ios/FamilyHubTests/Push/NotifySettingsModelTests.swift`, family-hub v1.23.0) that have devices in them, with this
 * phone an Android one. The switches' cases are in [NotifySettingsModelTest].
 *
 * `afterNotNowThePageOffersThisIPhone` has no counterpart: on Android «Not Now» keeps only the system's question back,
 * the phone is on the hub all the same ([familyhub.app.ui.NotificationsQuestionTest]). The iPhone's watch rows have none
 * either.
 */
class NotifyDevicesTest {
    private val scope = CoroutineScope(Job() + Dispatchers.Unconfined)
    private val entries = InMemoryPushEntryStore()
    private val off = PushOffStore.InMemory()
    private var token: String? = "fcm-token-of-this-phone:0001"
    private var allowed = true
    private var fullScreen = true
    private var ringRefused: HubError? = null
    private var deleteRefused: HubError? = null
    /** What happens after the hub deleted a device, before its answer reaches the page. */
    private var afterDelete: () -> Unit = {}
    /** A platform this app does not know, for the devices that are not this phone or an Apple one. */
    private var foreignPlatform: String? = null
    private val otherHub = FakeHub(Scenario.Member, origin = "https://other.example.org")
    private val keys = SoftwareDeviceKeys()

    private var hub = FakeHub(conditions = FakeHub.Conditions(fcm = true), stepUpFresh = true)
    private lateinit var phone: PhoneDevice
    private lateinit var model: AppModel

    private val FakeHub.at get() = HubOrigin.parse(origin)!!

    private inner class Api(private val fake: FakeHub) : HubApi by fake {
        override suspend fun setDeviceRing(deviceId: String, ring: Boolean): PushDevice {
            ringRefused?.let { throw it }
            return fake.setDeviceRing(deviceId, ring)
        }

        override suspend fun deleteDevice(deviceId: String) {
            deleteRefused?.let { throw it }
            fake.deleteDevice(deviceId)
            afterDelete()
        }

        override suspend fun notifySettings(): NotifySettings {
            val real = fake.notifySettings()
            val platform = foreignPlatform ?: return real
            val mine = entries.entries().map { it.deviceId }
            return real.copy(
                devices = real.devices.map {
                    if (it.id in mine || it.platform == "ios") it else it.copy(platform = platform)
                },
            )
        }
    }

    @After
    fun close() = scope.cancel()

    /** A process of the app: the entries and what the person removed stay. */
    private fun process() {
        phone = PhoneDevice(
            entries = entries,
            keyring = DeviceKeyring(InMemoryDeviceKeyStore(), keys),
            publicApi = hub,
            bundle = "org.example.familyhub",
            language = { "en" },
            tokens = object : PushTokens {
                override val available = true
                override suspend fun token() = token
            },
            reach = reach@{ origin, person ->
                // Only [hub]: the other saved one is out of reach of this phone's process.
                if (origin != hub.at) return@reach null
                val document = (hub.discovery() as DiscoveryFetch.Document).document
                PhoneDevice.Target(origin, person, Api(hub), document.confirm, document.fcm)
            },
            scope = scope,
            work = Dispatchers.Unconfined,
            off = off,
        )
    }

    private fun page(): NotifySettingsModel = runBlocking {
        process()
        val permission = object : NotificationPermission {
            override val canAsk = false
            override fun asked() = Unit
            override val allowed get() = this@NotifyDevicesTest.allowed
            override val fullScreenCalls get() = fullScreen
        }
        val env = FakeAppEnvironment(
            listOf(hub, otherHub), language = { "en" }, phone = phone, notifications = permission, client = { Api(it) },
        )
        model = AppModel(env, scope)
        model.start().join()
        assertEquals(HubState.Ready, model.active!!.state)
        NotifySettingsModel(model.active!!).also { it.load() }
    }

    private fun onHub() = runBlocking { hub.notifySettings() }.devices

    private fun NotifySettingsModel.mine() = devices.single { isThisDevice(it) }

    /** Another device of the person, as its app registered it. */
    private fun addDevice(alerts: Boolean): String {
        val entry = PushDeviceEntry.make(hub.at, hub.viewerId()!!)
        hub.addDevice(
            entry, "org.example.familyhub", name = "Android phone",
            voipToken = null, alertToken = if (alerts) "b2".repeat(32) else null,
        )
        return entry.deviceId
    }

    @Test
    fun theDevicesLoadWithThisPhoneFirst() {
        val page = page()
        assertEquals(2, page.devices.size)
        assertTrue(page.isThisDevice(page.devices[0]))
        assertFalse(page.isThisDevice(page.devices[1]))
        assertFalse(page.offersThisPhone)
        assertTrue(page.phoneGetsPushes)
        assertFalse(page.systemOff)
        assertFalse(page.fullScreenOff)
        assertEquals(NotifySettingsModel.Reach.Yes, page.reach)
    }

    @Test
    fun ringingIsSwitchedPerDevice() = runBlocking {
        val page = page()
        val mine = page.mine()
        assertTrue(mine.ring)
        page.setRing(mine, false)
        assertFalse(page.mine().ring)
        assertFalse(onHub().single { it.id == mine.id }.ring)
        assertNull(page.error)
    }

    @Test
    fun aRefusedRingFlipsBack() = runBlocking {
        val page = page()
        ringRefused = HubError(HubErrorCode.Invalid, 400, "no")
        page.setRing(page.mine(), false)
        assertTrue(page.mine().ring)
        assertEquals(HubErrorCode.Invalid, (page.error as HubError).code)
    }

    @Test
    fun removingAnotherDeviceLeavesThisOne() = runBlocking {
        val page = page()
        val mine = page.thisDeviceId!!
        page.remove(page.devices.last()).join()
        assertEquals(listOf(mine), page.devices.map { it.id })
        assertEquals(listOf(mine), onHub().map { it.id })
        assertEquals(R.string.push_device_removed, page.flash)
        assertFalse(off.isOff(hub.at, hub.viewerId()!!))
        assertEquals(1, entries.entries().size)
    }

    @Test
    fun removingThisPhoneKeepsItOffUntilTurnedOn() = runBlocking {
        val page = page()
        page.remove(page.mine()).join()
        assertNull(page.error)
        assertTrue(entries.entries().isEmpty())
        assertTrue(page.offersThisPhone)
        assertEquals(1, onHub().size)
        // A new launch, or the hub's tabs showing again, do not bring it back.
        model.active!!.sceneBecameActive()
        val again = page()
        assertTrue(again.offersThisPhone)
        assertEquals(1, onHub().size)

        again.turnOnThisPhone().join()
        assertNull(again.error)
        assertFalse(again.offersThisPhone)
        assertEquals(2, again.devices.size)
        assertTrue(again.phoneGetsPushes)
        assertFalse(off.isOff(hub.at, hub.viewerId()!!))
    }

    @Test
    fun aDeviceAlreadyGoneIsTakenOffTheList() = runBlocking {
        val page = page()
        val old = page.devices.last()
        hub.dropUnregistered(old.id)
        page.remove(old).join()
        assertNull(page.error)
        assertEquals(1, page.devices.size)
    }

    @Test
    fun theTestCallReachesThisPhone() = theTestReachesThisPhone(NotifyKind.CALL, FakeHub.FakePush.Type.CALL)

    @Test
    fun theTestNotificationReachesThisPhone() = theTestReachesThisPhone(NotifyKind.ALERT, FakeHub.FakePush.Type.ALERT)

    private fun theTestReachesThisPhone(kind: NotifyKind, type: FakeHub.FakePush.Type): Unit = runBlocking {
        val page = page()
        page.test(page.mine(), kind).join()
        val push = hub.sentPushes().last()
        assertEquals(page.thisDeviceId, push.device)
        assertEquals(PushKind.TEST, push.payload.kind)
        assertEquals(type, push.type)
        assertNotNull(page.flash)
        assertNull(page.running)
    }

    @Test
    fun theSixthTestInTenMinutesIsRefused() = runBlocking {
        val page = page()
        repeat(5) { page.test(page.mine(), NotifyKind.ALERT).join() }
        assertNull(page.error)
        page.test(page.mine(), NotifyKind.ALERT).join()
        assertEquals(HubErrorCode.RateLimited, (page.error as HubError).code)
    }

    /** `anIPhoneOnlyHubShowsTheCardsAsBefore`, as this phone sees an iPhone: its ring, no tests. */
    @Test
    fun anIPhonesCardHasItsRingAndNoTests() {
        val page = page()
        val iphone = page.devices.single { !page.isThisDevice(it) }
        assertEquals("ios", iphone.platform)
        assertTrue(page.showsRing(iphone))
        assertTrue(page.testKinds(iphone).isEmpty())
        assertEquals(listOf(NotifyKind.CALL, NotifyKind.ALERT), page.testKinds(page.mine()))
    }

    @Test
    fun anotherAndroidPhoneIsListedTestedAndRemovable() = runBlocking {
        val withToken = addDevice(alerts = true)
        val without = addDevice(alerts = false)
        val page = page()
        assertEquals(4, page.devices.size)
        assertTrue("this phone stays first", page.isThisDevice(page.devices[0]))
        val a = page.devices.single { it.id == withToken }
        val b = page.devices.single { it.id == without }
        assertTrue(page.showsRing(a))
        assertEquals(listOf(NotifyKind.CALL, NotifyKind.ALERT), page.testKinds(a))
        assertFalse(page.showsRing(b))
        assertTrue(page.testKinds(b).isEmpty())

        page.test(a, NotifyKind.ALERT).join()
        assertEquals(withToken, hub.sentPushes().last().device)
        page.setRing(a, false)
        assertFalse(page.devices.single { it.id == withToken }.ring)
        val mine = page.thisDeviceId
        page.remove(a).join()
        page.remove(b).join()
        assertTrue(onHub().none { it.id == withToken || it.id == without })
        assertEquals("removing another device keeps this phone", mine, page.mine().id)
    }

    @Test
    fun aDeviceOfAPlatformTheAppDoesNotKnowIsTreatedAsAnotherPhone() {
        val withToken = addDevice(alerts = true)
        val without = addDevice(alerts = false)
        foreignPlatform = "toaster"
        val page = page()
        val a = page.devices.single { it.id == withToken }
        val b = page.devices.single { it.id == without }
        assertEquals("toaster", a.platform)
        assertTrue(page.showsRing(a))
        assertEquals(listOf(NotifyKind.CALL, NotifyKind.ALERT), page.testKinds(a))
        assertFalse(page.showsRing(b))
        assertTrue(page.testKinds(b).isEmpty())
    }

    @Test
    fun notificationsOffInSettingsAreShown() = runBlocking {
        val page = page()
        allowed = false
        page.load()
        assertTrue(page.systemOff)
        assertFalse(page.fullScreenOff)
    }

    /** Android 14 and newer may withhold the full-screen permission; the row goes when the person gives it. */
    @Test
    fun aCallThatCannotLightTheScreenIsShownUntilAllowed() {
        fullScreen = false
        val page = page()
        assertTrue(page.fullScreenOff)
        fullScreen = true
        page.readSystem()
        assertFalse(page.fullScreenOff)
    }

    @Test
    fun aHubThatCannotPushToAndroidSaysSo() {
        hub = FakeHub(conditions = FakeHub.Conditions(fcm = false), stepUpFresh = true)
        allowed = false
        val page = page()
        assertEquals(NotifySettingsModel.Reach.HubCannot, page.reach)
        assertFalse(page.offersThisPhone)
        assertFalse(page.phoneGetsPushes)
        assertFalse("no row about a permission that changes nothing here", page.systemOff)
    }

    @Test
    fun aPhoneWithoutATokenSaysSo() {
        token = null
        val page = page()
        assertEquals(NotifySettingsModel.Reach.PhoneCannot, page.reach)
        assertFalse(page.offersThisPhone)
    }

    /** Confirmations asked for on a removed phone are asking for the phone. */
    @Test
    fun turningConfirmationsOnBringsTheRemovedPhoneBack() = runBlocking {
        hub = FakeHub(Scenario.Default, FakeHub.Conditions(fcm = true, confirm = true), stepUpFresh = true)
        val page = page()
        page.remove(page.mine()).join()
        assertTrue(page.offersThisPhone)
        page.confirmKeys!!.enable().join()
        assertFalse(off.isOff(hub.at, hub.viewerId()!!))
        assertFalse("the list is read again", page.offersThisPhone)
        assertTrue(page.phoneGetsPushes)
    }

    @Test
    fun aCancelledPromptLeavesTheRemovedPhoneOff() = runBlocking {
        hub = FakeHub(Scenario.Default, FakeHub.Conditions(fcm = true, confirm = true), stepUpFresh = true)
        val page = page()
        page.remove(page.mine()).join()
        keys.failure = DeviceKeyError.CANCELLED
        page.confirmKeys!!.enable().join()
        assertTrue(off.isOff(hub.at, hub.viewerId()!!))
        assertTrue(entries.entries().isEmpty())
        // Nor does a new token or the next launch.
        phone.tokenChanged()
        model.active!!.sceneBecameActive()
        assertTrue(page().offersThisPhone)
        assertEquals(1, onHub().size)
    }

    /** «Get them on this device» while the prompt of «Confirm on this device» is up, which the person then cancels. */
    @Test
    fun aPromptCancelledAfterTheRemovedPhoneWasTurnedOnKeepsIt() = runBlocking {
        hub = FakeHub(Scenario.Default, FakeHub.Conditions(fcm = true, confirm = true), stepUpFresh = true)
        val page = page()
        page.remove(page.mine()).join()
        val prompt = CompletableDeferred<Unit>().also { keys.hold = it }
        val enabling = page.confirmKeys!!.enable()
        page.turnOnThisPhone().join()
        keys.failure = DeviceKeyError.CANCELLED
        prompt.complete(Unit)
        enabling.join()

        assertFalse(off.isOff(hub.at, hub.viewerId()!!))
        assertEquals(2, onHub().size)
        assertEquals("the phone still knows its device there", page.thisDeviceId, entries.entries().single().deviceId)
    }

    @Test
    fun aRemovalStandsWhenThePersonSwitchesHubsBeforeTheAnswer() = runBlocking {
        val page = page()
        val person = hub.viewerId()!!
        afterDelete = { model.activate(model.hubs.single { it.origin == otherHub.origin }) }
        page.remove(page.mine()).join()
        assertEquals(otherHub.origin, model.active!!.saved.origin)
        assertNull(page.error)
        assertTrue(off.isOff(hub.at, person))
        assertTrue(entries.entries().none { it.origin == hub.at })
        // A new token does not register the phone there again.
        phone.tokenChanged()
        assertEquals(1, onHub().size)
    }

    @Test
    fun aRefusedRemovalLeavesThePhoneOnTheHub() = runBlocking {
        val page = page()
        deleteRefused = HubError(HubErrorCode.Internal, 500, "broken")
        page.remove(page.mine()).join()
        assertEquals(HubErrorCode.Internal, (page.error as HubError).code)
        assertEquals(2, page.devices.size)
        assertNull(page.flash)
        assertFalse(off.isOff(hub.at, hub.viewerId()!!))
        assertEquals(1, entries.entries().size)
    }
}
