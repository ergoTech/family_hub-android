package familyhub.app.model

import familyhub.fakehub.FakeHub
import familyhub.fakehub.Scenario
import familyhub.hubkit.client.HubApi
import familyhub.hubkit.client.HubError
import familyhub.hubkit.client.HubErrorCode
import familyhub.hubkit.client.HubOrigin
import familyhub.hubkit.confirm.DeviceKeyring
import familyhub.hubkit.confirm.InMemoryDeviceKeyStore
import familyhub.hubkit.confirm.SoftwareDeviceKeys
import familyhub.hubkit.discovery.DiscoveryFetch
import familyhub.hubkit.models.DeviceRegistered
import familyhub.hubkit.models.DeviceRegistration
import familyhub.hubkit.push.InMemoryPushEntryStore
import familyhub.hubkit.push.PushDeviceEntry
import familyhub.hubkit.push.PushPublicApi
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.async
import kotlinx.coroutines.cancel
import kotlinx.coroutines.delay
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import kotlin.time.Duration
import kotlin.time.Duration.Companion.hours
import kotlin.time.Duration.Companion.milliseconds

/**
 * This phone's push token on its hubs ([PhoneDevice]): the cases of `PushRegistrarTests.swift`
 * (`fh:ios/FamilyHubTests/Push/PushRegistrarTests.swift`, family-hub v1.23.0) that an Android phone has, by the rules of
 * `fh:docs/PUSH.md`, "Android".
 */
class PhonePushTest {
    private val scope = CoroutineScope(Job() + Dispatchers.Unconfined)
    private val entries = InMemoryPushEntryStore()
    private val software = SoftwareDeviceKeys()
    private var token: String? = "fcm-token-of-this-phone:0001"
    private var firebase = true

    /** How often Google was asked for the token. */
    private var tokensAsked = 0
    private var language = "uk"

    /** What reached the hubs, in order: the calls' names. */
    private val calls = mutableListOf<String>()
    private val sent = mutableListOf<DeviceRegistration>()

    /** The errors the next registrations and token updates end in, before they reach the hub. */
    private val failures = ArrayDeque<HubError>()

    /** Set: a registration waits for it on its way back. */
    private var gate: CompletableDeferred<Unit>? = null

    /** Set: a registration waits for it before it reaches the hub. */
    private var before: CompletableDeferred<Unit>? = null

    /** A session of a hub no screen has open can be read. */
    private var sessionReadable = true

    private inner class Api(private val fake: FakeHub) : HubApi by fake {
        override suspend fun registerDevice(deviceId: String, registration: DeviceRegistration): DeviceRegistered {
            calls += "put"
            before?.await()
            failures.removeFirstOrNull()?.let { throw it }
            sent += registration
            return fake.registerDevice(deviceId, registration).also { gate?.await() }
        }

        override suspend fun deleteDevice(deviceId: String) {
            calls += "delete"
            fake.deleteDevice(deviceId)
        }
    }

    private inner class Public(private val hubs: List<FakeHub>) : PushPublicApi by hubs.first() {
        private fun hub(entry: PushDeviceEntry) = hubs.first { it.origin == entry.origin.string }

        override suspend fun updateFcmToken(entry: PushDeviceEntry, fcmToken: String) {
            calls += "token"
            failures.removeFirstOrNull()?.let { throw it }
            hub(entry).updateFcmToken(entry, fcmToken)
        }

        override suspend fun deleteDevice(entry: PushDeviceEntry) {
            calls += "own delete"
            hub(entry).deleteDevice(entry)
        }
    }

    private class Permission(override var canAsk: Boolean = true) : NotificationPermission {
        override fun asked() {
            canAsk = false
        }
    }

    private val hub = FakeHub(conditions = FakeHub.Conditions(fcm = true), stepUpFresh = true)
    private val second = FakeHub(Scenario.Member, conditions = FakeHub.Conditions(fcm = true), origin = "https://second.example.org")
    private val permission = Permission()
    private lateinit var phone: PhoneDevice
    private lateinit var model: AppModel

    private val FakeHub.at get() = HubOrigin.parse(origin)!!

    @After
    fun close() = scope.cancel()

