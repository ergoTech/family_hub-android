package familyhub.fakehub

import familyhub.hubkit.client.HubError
import familyhub.hubkit.client.HubErrorCode
import familyhub.hubkit.client.HubOrigin
import familyhub.hubkit.confirm.BundleBinding
import familyhub.hubkit.confirm.ConfirmAnswerBody
import familyhub.hubkit.confirm.ConfirmDecision
import familyhub.hubkit.confirm.ConfirmEngine
import familyhub.hubkit.confirm.ConfirmMint
import familyhub.hubkit.confirm.ConfirmReason
import familyhub.hubkit.confirm.ConfirmRequest
import familyhub.hubkit.confirm.ConfirmSendOutcome
import familyhub.hubkit.confirm.ConfirmTrust
import familyhub.hubkit.confirm.DeviceBundle
import familyhub.hubkit.confirm.DeviceKeyring
import familyhub.hubkit.confirm.InMemoryDeviceKeyStore
import familyhub.hubkit.confirm.InMemoryReceiverPinStore
import familyhub.hubkit.confirm.MintFacts
import familyhub.hubkit.confirm.ReceiverCode
import familyhub.hubkit.confirm.ReceiverStatus
import familyhub.hubkit.confirm.SoftwareDeviceKeys
import familyhub.hubkit.confirm.TrustCheck
import familyhub.hubkit.models.DeviceRegistration
import familyhub.hubkit.push.CallRetry
import familyhub.hubkit.push.PushConfirmRef
import familyhub.hubkit.push.PushDeviceEntry
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.time.Duration
import java.time.Instant

/**
 * The whole round of a confirmation on FakeHub, from the phone's keys to the hub's check of its answer: the cases of
 * `ConfirmFakeHubTests.swift` and `ConfirmMintFakeHubTests.swift` (`fh:ios/HubKit/Tests/HubKitTests/Confirm`, family-hub
 * v1.23.0).
 */
class FakeHubDeviceConfirmTest {
    private var clock = Instant.parse("2027-01-15T08:00:00Z")

    /** The owner's phone, registered with a push token and proven keys. */
    private inner class Phone(features: List<String>? = listOf(ConfirmTrust.FEATURE, ConfirmMint.FEATURE)) {
        val hub = FakeHub(conditions = FakeHub.Conditions(confirm = true, fcm = true), now = { clock }, stepUpFresh = true)
        val origin = HubOrigin.parse(hub.origin)!!
        val entry = PushDeviceEntry.make(origin, hub.viewerId()!!)
        val provider = SoftwareDeviceKeys()
        val record = runBlocking { DeviceKeyring(InMemoryDeviceKeyStore(), provider).enable(entry.deviceId, origin, "Turn on") }
        val pins = InMemoryReceiverPinStore()
        val engine = ConfirmEngine(pins, { clock })

        init {
            runBlocking {
                hub.registerDevice(
                    entry.deviceId,
                    DeviceRegistration(entry, "org.example.app", record.wire, features, fcmToken = "fcm-token-of-this-phone:0001"),
                )
            }
            hub.usePhone { bundle, binding ->
                DeviceBundle.seal(bundle.values, bundle.bound, record.agreePublic, binding) { provider.signBundle(record, it) }
            }
        }

        fun ref(): PushConfirmRef = hub.sentPushes().last { it.device == entry.deviceId }.payload.let {
            assertEquals(4, it.code!!.length)
            PushConfirmRef(origin, it.id, entry.deviceId, it.cap!!, it.module, null)
        }

        /** The newest confirmation, read and checked. */
        suspend fun request(): ConfirmRequest = ref().let { ConfirmRequest.make(hub.confirmation(it), it) }

        suspend fun approve(request: ConfirmRequest, trust: Boolean = true, kept: List<String> = emptyList()) = engine.approve(
            request, provider.unlock(record, "1"), trust, kept, { provider.signBundle(record, it) },
        ) { provider.unlock(record, "2") }

        suspend fun send(answer: ConfirmAnswerBody, request: ConfirmRequest) =
            ConfirmEngine.send(answer, request, hub, CallRetry({ clock }) {})
    }

    private suspend fun refusal(block: suspend () -> Unit): HubErrorCode? = try {
        block()
        null
    } catch (e: HubError) {
        e.code
    }

