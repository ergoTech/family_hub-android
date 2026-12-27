package familyhub.app.model

import familyhub.app.R
import familyhub.fakehub.FakeHub
import familyhub.hubkit.client.HubApi
import familyhub.hubkit.client.HubError
import familyhub.hubkit.client.HubErrorCode
import familyhub.hubkit.client.HubOrigin
import familyhub.hubkit.confirm.DeviceKeyError
import familyhub.hubkit.confirm.DeviceKeyException
import familyhub.hubkit.confirm.DeviceKeyring
import familyhub.hubkit.confirm.InMemoryDeviceKeyStore
import familyhub.hubkit.confirm.SoftwareDeviceKeys
import familyhub.hubkit.models.DeviceRegistered
import familyhub.hubkit.models.DeviceRegistration
import familyhub.hubkit.push.InMemoryPushEntryStore
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitCancellation
import kotlinx.coroutines.cancel
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Assert.fail
import org.junit.Test

/** This phone's keys and its registration ([PhoneDevice], [ConfirmKeysModel]) on a [FakeHub] with the hub's rules. */
class PhoneDeviceTest {
    private val scope = CoroutineScope(Job() + Dispatchers.Unconfined)
    private val entries = InMemoryPushEntryStore()
    private val software = SoftwareDeviceKeys()
    private var unavailable: DeviceKeyError? = null

    /** The registrations the hub got, in order. */
    private val sent = mutableListOf<DeviceRegistration>()

    /** Set: a registration waits for it on its way back. */
    private var gate: CompletableDeferred<Unit>? = null

    /** The hub never answers a device's deletion. */
    private var hangs = false

    /** The hub says that the device id is another person's. */
    private var taken = false

    private inner class Api(private val fake: FakeHub) : HubApi by fake {
        override suspend fun registerDevice(deviceId: String, registration: DeviceRegistration): DeviceRegistered {
            sent += registration
            if (taken) throw HubError(HubErrorCode.DeviceTaken, 409)
            return fake.registerDevice(deviceId, registration).also { gate?.await() }
        }

        override suspend fun deleteDevice(deviceId: String) {
            if (hangs) awaitCancellation()
            fake.deleteDevice(deviceId)
        }
    }

    private lateinit var fake: FakeHub
    private lateinit var env: FakeAppEnvironment
    private lateinit var phone: PhoneDevice
    private lateinit var model: AppModel
    private val hub get() = model.active!!
    private val origin get() = HubOrigin.parse(fake.origin)!!
    private val person get() = fake.viewerId() ?: error("a viewer")

    @After
    fun close() = scope.cancel()

    private fun start(conditions: FakeHub.Conditions = FakeHub.Conditions(confirm = true), supported: Boolean = true) {
        fake = FakeHub(conditions = conditions, stepUpFresh = true)
        seeded = runBlocking { fake.notifySettings() }.devices.map { it.id }.toSet()
        phone = PhoneDevice(
            entries = entries,
            keyring = if (supported) DeviceKeyring(InMemoryDeviceKeyStore(), software) else null,
            publicApi = fake,
            bundle = "org.example.familyhub",
            language = { "uk" },
            availability = { unavailable },
            scope = scope,
            work = Dispatchers.Unconfined,
        )
        env = FakeAppEnvironment(listOf(fake), language = { "uk" }, phone = phone, client = { Api(it) })
        launchApp()
    }

    private fun launchApp() = runBlocking {
        model = AppModel(env, scope)
        model.start().join()
        assertEquals(HubState.Ready, hub.state)
    }

    private fun page(): Pair<NotifySettingsModel, ConfirmKeysModel> = runBlocking {
        val page = NotifySettingsModel(hub)
        page.load()
        page to page.confirmKeys!!
    }

    private fun target(api: HubApi) = PhoneDevice.Target(origin, person, api, confirm = true, fcm = false)

    /** The person's devices on the hub, without those of the scenario. */
    private fun onHub() = runBlocking { fake.notifySettings() }.devices.filter { it.id !in seeded }

    private lateinit var seeded: Set<String>