    /** A process of the app: what is in memory starts empty, the entries stay. */
    private fun process(retryDelays: List<Duration> = List(3) { 1.milliseconds }) {
        phone = PhoneDevice(
            entries = entries,
            keyring = DeviceKeyring(InMemoryDeviceKeyStore(), software),
            publicApi = Public(listOf(hub, second)),
            bundle = BUNDLE,
            language = { language },
            tokens = object : PushTokens {
                override val available get() = firebase
                override suspend fun token() = token.also { tokensAsked++ }
            },
            reach = { origin, person ->
                calls += "reach"
                val fake = listOf(hub, second).first { it.at == origin }
                val document = (fake.discovery() as DiscoveryFetch.Document).document
                val api = if (sessionReadable) Api(fake) else null
                PhoneDevice.Target(origin, person, api, document.confirm, document.fcm)
            },
            scope = scope,
            work = Dispatchers.Unconfined,
            retryDelays = retryDelays,
        )
    }

    private fun launch(vararg hubs: FakeHub = arrayOf(hub)) = runBlocking {
        val env = FakeAppEnvironment(
            hubs.toList(), language = { language }, phone = phone, notifications = permission, client = { Api(it) },
        )
        model = AppModel(env, scope)
        model.start().join()
        assertEquals(HubState.Ready, model.active!!.state)
    }

    private fun entry(fake: FakeHub = hub) = entries.entries().single { it.origin == fake.at }

    private suspend fun until(what: () -> Boolean) = withTimeout(5_000) { while (!what()) delay(1) }

    private fun target(fake: FakeHub = hub, fcm: Boolean = true, confirm: Boolean = false) =
        PhoneDevice.Target(fake.at, fake.viewerId()!!, Api(fake), confirm, fcm)

    @Test
    fun aLaunchPutsThePhoneOnAHubThatSaysFcm() {
        process()
        launch()
        val entry = entry()
        assertEquals(24, entry.deviceId.length)
        assertEquals(token, hub.fcmToken(entry.deviceId))
        val registration = sent.single()
        assertEquals(BUNDLE, registration.bundle)
        assertEquals("uk", registration.lang)
        assertNull("no keys, so nothing about confirmations", registration.keys)
        assertNull(registration.confirmFeatures)
        assertEquals("the device's own secret is kept", 43, entry.secret!!.length)
    }

    @Test
    fun everyLaunchPutsThePhoneAgain() {
        process()
        launch()
        process()
        launch()
        assertEquals(listOf("put", "put"), calls)
        assertEquals("the same device", 1, entries.entries().size)
    }

    @Test
    fun aHubThatDoesNotSayFcmGetsNothing() {
        hub.setConditions(FakeHub.Conditions(fcm = false, confirm = true))
        process()
        launch()
        assertTrue(calls.isEmpty())
        assertTrue(entries.entries().isEmpty())
        assertFalse("nor is the person asked", model.asksNotifications)
    }

    /** Without `google-services.json` in the build there is no Firebase to ask. */
    @Test
    fun aBuildWithoutFirebaseRegistersNothing() {
        firebase = false
        process()
        launch()
        assertTrue(calls.isEmpty())
        assertTrue(entries.entries().isEmpty())
        assertFalse(model.asksNotifications)
    }

    /** No Google Play services, or Google does not answer yet: the token may come later, in another process. */
    @Test
    fun aPhoneThatGetsItsTokenLaterRegistersThen() = runBlocking {
        val later = token
        token = null
        process()
        launch()
        assertTrue(calls.isEmpty())
        assertFalse("a yes would bring nothing", model.asksNotifications)

        token = later
        process()
        phone.tokenChanged()
        assertEquals(listOf("reach", "put"), calls)
        assertEquals(token, hub.fcmToken(entry().deviceId))
    }

    @Test
    fun theOtherSavedHubsGetThePhoneAtALaunchToo() {
        process()
        launch(hub, second)
        assertEquals(token, hub.fcmToken(entry(hub).deviceId))
        assertEquals(token, second.fcmToken(entry(second).deviceId))
        assertNotEquals("no hub knows the other's id", entry(hub).deviceId, entry(second).deviceId)
    }

    @Test
    fun aNewTokenGoesToEveryHubWithTheDevicesOwnSecret() = runBlocking {
        process()
        launch(hub, second)
        process()
        calls.clear()
        sessionReadable = false
        token = "fcm-token-of-this-phone:0002"
        phone.tokenChanged()
        assertEquals(token, hub.fcmToken(entry(hub).deviceId))
        assertEquals(token, second.fcmToken(entry(second).deviceId))
        assertFalse("no session is needed", "put" in calls)

        calls.clear()
        phone.tokenChanged()
        assertTrue("the hubs have it", calls.isEmpty())
    }