    @Test
    fun aPairingGoesOnlyToAPhoneThatCanApproveItAndPinsWithNoEnvelope() = runBlocking {
        val old = Phone(features = null)
        assertNull("no device lists trust", old.hub.askPairing())
        assertNull("nor mint", old.hub.askConfirm(FakeConfirmKind.SIGNUP))
        assertNotNull("plain confirmations still reach it", old.hub.askConfirm(FakeConfirmKind.PLAIN))

        val p = Phone()
        val id = p.hub.askPairing()!!
        val listed = p.hub.pendingConfirms().single()
        assertEquals("Pair macbook-pro?" to "device", listed.title to listed.requires)
        assertEquals(ReceiverCode.grouped(FakeHub.PAIRING_CODE), listed.receiver!!.fingerprint)
        val r = p.request()
        assertEquals(FakeHub.PAIRING_NAME, r.trust!!.name)
        val kept = listOf(FakeHub.PAIRING_CODE)
        assertEquals(TrustCheck.Matches(FakeHub.PAIRING_CODE), p.engine.trustCheck(r, kept))
        val answer = p.approve(r, kept = kept).answer
        assertNull(answer.envelope)
        assertEquals(ConfirmSendOutcome.Taken, p.send(answer, r))
        val result = p.hub.confirmResult(id)!!
        assertTrue(result.state == "approved" && result.signed && result.envelope == null)
        assertEquals(r.trust!!.identity, p.pins.pins(p.origin).single().identity)
        assertEquals(0, p.hub.pendingConfirms().size)
    }

    @Test
    fun anApprovalForTheReceiverReachesItAndASecondAnswerIsDecided() = runBlocking {
        val p = Phone()
        val id = p.hub.askConfirm(FakeConfirmKind.LOGIN)!!
        val r = p.request()
        assertEquals(listOf(id, "school", "Log in to example.com?"), listOf(r.ref.id, r.module, r.item.title))
        assertNotEquals("school", r.moduleName)
        assertTrue(p.engine.status(r) is ReceiverStatus.New)
        val answer = p.approve(r).answer
        assertEquals(ConfirmSendOutcome.Taken, p.send(answer, r))
        val result = p.hub.confirmResult(id)!!
        assertTrue(result.state == "approved" && result.signed)
        assertEquals("alice@example.com", result.envelope!!.values["login"])
        assertEquals("https://login.example.com", result.envelope!!.bound["site"])

        // The same answer again succeeds; another one is decided, and the document says only the state.
        p.hub.answerConfirmation(r.ref, answer)
        assertEquals(ConfirmSendOutcome.Decided("approved"), p.send(p.engine.unsigned(r, ConfirmDecision.DENIED), r))
        val settled = p.hub.confirmation(r.ref)
        assertTrue(settled.state == "approved" && settled.item == null && settled.cap == null)

        p.hub.askConfirm(FakeConfirmKind.LOGIN)
        assertTrue("the next one is pinned", p.engine.status(p.request()) is ReceiverStatus.Pinned)
    }

    @Test
    fun aReceiverWithANewIdentityIsRefusedOnceItIsPinned() = runBlocking {
        val p = Phone()
        p.hub.askConfirm(FakeConfirmKind.LOGIN)
        p.request().let { p.send(p.approve(it).answer, it) }
        p.hub.rotateReceiverIdentity()
        val id = p.hub.askConfirm(FakeConfirmKind.LOGIN)!!
        val r = p.request()
        assertTrue(p.engine.status(r) is ReceiverStatus.Changed)
        assertEquals(ConfirmSendOutcome.Taken, p.send(p.approve(r).answer, r))
        val result = p.hub.confirmResult(id)!!
        assertTrue(result.state == "failed" && result.reason == "receiver_changed" && result.envelope == null)
    }

    @Test
    fun showMismatchAndForged() = runBlocking {
        val p = Phone()
        val show = p.hub.askConfirm(FakeConfirmKind.SHOW)!!
        val rs = p.request()
        assertEquals(15, rs.showSeconds)
        val shown = p.approve(rs, trust = false)
        assertEquals("alice@example.com", shown.shown!!.values["login"])
        p.send(shown.answer, rs)
        assertEquals("approved", p.hub.confirmResult(show)!!.state)

        for ((kind, reason) in listOf(FakeConfirmKind.MISMATCH to "mismatch", FakeConfirmKind.FORGED to "open")) {
            val id = p.hub.askConfirm(kind)!!
            val r = p.request()
            assertEquals("its own", kind != FakeConfirmKind.FORGED, p.engine.bundleSigned(r, p.record.bundlePublic))
            p.send(p.approve(r).answer, r)
            val result = p.hub.confirmResult(id)!!
            assertEquals("failed" to reason, result.state to result.reason)
            assertTrue(result.signed && result.envelope == null)
        }
        assertEquals("nobody was trusted for them", 0, p.pins.pins(p.origin).size)
        p.hub.usePhone(null)
        assertNull("no phone to have saved a login", p.hub.askConfirm(FakeConfirmKind.LOGIN))
    }

    @Test
    fun anUnsignedApprovalOrAnotherCapabilityIsRefused() = runBlocking {
        val p = Phone()
        p.hub.askConfirm(FakeConfirmKind.PLAIN)
        val r = p.request()
        val unsigned = ConfirmAnswerBody(r.ref.cap, r.ref.device, ConfirmDecision.APPROVED, decidedAt = clock.toEpochMilli())
        assertEquals(HubErrorCode.Invalid, refusal { p.send(unsigned, r) })
        val other = r.ref.copy(cap = "x".repeat(43))
        assertEquals(HubErrorCode.NotFound, refusal { p.hub.confirmation(other) })
        assertEquals(HubErrorCode.NotFound, refusal { p.hub.answerConfirmation(other, unsigned) })
    }