    @Test
    fun turningConfirmationsOnRegistersAnAndroidPhoneWithItsKeys() = runBlocking {
        start()
        assertTrue("nothing is registered before the person asks", sent.isEmpty())
        val (_, keys) = page()
        assertEquals(ConfirmKeysModel.State.Off, keys.state)

        keys.enable().join()
        val device = onHub().single()
        assertEquals("android", device.platform)
        assertEquals("Android phone", device.name)
        assertEquals(ConfirmKeysModel.State.On(device.keys!!.sign), keys.state)
        val registration = sent.single()
        assertEquals("org.example.familyhub", registration.bundle)
        assertEquals("uk", registration.lang)
        assertEquals("no kind the app cannot answer", emptyList<String>(), registration.confirmFeatures)
        assertEquals("the device's own secret is kept", 43, entries.entries().single().secret!!.length)
        assertEquals("one prompt", 1, software.unlocks.size)

        // The page opened again shows the same.
        assertEquals(keys.state, page().second.state)
    }

    @Test
    fun aLaunchPutsThePhoneBackWithoutAPrompt() = runBlocking {
        start()
        page().second.enable().join()
        val id = entries.entries().single().deviceId
        fake.deleteDevice(id)
        launchApp()
        assertEquals("registered again with the same keys", id, onHub().single().id)
        assertNotNull(onHub().single().keys)
        assertEquals("no other prompt", 1, software.unlocks.size)
    }

    @Test
    fun aHubWithoutConfirmationsHasNoSectionAndGetsNoKeys() = runBlocking {
        start(FakeHub.Conditions(confirm = false))
        val page = NotifySettingsModel(hub)
        page.load()
        assertNull(page.confirmKeys)
        phone.makeKeys(origin, person, "Turn on")
        launchApp()
        assertTrue(sent.isEmpty())
    }

    @Test
    fun aHubWhoseOperatorDidNotNameTheAppIsSaidAndCanBeTriedAgain() = runBlocking {
        start(FakeHub.Conditions(confirm = true, android = false))
        val (_, keys) = page()
        keys.enable().join()
        assertEquals(ConfirmKeysModel.State.NotOnHub, keys.state)
        assertNull("the page says it, no alert", keys.error)
        assertFalse(keys.busy)

        fake.setConditions(FakeHub.Conditions(confirm = true))
        keys.sendAgain().join()
        assertTrue(keys.state is ConfirmKeysModel.State.On)
        assertEquals("the same keys, no other prompt", 1, software.unlocks.size)
    }

    @Test
    fun aCancelledPromptChangesNothing() = runBlocking {
        start()
        val (_, keys) = page()
        software.failure = DeviceKeyError.CANCELLED
        keys.enable().join()
        assertEquals(ConfirmKeysModel.State.Off, keys.state)
        assertNull(model.dialog)
        assertTrue(sent.isEmpty())
        assertFalse(keys.busy)
    }

    @Test
    fun aPhoneWithoutAFingerprintIsToldToSetOneUp() = runBlocking {
        start()
        val (_, keys) = page()
        unavailable = DeviceKeyError.NOT_ENROLLED
        keys.enable().join()
        assertEquals(R.string.android_confirm_no_biometrics, (model.dialog as AppDialog.Alert).message)
        assertTrue("no prompt that cannot work", software.unlocks.isEmpty())
        assertEquals(ConfirmKeysModel.State.Off, keys.state)
    }

    @Test
    fun aPhoneThatCannotHoldTheKeysSaysSo() = runBlocking {
        start(supported = false)
        assertEquals(ConfirmKeysModel.State.Unsupported, page().second.state)
        try {
            phone.makeKeys(origin, person, "Turn on")
            fail("made")
        } catch (e: DeviceKeyException) {
            assertEquals(DeviceKeyError.UNSUPPORTED, e.error)
        }
    }

    @Test
    fun aNewFingerprintLosesTheKeysAndNewOnesReplaceThemOnTheHub() = runBlocking {
        start()
        val (_, keys) = page()
        keys.enable().join()
        val old = onHub().single()
        software.lost += software.aliases()
        sent.clear()
        launchApp()
        assertTrue("dead keys are not sent", sent.isEmpty())
        val again = page().second
        assertEquals(ConfirmKeysModel.State.Lost, again.state)

        again.enable().join()
        val new = onHub().single()
        assertEquals("the same device", old.id, new.id)
        assertEquals(ConfirmKeysModel.State.On(new.keys!!.sign), again.state)
        assertTrue(old.keys!!.sign != new.keys!!.sign)
    }