    /** FCM refused the old token (404 `UNREGISTERED`): the hub dropped the device, its keys and its secret. */
    @Test
    fun aHubThatDroppedThePhoneGetsItBackWithANewToken() = runBlocking {
        process()
        launch()
        val before = entry()
        hub.dropUnregistered(before.deviceId)
        process()
        calls.clear()
        token = "fcm-token-of-this-phone:0002"
        phone.tokenChanged()
        assertEquals(listOf("reach", "token", "put"), calls)
        assertEquals(token, hub.fcmToken(before.deviceId))
        assertNotEquals("the new device's secret", before.secret, entry().secret)
        assertNotNull(entry().secret)
    }

    @Test
    fun aHubThatDroppedThePhoneGetsItBackAtTheNextLaunchWhenTheSessionCannotBeRead() = runBlocking {
        process()
        launch()
        hub.dropUnregistered(entry().deviceId)
        process()
        sessionReadable = false
        token = "fcm-token-of-this-phone:0002"
        phone.tokenChanged()
        assertNull("the old secret is worth nothing", entry().secret)

        sessionReadable = true
        process()
        launch()
        assertEquals(token, hub.fcmToken(entry().deviceId))
        assertNotNull(entry().secret)
    }

    @Test
    fun aHubThatStoppedSayingFcmGetsNoNewToken() = runBlocking {
        process()
        launch()
        process()
        calls.clear()
        hub.setConditions(FakeHub.Conditions(fcm = false))
        token = "fcm-token-of-this-phone:0002"
        phone.tokenChanged()
        assertEquals(listOf("reach"), calls)
    }

    @Test
    fun aFailureIsTriedAgainThreeTimesThenLeft() = runBlocking {
        process()
        repeat(3) { failures += HubError.unreachable() }
        phone.refresh(target()).join()
        assertEquals(List(4) { "put" }, calls)
        assertEquals(token, hub.fcmToken(entry().deviceId))

        calls.clear()
        repeat(9) { failures += HubError(HubErrorCode.RateLimited, 429) }
        phone.refresh(target()).join()
        assertEquals("no fifth try", List(4) { "put" }, calls)
    }

    @Test
    fun theWaitsAreThoseOfTheIPhone() = assertEquals(listOf(5L, 20L, 60L), PhoneDevice.RETRY_DELAYS.map { it.inWholeSeconds })

    @Test
    fun aRefusalIsNotTriedAgain() = runBlocking {
        process()
        failures += HubError(HubErrorCode.TooManyDevices, 409)
        phone.refresh(target()).join()
        assertEquals(listOf("put"), calls)
    }

    @Test
    fun aNewerWordDoesNotWaitForTheRetry() = runBlocking {
        process(retryDelays = listOf(1.hours))
        failures += HubError.unreachable()
        val loop = phone.refresh(target())
        assertEquals(listOf("put"), calls)
        token = "fcm-token-of-this-phone:0002"
        phone.tokenChanged()
        loop.join()
        assertEquals("the put that waited carries the new token", listOf("put", "put"), calls)
        assertEquals(token, hub.fcmToken(entry().deviceId))
    }

    /** Switching hubs puts the phone on the others again, while a new token for one of them waits for its retry. */
    @Test
    fun aHubSwitchDoesNotLoseATokenThatWaits() = runBlocking {
        process(retryDelays = listOf(1.hours))
        phone.refresh(target()).join()
        token = "fcm-token-of-this-phone:0002"
        failures += HubError.unreachable()
        val change = async(Dispatchers.Unconfined) { phone.tokenChanged() }
        phone.refresh(hub.at, hub.viewerId()!!).join()
        change.await()
        assertEquals(token, hub.fcmToken(entry().deviceId))
    }

    /** A saved hub whose person signed out stays in the list. */
    @Test
    fun aHubWithoutASessionGetsNoNewDevice() = runBlocking {
        process()
        sessionReadable = false
        phone.refresh(hub.at, "per_alice").join()
        assertTrue(entries.entries().isEmpty())
        assertEquals(listOf("reach"), calls)
    }

    /** The session ended, the device did not: its secret still tells the hub the token. */
    @Test
    fun aLaunchWithoutASessionTellsTheTokenWithTheDevicesSecret() = runBlocking {
        process()
        launch()
        process()
        calls.clear()
        sessionReadable = false
        token = "fcm-token-of-this-phone:0002"
        phone.refresh(hub.at, entry().personId!!).join()
        assertEquals(listOf("reach", "token"), calls)
        assertEquals(token, hub.fcmToken(entry().deviceId))
    }

