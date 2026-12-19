package familyhub.fakehub

import familyhub.hubkit.client.HubError
import familyhub.hubkit.client.HubErrorCode
import familyhub.hubkit.client.HubOrigin
import familyhub.hubkit.discovery.DiscoveryFetch
import familyhub.hubkit.models.ModuleAccess
import familyhub.hubkit.push.CallPhase
import familyhub.hubkit.push.CallState
import familyhub.hubkit.push.NotifyKind
import familyhub.hubkit.push.PushCall
import familyhub.hubkit.push.PushDeviceEntry
import familyhub.hubkit.push.PushKeyStore
import familyhub.hubkit.push.PushKind
import familyhub.hubkit.push.PushOpener
import familyhub.hubkit.push.PushSeal
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Assert.fail
import org.junit.Test
import java.security.SecureRandom
import java.time.Duration
import java.time.Instant

/**
 * What FakeHub does with pushes: the cases of `FakeHubPushTests.swift` (`fh:ios/HubKit/Tests/HubKitTests/Fakes`,
 * family-hub v1.11.0) for discovery, a module's notifications, calls and the device's own updates, and the hub's rules
 * where the iOS fake is looser.
 */
class FakeHubPushTest {
    private var clock = Instant.parse("2026-12-12T12:00:00Z")
    private val entries = mutableMapOf<String, PushDeviceEntry>()
    private val store = PushKeyStore { entries[it] }
    private val opener = PushOpener(store, BUNDLE)
    private val random = SecureRandom()

    private fun hub(scenario: Scenario = Scenario.Default, stepUpFresh: Boolean = false) =
        FakeHub(scenario, now = { clock }, stepUpFresh = stepUpFresh)

    private fun code(block: suspend () -> Unit): HubErrorCode = runBlocking {
        try {
            block()
            fail("the call should have thrown")
            error("unreachable")
        } catch (e: HubError) {
            e.code
        }
    }

    /** A new device entry on [hub] for [person] (the viewer when null), kept in the test's key store. */
    private fun add(
        hub: FakeHub,
        person: String? = null,
        name: String = "Pixel",
        ring: Boolean = true,
        voip: String? = token(),
        alert: String? = token(),
    ): PushDeviceEntry {
        val id = java.util.Base64.getUrlEncoder().withoutPadding().encodeToString(ByteArray(18).also(random::nextBytes))
        val fresh = PushDeviceEntry(id, HubOrigin.parse(hub.origin)!!, ByteArray(32).also(random::nextBytes))
        val entry = hub.addDevice(fresh, BUNDLE, person, name, ring, voip, alert)
        assertNotNull(entry.secret)
        entries[id] = entry
        return entry
    }

    private fun token(): String = ByteArray(32).also(random::nextBytes).joinToString("") { "%02x".format(it) }

    /** The call [push] carries, opened as the app opens it. */
    private fun callOf(push: FakeHub.FakePush): PushCall = opener.open(push.data).call ?: error("not a call")

    /** A call as a push re-sealed with another [cap], [id] or for another [device] would open. */
    private fun forged(push: FakeHub.FakePush, cap: String? = null, id: String? = null, device: String? = null): PushCall {
        val target = entries.getValue(device ?: push.device)
        val payload = push.payload.copy(cap = cap ?: push.payload.cap, id = id ?: push.payload.id)
        return callOf(push.copy(device = target.deviceId, sealed = PushSeal.seal(payload, target.sealKey, BUNDLE, target.deviceId)))
    }

    // Discovery

    @Test
    fun discoverySaysPushUnlessItIsOff() = runBlocking {
        val hub = hub()
        val on = (hub.discovery() as DiscoveryFetch.Document).document
        assertTrue(on.push && on.watchAlerts)
        hub.update { it.copy(pushOff = true) }
        val off = (hub.discovery() as DiscoveryFetch.Document).document
        assertFalse("the hub says both with its relay", off.push || off.watchAlerts)
    }

    // Sending and opening