    @Test
    fun newKeysThatNeedAStepUpAskForItAndGoOnce() = runBlocking {
        start(FakeHub.Conditions(confirm = true, keysNeedStepUp = true))
        val document = hub.document!!
        val authenticator = env.authenticator(familyhub.hubkit.auth.RelyingParty.of(document))
        SignInCoordinator.register(fake, authenticator, fake.issueDeviceLink(person), null, null, reason = "Create")
        fake.expireStepUp()
        env.verifier.reasons.clear()
        val (_, keys) = page()
        keys.enable().join()
        assertTrue(keys.state is ConfirmKeysModel.State.On)
        assertEquals("one step-up", 1, env.verifier.reasons.size)
        assertEquals("one prompt for the keys", 1, software.unlocks.size)
    }

    @Test
    fun removingTheHubDeletesTheDeviceThereAndTheKeysHere() = runBlocking {
        start()
        page().second.enable().join()
        val entry = entries.entries().single()
        val saved = hub.saved
        model.remove(saved).join()
        assertTrue(entries.entries().isEmpty())
        assertEquals("no private key is left", 0, software.count)
        try {
            fake.deleteDevice(entry)
            fail("the hub still has the device")
        } catch (e: HubError) {
            assertEquals(HubErrorCode.NotFound, e.code)
        }
    }

    @Test
    fun removingAHubThatDoesNotAnswerStillForgetsTheKeys() = runBlocking {
        start()
        page().second.enable().join()
        fake.setConditions(FakeHub.Conditions(confirm = true, unreachable = true))
        model.remove(hub.saved).join()
        assertTrue(entries.entries().isEmpty())
        assertEquals(0, software.count)
    }

    @Test
    fun anAnswerThatComesAfterTheDeviceWasForgottenBringsNothingBack() = runBlocking {
        start()
        phone.makeKeys(origin, person, "Turn on")
        val held = CompletableDeferred<Unit>().also { gate = it }
        val put = scope.async { phone.register(target(Api(fake))) }
        val forget = scope.async { phone.forget(origin, Api(fake)) }
        assertTrue("forgotten at once", entries.entries().isEmpty())
        held.complete(Unit)
        put.await()
        forget.await()
        assertTrue(entries.entries().isEmpty())
        assertTrue("the deletion came last", onHub().isEmpty())
    }

    @Test
    fun aHubLeftWhileThePromptIsUpKeepsNoKeys() = runBlocking {
        start()
        val answer = CompletableDeferred<Unit>().also { software.hold = it }
        val made = scope.async { runCatching { phone.makeKeys(origin, person, "Turn on") } }
        phone.forget(origin, tellHub = false)
        answer.complete(Unit)
        assertEquals(DeviceKeyError.CANCELLED, (made.await().exceptionOrNull() as DeviceKeyException).error)
        assertEquals("no private key is left", 0, software.count)
        assertTrue(entries.entries().isEmpty())
    }

    @Test
    fun aHubThatHangsOnTheDeviceStillGetsTheSignOut() = runBlocking {
        start()
        page().second.enable().join()
        hangs = true
        model.remove(hub.saved).join()
        // The alert that the session may stay open there comes when `logout` was never answered.
        assertNull("the sign-out reached the hub", model.dialog)
        assertEquals(0, software.count)
    }

    @Test
    fun aTakenDeviceIdIsSaid() = runBlocking {
        start()
        val (_, keys) = page()
        taken = true
        keys.enable().join()
        assertEquals(ConfirmKeysModel.State.Off, keys.state)
        assertEquals(R.string.confirm_settings_notregistered, (model.dialog as AppDialog.Alert).message)
    }

    @Test
    fun aDeviceIdOfAnotherPersonGetsNewKeysNextTime() = runBlocking {
        start()
        phone.makeKeys(origin, person, "Turn on")
        val taken = object : HubApi by fake {
            override suspend fun registerDevice(deviceId: String, registration: DeviceRegistration): DeviceRegistered =
                throw HubError(HubErrorCode.DeviceTaken, 409)
        }
        try {
            phone.register(target(taken))
            fail("registered")
        } catch (e: HubError) {
            assertEquals(HubErrorCode.DeviceTaken, e.code)
        }
        assertEquals(PhoneDevice.Keys.None, phone.keys(origin, person))
        assertEquals(0, software.count)
    }
}