    /** The only hub's session ended, and a new token never got there. */
    @Test
    fun aLaunchThatEndsInTheSignInStillTellsTheHubTheNewToken() {
        process()
        launch()
        process()
        token = "fcm-token-of-this-phone:0002"
        sessionReadable = false
        val env = object : AppEnvironment by FakeAppEnvironment(listOf(hub), phone = phone) {
            override val connector = object : HubConnector {
                override suspend fun connect(hub: SavedHub) = Connection.SignedOut
            }
        }
        runBlocking { AppModel(env, scope).start().join() }
        assertEquals(token, hub.fcmToken(entry().deviceId))
    }

    /** A hub that takes no token is no reason to ask Google for one, whatever keys this phone has there. */
    @Test
    fun aHubWithoutFcmAsksGoogleForNoToken() = runBlocking {
        hub.setConditions(FakeHub.Conditions(confirm = true))
        process()
        phone.makeKeys(hub.at, hub.viewerId()!!, "Turn on")
        phone.refresh(hub.at, hub.viewerId()!!).join()
        assertEquals("the keys went", listOf("reach", "put"), calls)
        phone.refresh(hub.at, hub.viewerId()!!).join()
        process()
        sessionReadable = false
        phone.refresh(hub.at, hub.viewerId()!!).join()
        assertEquals(0, tokensAsked)
    }

    /** The first put of this process is on its way with the old token while both come, in either order. */
    @Test
    fun aNewTokenAndAHubSwitchDuringAPutLoseNothing() = runBlocking {
        for (tokenFirst in listOf(true, false)) {
            token = "fcm-token-of-this-phone:0001"
            process()
            val held = CompletableDeferred<Unit>().also { gate = it }
            val loop = phone.refresh(target())
            token = "fcm-token-of-this-phone:0002"
            val steps = listOf<suspend () -> Unit>({ phone.tokenChanged() }, { phone.refresh(hub.at, hub.viewerId()!!).join() })
            val waiting = (if (tokenFirst) steps else steps.reversed()).map { async(Dispatchers.Unconfined) { it() } }
            gate = null
            held.complete(Unit)
            loop.join()
            waiting.forEach { it.await() }
            assertEquals("token first: $tokenFirst", token, hub.fcmToken(entry().deviceId))
        }
    }

    /** A put fails while a new token already waits: the newer word goes at once, and the put is still owed. */
    @Test
    fun aFailedPutIsStillOwedWhenAnotherWordWaits() = runBlocking {
        process(retryDelays = listOf(1.hours, 1.hours))
        phone.refresh(target()).join()
        language = "pl"
        val held = CompletableDeferred<Unit>().also { before = it }
        failures += HubError.unreachable()
        val loop = phone.refresh(target())
        val change = async(Dispatchers.Unconfined) { phone.tokenChanged() }
        before = null
        held.complete(Unit)
        withTimeout(5_000) { loop.join() }
        change.await()
        assertEquals("pl", hub.lang(entry().deviceId))
    }

    /** Given up on after its retries: the next switch of hubs tells it, not only the next launch. */
    @Test
    fun aTokenGivenUpOnGoesWithTheNextHubSwitch() = runBlocking {
        process()
        phone.refresh(target()).join()
        token = "fcm-token-of-this-phone:0002"
        repeat(4) { failures += HubError.unreachable() }
        phone.tokenChanged()
        assertNotEquals(token, hub.fcmToken(entry().deviceId))
        phone.refresh(hub.at, hub.viewerId()!!).join()
        assertEquals(token, hub.fcmToken(entry().deviceId))
    }

    @Test
    fun oneRequestAtATimeAndTheLastTokenWins() = runBlocking {
        process()
        val held = CompletableDeferred<Unit>().also { gate = it }
        val loop = phone.refresh(target())
        val changes = (2..4).map { n ->
            token = "fcm-token-of-this-phone:000$n"
            async(Dispatchers.Unconfined) { phone.tokenChanged() }
        }
        assertEquals("the others wait", listOf("put"), calls)
        gate = null
        held.complete(Unit)
        loop.join()
        changes.forEach { it.await() }
        assertEquals(listOf("put", "token"), calls)
        assertEquals("fcm-token-of-this-phone:0004", hub.fcmToken(entry().deviceId))
    }

    @Test
    fun leavingTheHubEndsAWaitingRetry() = runBlocking {
        process(retryDelays = listOf(1.hours))
        failures += HubError.unreachable()
        val loop = phone.refresh(target())
        phone.forget(hub.at, Api(hub))
        withTimeout(5_000) { loop.join() }
        assertTrue(entries.entries().isEmpty())
        assertEquals("one try, then the deletion", listOf("put", "delete"), calls)
    }