    @Test
    fun aModulesNotificationFollowsTheSwitchesAndTheDevices() {
        val hub = hub()
        assertEquals("the seeded iPhone takes no pushes", FakeHub.NotifyOutcome.NoDevices, hub.notify("school", NotifyKind.ALERT, "Hi"))
        assertEquals(FakeHub.NotifyOutcome.Off, hub.notify("photos", NotifyKind.ALERT, "Hi"))
        assertEquals("not declared", FakeHub.NotifyOutcome.Refused, hub.notify("photos", NotifyKind.CALL, "Hi"))
        assertEquals("not seen", FakeHub.NotifyOutcome.Refused, hub.notify("hello", NotifyKind.ALERT, "Hi"))
        assertEquals("not a module's", FakeHub.NotifyOutcome.Refused, hub.notify("school", NotifyKind.CONFIRM, "Hi"))
        assertEquals(FakeHub.NotifyOutcome.Refused, hub.notify("nope", NotifyKind.ALERT, "Hi"))
        assertTrue(hub.sentPushes().isEmpty())

        add(hub)
        assertEquals(FakeHub.NotifyOutcome.Delivered(1), hub.notify("school", NotifyKind.ALERT, "Hi"))
        assertEquals(FakeHub.NotifyOutcome.NoDevices, hub.notify("school", NotifyKind.CALL, "Hi", person = "per_bob"))
        assertEquals(FakeHub.NotifyOutcome.Refused, hub.notify("school", NotifyKind.ALERT, "Hi", person = "per_nobody"))
        assertEquals(1, hub.sentPushes().size)
    }

    @Test
    fun aPersonLeftOutOfTheModuleGetsNothingFromIt() = runBlocking {
        val hub = hub(stepUpFresh = true)
        add(hub, person = "per_bob")
        assertEquals(FakeHub.NotifyOutcome.Delivered(1), hub.notify("school", NotifyKind.ALERT, "Hi", person = "per_bob"))
        hub.setModuleAccess("school", ModuleAccess.selected(emptyList()))
        assertEquals(FakeHub.NotifyOutcome.Refused, hub.notify("school", NotifyKind.ALERT, "Hi", person = "per_bob"))
        hub.setModuleEnabled("school", false)
        assertEquals("off for the family", FakeHub.NotifyOutcome.Refused, hub.notify("school", NotifyKind.ALERT, "Hi"))
    }

    @Test
    fun aHubWithoutPushesSendsNothing() {
        val hub = hub()
        add(hub)
        hub.update { it.copy(pushOff = true) }
        assertEquals(FakeHub.NotifyOutcome.Refused, hub.notify("school", NotifyKind.ALERT, "Hi"))
        assertTrue(hub.sentPushes().isEmpty())
    }

    @Test
    fun anAlertOpensWithItsTexts() {
        val hub = hub()
        val phone = add(hub)
        add(hub, name = "Tablet", alert = null)
        val outcome = hub.notify(
            "school", NotifyKind.ALERT, "Grade", body = "Maths: 5", url = "https://school.example.org/grades",
            urgent = true,
        )
        assertEquals("a device without an alert token takes no alerts", FakeHub.NotifyOutcome.Delivered(1), outcome)
        val push = hub.takePushes().single()
        assertEquals(FakeHub.FakePush.Type.ALERT, push.type)
        assertEquals(phone.deviceId, push.device)
        assertTrue(hub.sentPushes().isEmpty())
        assertFalse("the texts stay out of the log", "Grade" in push.toString())

        val opened = opener.open(push.data)
        assertEquals(phone.origin, opened.entry.origin)
        assertNull(opened.call)
        assertEquals(PushKind.ALERT, opened.payload.kind)
        assertEquals("school", opened.payload.module)
        assertEquals("Школьный дневник", opened.payload.moduleName)
        assertEquals("Grade", opened.payload.title)
        assertEquals("Maths: 5", opened.payload.body)
        assertTrue(opened.payload.urgent)
        assertEquals("https://school.example.org/grades", opened.payload.url)
        assertEquals("an alert carries t0 too", clock.toEpochMilli(), opened.payload.t0)
        assertNull(opened.payload.exp)
        assertNull(opened.payload.cap)
        assertEquals(opened.payload, push.payload)
    }

    // Calls