    @Test
    fun anAnswerAfterTheEndAndItsGraceIsExpired() = runBlocking {
        val p = Phone()
        val minute = Duration.ofMinutes(1)
        val id = p.hub.askConfirm(FakeConfirmKind.PLAIN, lifetime = minute)!!
        val r = p.request()
        val inTime = p.approve(r).answer
        clock += Duration.ofSeconds(70)
        assertEquals("decided in time, sent within the grace", ConfirmSendOutcome.Taken, p.send(inTime, r))
        assertEquals("approved", p.hub.confirmResult(id)!!.state)

        p.hub.askConfirm(FakeConfirmKind.PLAIN, lifetime = minute)
        val late = p.request()
        clock += Duration.ofSeconds(61)
        assertEquals(ConfirmSendOutcome.Expired, p.send(p.engine.unsigned(late, ConfirmDecision.DENIED), late))
    }

    @Test
    fun theSessionReadsAConfirmationWithTheCapabilityOfTheDeviceItNames() = runBlocking {
        val p = Phone()
        val a = p.hub.askConfirm(FakeConfirmKind.PLAIN)!!
        val b = p.hub.askConfirm(FakeConfirmKind.LOGIN)!!
        val pending = p.hub.pendingConfirms()
        assertEquals(listOf(b, a), pending.map { it.id })
        assertEquals("Mac (Paseo)", pending.first().receiver!!.name)
        val document = p.hub.confirmDocument(b, p.entry.deviceId)
        assertEquals(p.ref().cap, document.cap)
        assertNull(p.hub.confirmDocument(b, "someoneElsesDevice0001").cap)
        assertEquals(HubErrorCode.NotFound, refusal { p.hub.confirmDocument("ntf_none", p.entry.deviceId) })
        p.hub.denyConfirm(a)
        assertEquals("denied", p.hub.confirmResult(a)!!.state)
    }

    // Mint

    @Test
    fun anApprovedMintReturnsTheBundleAndTheReceiverGetsTheSameValues() = runBlocking {
        val p = Phone()
        val id = p.hub.askConfirm(FakeConfirmKind.SIGNUP)!!
        val r = p.request()
        assertEquals(listOf(MintFacts.Made("password", 20)), p.engine.mintFacts(r)!!.made)
        assertEquals(ConfirmSendOutcome.Taken, p.send(p.approve(r).answer, r))
        val result = p.hub.confirmResult(id)!!
        assertTrue(result.state == "approved" && result.signed)
        val binding = BundleBinding(p.hub.origin, "school", r.item.account, r.item.person, "add")
        val saved = p.provider.unlockOpener(p.record, "3").open(DeviceBundle.parse(result.bundle!!), binding)
        assertEquals("alice@example.com", saved.values["login"])
        assertEquals(20, saved.values["password"]!!.length)
        assertEquals(mapOf("site" to "https://example.com", "alias" to "example.com"), saved.bound)
        assertEquals(saved.values, result.envelope!!.values)
        assertEquals(saved.bound, result.envelope!!.bound)
    }

    @Test
    fun aBundleWhereNoneBelongsOrSealedToAnotherPhoneIsRefused() = runBlocking {
        val p = Phone()
        p.hub.askConfirm(FakeConfirmKind.SIGNUP)
        val r = p.request()
        val good = p.approve(r).answer
        fun with(bundle: String?, from: ConfirmAnswerBody = good) = ConfirmAnswerBody(
            from.cap, from.device, from.decision, from.reason, from.decidedAt, from.deviceKey, from.envelope, bundle, from.sig,
        )
        val other = Phone().record
        val binding = BundleBinding(p.hub.origin, "school", r.item.account, r.item.person, "add")
        val foreign = DeviceBundle.seal(mapOf("password" to "x"), emptyMap(), other.agreePublic, binding) {
            p.provider.signBundle(p.record, it)
        }
        for (answer in listOf(with(null), with(foreign), with(good.bundle, p.engine.unsigned(r, ConfirmDecision.DENIED)))) {
            assertEquals(HubErrorCode.Invalid, refusal { p.hub.answerConfirmation(r.ref, answer) })
        }
        assertEquals("open", p.hub.confirmResult(r.ref.id)!!.state)
    }

    @Test
    fun aRuleNoValueFitsIsRefusedWithoutAPrompt() = runBlocking {
        val p = Phone()
        val id = p.hub.askConfirm(FakeConfirmKind.SIGNUP_RULES)!!
        val r = p.request()
        assertNull(p.engine.mintFacts(r))
        p.send(p.engine.unsigned(r, ConfirmDecision.FAILED, ConfirmReason.RULES), r)
        val result = p.hub.confirmResult(id)!!
        assertTrue(result.state == "failed" && result.reason == "rules" && !result.signed && result.bundle == null)
    }
}