    @Test
    fun aHubLeftWhileItAnsweredKeepsNoDevice() = runBlocking {
        process()
        val held = CompletableDeferred<Unit>().also { gate = it }
        val loop = phone.refresh(target())
        val id = entry().deviceId
        // Without a session: the entry that is forgotten has no secret yet.
        phone.forget(hub.at)
        assertNotNull("the hub has it for now", hub.fcmToken(id))
        held.complete(Unit)
        loop.join()
        until { hub.fcmToken(id) == null }
        assertTrue(entries.entries().isEmpty())
        assertEquals("the answer's own secret deleted it", listOf("put", "own delete"), calls)
    }

    @Test
    fun aHubRemovedWithoutASessionIsToldWithTheDevicesSecret() = runBlocking {
        process()
        launch()
        val id = entry().deviceId
        hub.forgetSession()
        calls.clear()
        model.remove(model.hubs.single()).join()
        assertEquals(listOf("own delete"), calls)
        assertNull(hub.fcmToken(id))
    }

    @Test
    fun aDeviceIdOfAnotherPersonIsReplacedOnce() = runBlocking {
        process()
        failures += HubError(HubErrorCode.DeviceTaken, 409)
        phone.refresh(target()).join()
        assertEquals(listOf("put", "put"), calls)
        assertEquals(token, hub.fcmToken(entry().deviceId))

        calls.clear()
        repeat(9) { failures += HubError(HubErrorCode.DeviceTaken, 409) }
        phone.refresh(target()).join()
        assertEquals("a hub that refuses every id is not asked forever", listOf("put", "put"), calls)
    }

    @Test
    fun keysThatNeedAStepUpDoNotHoldTheTokenBack() = runBlocking {
        hub.setConditions(FakeHub.Conditions(confirm = true, fcm = true, keysNeedStepUp = true))
        hub.expireStepUp()
        process()
        phone.makeKeys(hub.at, hub.viewerId()!!, "Turn on")
        phone.refresh(target(confirm = true)).join()
        assertEquals(token, hub.fcmToken(entry().deviceId))
        assertEquals(listOf(false), sent.drop(1).map { it.keys != null })
        val listed = hub.notifySettings().devices.single { it.id == entry().deviceId }
        assertNull("the person sends the keys from the page", listed.keys)
        assertTrue(listed.alerts)
    }

    @Test
    fun keysAndTokenGoTogetherWithNoKindTheAppCannotAnswer() = runBlocking {
        hub.setConditions(FakeHub.Conditions(confirm = true, fcm = true))
        process()
        phone.makeKeys(hub.at, hub.viewerId()!!, "Turn on")
        phone.refresh(target(confirm = true)).join()
        val registration = sent.single()
        assertNotNull(registration.keys)
        assertEquals(token, registration.fcmToken)
        assertEquals(listOf("trust", "mint"), registration.confirmFeatures)
    }

    @Test
    fun aNewLanguageGoesToTheHub() = runBlocking {
        process()
        launch()
        calls.clear()
        model.active!!.sceneBecameActive()
        assertTrue("nothing changed", calls.isEmpty())
        language = "pl"
        model.active!!.sceneBecameActive()
        assertEquals(listOf("put"), calls)
        assertEquals("pl", hub.lang(entry().deviceId))

        // Picked on the Family tab: the activity is made again, and the app never left the front.
        language = "de"
        model.active!!.languageMayHaveChanged()
        assertEquals("de", hub.lang(entry().deviceId))
    }

    @Test
    fun thePersonIsAskedAboutNotificationsOnce() {
        process()
        launch()
        assertTrue(model.asksNotifications)
        model.notificationsAsking()
        assertFalse("not again while the question is up", model.asksNotifications)
        model.notificationsAsked()

        process()
        launch()
        assertFalse(model.asksNotifications)
    }

    /** The page says that pushes come later only while the hub cannot push to this phone. */
    @Test
    fun theSettingsPageKnowsWhetherPushesReachThisPhone() = runBlocking {
        process()
        launch()
        val page = NotifySettingsModel(model.active!!)
        page.load()
        assertTrue(page.phoneGetsPushes)
        hub.dropUnregistered(entry().deviceId)
        page.load()
        assertFalse(page.phoneGetsPushes)
    }

    private companion object {
        const val BUNDLE = "org.example.familyhub"
    }
}