    @Test
    fun aCallRingsEveryRingingDeviceAndTheFirstAnswerDecides() = runBlocking {
        val hub = hub()
        val phone = add(hub)
        val tablet = add(hub, name = "Tablet", alert = null)
        add(hub, name = "Silent", ring = false)
        val outcome = hub.notify("school", NotifyKind.CALL, "Time for school", speech = "Time to go", ringFor = Duration.ofSeconds(30))
        assertEquals("a device that does not ring takes no calls", FakeHub.NotifyOutcome.Delivered(2), outcome)
        val pushes = hub.takePushes()
        assertEquals(listOf(FakeHub.FakePush.Type.CALL, FakeHub.FakePush.Type.CALL), pushes.map { it.type })
        assertEquals(setOf(phone.deviceId, tablet.deviceId), pushes.map { it.device }.toSet())

        val onPhone = callOf(pushes.first { it.device == phone.deviceId })
        val onTablet = callOf(pushes.first { it.device == tablet.deviceId })
        assertEquals(onPhone.id, onTablet.id)
        assertNotEquals("a capability per device", onPhone.cap, onTablet.cap)
        assertEquals(Duration.ofSeconds(30), Duration.between(onPhone.t0, onPhone.exp))
        assertTrue(onPhone.isRinging(clock))
        assertEquals("Time to go", pushes[0].payload.spokenText)
        assertEquals("${hub.origin}/api/notify/public/v1", onPhone.api)

        assertEquals(CallState(CallPhase.Ringing), hub.callState(onPhone))
        hub.answer(onTablet)
        assertEquals(CallState(CallPhase.Answered, "Tablet"), hub.callState(onPhone))
        // Later: changes nothing, still succeeds.
        hub.decline(onPhone)
        assertEquals(CallState(CallPhase.Answered, "Tablet"), hub.callPhase(onPhone.id))
        assertNull(hub.callPhase("ntf_nope"))
    }

    @Test
    fun aCallNobodyAnswersIsMissedFifteenSecondsAfterItsEnd() = runBlocking {
        val hub = hub()
        add(hub)
        hub.notify("school", NotifyKind.CALL, "Hi", ringFor = Duration.ofSeconds(45))
        val call = callOf(hub.takePushes().single())
        clock = clock.plusSeconds(45 + 15).minusMillis(1)
        assertEquals(CallPhase.Ringing, hub.callState(call).state)
        // As the hub: missed once exp + 15 s has come, not a moment later.
        clock = clock.plusMillis(1)
        assertEquals(CallPhase.Missed, hub.callState(call).state)
        hub.answer(call)
        assertEquals(CallPhase.Missed, hub.callState(call).state)
        assertNull(hub.callState(call).device)
    }

    @Test
    fun aCallOfAPersonLeftOutOfItsModuleIsMissedAndTakesNoAnswer() = runBlocking {
        val hub = hub(stepUpFresh = true)
        add(hub, person = "per_bob")
        hub.notify("school", NotifyKind.CALL, "Hi", person = "per_bob")
        val call = callOf(hub.takePushes().single())
        hub.setModuleAccess("school", ModuleAccess.selected(emptyList()))
        assertEquals(CallState(CallPhase.Missed), hub.callState(call))
        assertEquals(HubErrorCode.NotFound, code { hub.answer(call) })
        assertEquals("nothing changed", CallPhase.Ringing, hub.callPhase(call.id)?.state)
    }

    @Test
    fun aModuleSwitchedOffForTheFamilyStillAnswersItsRingingCall() = runBlocking {
        val hub = hub(stepUpFresh = true)
        add(hub)
        hub.notify("school", NotifyKind.CALL, "Hi")
        val call = callOf(hub.takePushes().single())
        hub.setModuleEnabled("school", false)
        assertEquals(CallPhase.Ringing, hub.callState(call).state)
        hub.answer(call)
        assertEquals(CallState(CallPhase.Answered, "Pixel"), hub.callState(call))
    }

    @Test
    fun aDeclineDecidesTooAndTheDefaultRingIsFortyFiveSeconds() = runBlocking {
        val hub = hub()
        add(hub, name = "Pixel 9")
        hub.notify("school", NotifyKind.CALL, "Hi")
        val call = callOf(hub.takePushes().single())
        assertEquals(Duration.ofSeconds(45), Duration.between(call.t0, call.exp))
        hub.decline(call)
        assertEquals(CallState(CallPhase.Declined, "Pixel 9"), hub.callState(call))
    }

    @Test
    fun aWrongCapabilityOrAnUnknownCallIsNotFound() = runBlocking {
        val hub = hub()
        val phone = add(hub)
        val tablet = add(hub, name = "Tablet")
        hub.notify("school", NotifyKind.CALL, "Hi")
        val push = hub.takePushes().first { it.device == phone.deviceId }

        val wrong = forged(push, cap = "A".repeat(43))
        assertEquals(HubErrorCode.NotFound, code { hub.callState(wrong) })
        assertEquals(HubErrorCode.NotFound, code { hub.answer(wrong) })
        assertEquals(HubErrorCode.NotFound, code { hub.callState(forged(push, id = "ntf_nope")) })
        // The phone's capability names the phone: it answers nothing for the tablet.
        val asTablet = forged(push, device = tablet.deviceId)
        assertEquals(HubErrorCode.NotFound, code { hub.answer(asTablet) })
        assertEquals("any capability of the call reads its state", CallPhase.Ringing, hub.callState(asTablet).state)
        assertEquals(CallPhase.Ringing, hub.callPhase(push.payload.id)?.state)
    }

    // The device's own updates

    @Test
    fun aDeviceUpdatesAndDeletesItselfWithItsSecret() = runBlocking {
        val hub = hub()
        val phone = add(hub)
        hub.updateTokens(phone, voipToken = "D4".repeat(32), alertToken = "")
        assertEquals("the hub keeps tokens lowercase", "d4".repeat(32) to null, hub.tokens(phone.deviceId))
        hub.updateTokens(phone, voipToken = null, alertToken = "e5".repeat(16))
        assertEquals("a token left out stays", "d4".repeat(32) to "e5".repeat(16), hub.tokens(phone.deviceId))
        assertEquals(HubErrorCode.Invalid, code { hub.updateTokens(phone, voipToken = "", alertToken = null) })
        assertEquals(HubErrorCode.Invalid, code { hub.updateTokens(phone, voipToken = "ab".repeat(15), alertToken = null) })
        assertEquals(HubErrorCode.Invalid, code { hub.updateTokens(phone, voipToken = "ab".repeat(101), alertToken = null) })
        assertEquals(HubErrorCode.Invalid, code { hub.updateTokens(phone, voipToken = null, alertToken = "zz".repeat(32)) })

        val wrong = phone.withSecret("x".repeat(43))
        val none = phone.withSecret(null)
        assertEquals(HubErrorCode.NotFound, code { hub.updateTokens(wrong, voipToken = null, alertToken = null) })
        // As the client: an entry without a secret is refused before anything reaches the hub.
        assertEquals(HubErrorCode.Invalid, code { hub.updateTokens(none, voipToken = null, alertToken = null) })
        assertEquals(HubErrorCode.Invalid, code { hub.deleteDevice(none) })
        assertEquals(HubErrorCode.NotFound, code { hub.deleteDevice(wrong) })
        assertEquals("d4".repeat(32) to "e5".repeat(16), hub.tokens(phone.deviceId))

        hub.deleteDevice(phone)
        assertNull(hub.tokens(phone.deviceId))
        assertNotNull("the seeded iPhone stays", hub.tokens(SEEDED))
        assertEquals(HubErrorCode.NotFound, code { hub.deleteDevice(phone) })
    }

    @Test
    fun theOwnUpdatesNeedNoSession() = runBlocking {
        val hub = hub()
        val phone = add(hub)
        hub.endSession()
        hub.updateTokens(phone, voipToken = "e5".repeat(32), alertToken = null)
        hub.deleteDevice(phone)
        assertNull(hub.tokens(phone.deviceId))
    }

    @Test
    fun anOfflineHubAnswersNothing() {
        val hub = hub()
        val phone = add(hub)
        hub.update { it.copy(offline = true) }
        assertEquals(HubErrorCode.Offline, code { hub.updateTokens(phone, voipToken = null, alertToken = "") })
        assertEquals(HubErrorCode.Offline, code { hub.deleteDevice(phone) })
        assertNotNull(hub.tokens(phone.deviceId)?.second)
    }

    @Test
    fun aTokenMovesToTheInstallThatHasItAsTheHubDecides() = runBlocking {
        val hub = hub()
        val shared = token()
        val old = add(hub, voip = shared)
        // A reinstall of the same person takes the token over: the old device goes.
        val reinstall = add(hub, voip = shared)
        assertNull(hub.tokens(old.deviceId))
        assertEquals(shared, hub.tokens(reinstall.deviceId)?.first)

        // Another person's device only loses the token (SR1-08): a token someone else has seen never deletes it.
        val bobs = add(hub, person = "per_bob")
        val bobsAlert = hub.tokens(bobs.deviceId)?.second
        hub.updateTokens(reinstall, voipToken = null, alertToken = bobsAlert)
        assertEquals(hub.tokens(bobs.deviceId)?.first to null, hub.tokens(bobs.deviceId))
        assertEquals(bobsAlert, hub.tokens(reinstall.deviceId)?.second)
    }

    @Test
    fun theHubClearsAnAlertTokenAndTheDeviceTakesNoAlertsThen() {
        val hub = hub()
        val phone = add(hub)
        hub.clearAlertToken(phone.deviceId)
        assertNull(hub.tokens(phone.deviceId)?.second)
        assertEquals(FakeHub.NotifyOutcome.NoDevices, hub.notify("school", NotifyKind.ALERT, "Hi"))
        assertEquals(FakeHub.NotifyOutcome.Delivered(1), hub.notify("school", NotifyKind.CALL, "Hi"))
    }

    @Test
    fun aDeviceIsAddedOnlyAsTheHubWouldRegisterIt() {
        val hub = hub()
        val phone = add(hub)
        val origin = HubOrigin.parse(hub.origin)!!
        fun refused(why: String, block: () -> Unit) {
            val e = runCatching(block).exceptionOrNull()
            assertTrue("$why: $e", (e is IllegalArgumentException || e is IllegalStateException) && why in e.message.orEmpty())
        }
        fun entry(id: String) = PushDeviceEntry(id, origin, ByteArray(32))
        refused("taken") { hub.addDevice(entry(phone.deviceId), BUNDLE) }
        refused("another hub") {
            hub.addDevice(PushDeviceEntry("otherHubDevice00000001", HubOrigin.parse("https://other.example.org")!!, ByteArray(32)), BUNDLE)
        }
        refused("no person") { hub.addDevice(entry("noSuchPerson0000000001"), BUNDLE, person = "per_nobody") }
        refused("voip_token") { hub.addDevice(entry("notAToken0000000000001"), BUNDLE, voipToken = "not hex") }
        refused("alert_token") { hub.addDevice(entry("notAToken0000000000002"), BUNDLE, alertToken = "ab") }
        refused("nobody") { hub(Scenario.SignedOut).addDevice(entry("signedOut000000000001"), BUNDLE) }
        // Alice has the seeded iPhone and the phone: six more, then the hub's limit.
        repeat(6) { add(hub) }
        refused("8 devices") { hub.addDevice(entry("theNinthDevice00000001"), BUNDLE) }
        hub.update { it.copy(pushOff = true) }
        refused("no pushes") { hub.addDevice(entry("pushOffDevice000000001"), BUNDLE, person = "per_bob") }
    }

    // Switches

    @Test
    fun theSettingsListTheModulesTheViewerSeesThatNotifyWithTheirSwitches() = runBlocking {
        val hub = hub()
        val settings = hub.notifySettings()
        assertTrue(settings.push)
        assertEquals(
            "a module the viewer does not see is not there; Alice turned the album's alerts off",
            listOf("photos" to listOf(NotifyKind.ALERT), "school" to listOf(NotifyKind.ALERT, NotifyKind.CALL)),
            settings.modules.map { it.id to it.kinds },
        )
        assertEquals(false, settings.modules.first { it.id == "photos" }.alert)
        assertEquals(true, settings.modules.first { it.id == "school" }.alert)
        hub.update { it.copy(pushOff = true) }
        assertFalse(hub.notifySettings().push)
    }

    @Test
    fun aSwitchWriteChangesOnlyItsKindAndTheNextReadAndNotificationFollowIt() = runBlocking {
        val hub = hub()
        add(hub)
        hub.setNotify("school", NotifyKind.CALL, on = false)
        val school = hub.notifySettings().modules.first { it.id == "school" }
        assertTrue(school.alert)
        assertFalse(school.call)
        assertEquals(FakeHub.NotifyOutcome.Off, hub.notify("school", NotifyKind.CALL, "Hi"))
        assertEquals(FakeHub.NotifyOutcome.Delivered(1), hub.notify("school", NotifyKind.ALERT, "Hi"))
        hub.setNotify("photos", NotifyKind.ALERT, on = true)
        assertEquals(true, hub.notifySettings().modules.first { it.id == "photos" }.alert)
    }

    @Test
    fun aSwitchWriteIsRefusedAsTheHubRefusesIt() {
        val hub = hub()
        assertEquals("a kind the module does not declare", HubErrorCode.Invalid, code { hub.setNotify("photos", NotifyKind.CALL, on = false) })
        assertEquals("confirm is declared by no mock module", HubErrorCode.Invalid, code { hub.setNotify("school", NotifyKind.CONFIRM, on = false) })
        assertEquals("a module the viewer does not see", HubErrorCode.NotFound, code { hub.setNotify("hello", NotifyKind.ALERT, on = false) })
        assertEquals(HubErrorCode.NotFound, code { hub.setNotify("nope", NotifyKind.ALERT, on = false) })
        assertEquals(HubErrorCode.NoSession, code { hub(Scenario.SignedOut).setNotify("school", NotifyKind.ALERT, on = false) })
        assertEquals(HubErrorCode.NoSession, code { hub(Scenario.SignedOut).notifySettings() })
    }

    private companion object {
        const val BUNDLE = "org.example.familyhub"

        /** The device the default scenario seeds for Alice: an old iPhone that takes no pushes. */
        const val SEEDED = "seedOldIphone000000000"
    }
}
