package familyhub.app.model

import familyhub.app.model.ConfirmSheetModel.DenyOnly
import familyhub.app.model.ConfirmSheetModel.Outcome
import familyhub.app.model.ConfirmSheetModel.Phase
import familyhub.app.model.ConfirmSheetModel.Problem
import familyhub.app.model.ConfirmSheetModel.TrustWarning
import familyhub.fakehub.FakeConfirmKind
import familyhub.fakehub.FakeHub
import familyhub.hubkit.client.HubError
import familyhub.hubkit.client.HubErrorCode
import familyhub.hubkit.client.HubOrigin
import familyhub.hubkit.confirm.ConfirmAnswerBody
import familyhub.hubkit.confirm.ConfirmFormat
import familyhub.hubkit.confirm.ConfirmReason
import familyhub.hubkit.confirm.DeviceKeyError
import familyhub.hubkit.confirm.InMemoryReceiverPinStore
import familyhub.hubkit.confirm.ReceiverPin
import familyhub.hubkit.confirm.ReceiverPinException
import familyhub.hubkit.confirm.ReceiverPinStore
import familyhub.hubkit.confirm.ReceiverStatus
import familyhub.hubkit.push.PushConfirmRef
import familyhub.hubkit.push.PushPublicApi
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * A confirmation decided with this phone's keys: the cases of
 * `fh:ios/FamilyHubTests/Confirm/ConfirmSheetModelTests.swift` (family-hub v1.23.0). An approval with values for a receiver
 * takes two prompts here, as an Android key signs once a prompt; iOS takes one.
 */
class ConfirmWithKeysTest {
    private var app: ConfirmPhone? = null

    @After
    fun close() {
        app?.close()
    }

    private fun phone(
        keys: Boolean = true,
        pins: ReceiverPinStore = InMemoryReceiverPinStore(),
        public: (FakeHub) -> PushPublicApi = { it },
    ) = ConfirmPhone(keys, pins, public = public).also { app = it }

    // Keys

    @Test
    fun turningConfirmationsOnRegistersProvenKeysWithTheDevice() = runBlocking {
        val app = phone(keys = false)
        assertNull(app.record())
        assertNull("no device can confirm yet", app.fake.askConfirm(FakeConfirmKind.PLAIN))
        app.turnOn()
        val record = app.record()!!
        fun onHub() = runBlocking { app.fake.notifySettings() }.devices.first { it.id == record.deviceId }.keys!!
        assertEquals(record.signFingerprint, onHub().sign)
        assertEquals(ConfirmFormat.fingerprint(record.agreePublic), onHub().agree)

        app.turnOn()
        assertNotEquals("new keys replace them", record.signFingerprint, onHub().sign)
        assertEquals(app.record()!!.signFingerprint, onHub().sign)
    }

    // Approving

    @Test
    fun aNewReceiverIsTrustedInAStepOfItsOwnThenTheValuesReachIt() = runBlocking {
        val app = phone()
        val sheet = app.ask(FakeConfirmKind.LOGIN)
        assertEquals(Phase.Ready, sheet.phase)
        assertTrue(sheet.canApprove && sheet.isApprovable)
        assertEquals(4, sheet.facts!!.code.length)
        assertEquals("site", sheet.checked!!.expected.first().first)
        assertTrue("${sheet.status}", sheet.status is ReceiverStatus.New)

        sheet.approve()
        assertEquals(Phase.Trusting, sheet.phase)
        assertEquals(emptyList<ReceiverPin>(), sheet.trusted)
        assertNull("the module's first receiver: no warning", sheet.trustWarning)
        assertEquals("no prompt before the trust step", 0, app.prompts.size)

        sheet.trust()
        assertEquals(Phase.Done(Outcome.Sent("Mac (Paseo)")), sheet.phase)
        assertEquals("one prompt for the envelope, one for the decision", 2, app.prompts.size)
        assertTrue("the second says that it is the same approval", app.prompts[0] != app.prompts[1])
        val result = app.result(sheet)
        assertEquals("approved", result.state)
        assertTrue(result.signed)
        assertEquals("alice@example.com", result.envelope!!.values["login"])
        assertEquals("correct horse battery staple", result.envelope!!.values["password"])
        assertEquals(listOf("rcv_mac_1"), app.pins.pins(app.origin).map { it.receiver })

        // The next request of that receiver goes straight to the prompt.
        val next = app.ask(FakeConfirmKind.LOGIN)
        assertTrue("${next.status}", next.status is ReceiverStatus.Pinned)
        next.approve()
        assertEquals(Phase.Done(Outcome.Sent("Mac (Paseo)")), next.phase)
    }

    /** The first prompt sealed the values, and the person left the second one: nothing went out and nobody is trusted. */
    @Test
    fun aSecondPromptThatIsCancelledSendsNothing() = runBlocking {
        val app = phone()
        val sheet = app.ask(FakeConfirmKind.LOGIN)
        sheet.approve()
        val hold = CompletableDeferred<Unit>()
        app.software.hold = hold
        val run = async(Dispatchers.Unconfined) { sheet.trust() }
        assertEquals(1, app.prompts.size)
        val second = CompletableDeferred<Unit>()
        app.software.hold = second
        hold.complete(Unit)
        assertEquals(2, app.prompts.size)
        app.software.failure = DeviceKeyError.CANCELLED
        second.complete(Unit)
        run.await()

        assertEquals("back to the trust step", Phase.Trusting, sheet.phase)
        assertEquals("open", app.result(sheet).state)
        assertEquals(emptyList<ReceiverPin>(), app.pins.pins(app.origin))

        app.software.failure = null
        app.software.hold = null
        sheet.trust()
        assertEquals(Phase.Done(Outcome.Sent("Mac (Paseo)")), sheet.phase)
    }

    // A mint

    @Test
    fun aMintShowsWhatItSavesThenItsBundleAndValuesGoOut() = runBlocking {
        val app = phone()
        val sheet = app.ask(FakeConfirmKind.SIGNUP)
        assertEquals(Phase.Ready, sheet.phase)
        val facts = sheet.mintFacts!!
        assertEquals(listOf("site", "alias", "login"), facts.given.map { it.key })
        assertTrue(facts.given.first().isWebsite)
        assertEquals("alice@example.com", facts.given.last().value)
        assertEquals(listOf("password" to 20), facts.made.map { it.key to it.length })
        sheet.approve()
        assertEquals(Phase.Trusting, sheet.phase)
        sheet.trust()
        assertEquals(Phase.Done(Outcome.Sent("Mac (Paseo)")), sheet.phase)
        assertEquals(2, app.prompts.size)
        val result = app.result(sheet)
        assertTrue(result.state == "approved" && result.signed && result.bundle != null)
        assertEquals("alice@example.com", result.envelope!!.values["login"])
        assertEquals(20, result.envelope!!.values["password"]!!.length)
        assertEquals(listOf("rcv_mac_1"), app.pins.pins(app.origin).map { it.receiver })
    }

    @Test
    fun aMintThisPhoneCannotMakeIsRefusedBeforeThePrompt() = runBlocking {
        val app = phone()
        val sheet = app.ask(FakeConfirmKind.SIGNUP_RULES)
        assertNull(sheet.mintFacts)
        assertEquals(Phase.Done(Outcome.Refused(ConfirmReason.RULES)), sheet.phase)
        val result = app.result(sheet)
        assertTrue(result.state == "failed" && result.reason == "rules" && !result.signed)
        assertEquals(0, app.prompts.size)
    }

    @Test
    fun notTrustingANewReceiverDeniesItUntrusted() = runBlocking {
        val app = phone()
        val sheet = app.ask(FakeConfirmKind.LOGIN)
        sheet.approve()
        sheet.distrust()
        assertEquals(Phase.Done(Outcome.Denied), sheet.phase)
        val result = app.result(sheet)
        assertTrue(result.state == "denied" && result.reason == "untrusted" && !result.signed)
        assertEquals(emptyList<ReceiverPin>(), app.pins.pins(app.origin))
    }

    @Test
    fun denyingSendsAnUnsignedDenialWithoutAPrompt() = runBlocking {
        val app = phone()
        val sheet = app.ask(FakeConfirmKind.PLAIN)
        sheet.deny()
        assertEquals(Phase.Done(Outcome.Denied), sheet.phase)
        assertEquals("denied", app.result(sheet).state)
        assertEquals(0, app.prompts.size)
    }

    @Test
    fun aRequestWithoutAReceiverTakesOnePrompt() = runBlocking {
        val app = phone()
        val sheet = app.ask(FakeConfirmKind.PLAIN)
        sheet.approve()
        assertEquals(Phase.Done(Outcome.Approved), sheet.phase)
        assertTrue(app.result(sheet).signed)
        assertEquals(1, app.prompts.size)
    }

    @Test
    fun anExpiredRequestCannotBeApprovedAndSendsNothing() = runBlocking {
        val app = phone()
        val sheet = app.ask(FakeConfirmKind.PLAIN)
        assertEquals(120L, sheet.secondsLeft)
        app.clock = app.clock.plusSeconds(121)
        sheet.tick()
        assertEquals(Phase.Done(Outcome.Expired), sheet.phase)
        sheet.approve()
        assertEquals(Phase.Done(Outcome.Expired), sheet.phase)
        assertEquals("expired", app.result(sheet).state)
        assertEquals(0, app.prompts.size)
    }

    /** The person answers the prompt after the end: nothing is signed for the hub to refuse. */
    @Test
    fun theEndWhileThePromptIsUpSendsNothing() = runBlocking {
        val app = phone()
        val sheet = app.ask(FakeConfirmKind.PLAIN)
        val hold = CompletableDeferred<Unit>()
        app.software.hold = hold
        val run = async(Dispatchers.Unconfined) { sheet.approve() }
        assertEquals(Phase.Working, sheet.phase)
        app.clock = app.clock.plusSeconds(121)
        hold.complete(Unit)
        run.await()
        assertEquals(Phase.Done(Outcome.Expired), sheet.phase)
        assertEquals("expired", app.result(sheet).state)
    }

    @Test
    fun anExpectTheSavedDataDoesNotHoldIsRefusedSigned() = runBlocking {
        val app = phone()
        val sheet = app.ask(FakeConfirmKind.MISMATCH)
        sheet.approve()
        sheet.trust()
        assertEquals(Phase.Done(Outcome.Refused(ConfirmReason.MISMATCH)), sheet.phase)
        val result = app.result(sheet)
        assertTrue(result.state == "failed" && result.reason == "mismatch" && result.signed)
        assertNull(result.envelope)
    }

    @Test
    fun aReceiverWhoseTrustedKeyChangedIsRefusedAtOnce() = runBlocking {
        val app = phone()
        val pin = app.pin("rcv_mac_1", "Mac")
        val sheet = app.ask(FakeConfirmKind.LOGIN)
        assertTrue("${sheet.status}", sheet.status is ReceiverStatus.Changed)
        assertEquals(Phase.Done(Outcome.Refused(ConfirmReason.RECEIVER_CHANGED)), sheet.phase)
        val result = app.result(sheet)
        assertTrue(result.state == "failed" && result.reason == "receiver_changed" && result.envelope == null)
        assertEquals("refused without a prompt", 0, app.prompts.size)
        assertEquals("the pin stays the person's", listOf(pin), app.pins.pins(app.origin))
    }

    /**
     * A bundle sealed to this phone's public agree key by someone else (the fake module here, a lying hub in life), with the
     * right binding and a signature of its own: refused at once, nothing is opened or trusted, and the person is warned.
     */
    @Test
    fun aBundleThisPhoneDidNotSignIsRefusedAtOnceAndThePersonWarned() = runBlocking {
        val app = phone()
        val sheet = app.ask(FakeConfirmKind.FORGED)
        assertEquals(Phase.Done(Outcome.Forged), sheet.phase)
        val result = app.result(sheet)
        assertTrue(result.state == "failed" && result.reason == "open" && result.envelope == null)
        assertEquals("refused without a prompt", 0, app.prompts.size)
        assertEquals("its receiver was not trusted", emptyList<ReceiverPin>(), app.pins.pins(app.origin))

        val own = app.ask(FakeConfirmKind.LOGIN)
        own.approve()
        own.trust()
        assertEquals(Phase.Done(Outcome.Sent("Mac (Paseo)")), own.phase)
    }

    // Shown values

    @Test
    fun showOpensTheValuesOnThisScreenAndForgetsThem() = runBlocking {
        val app = phone()
        val sheet = app.ask(FakeConfirmKind.SHOW)
        assertEquals(15, sheet.checked!!.showSeconds)
        app.phone.labels.keep(mapOf("login" to "Login"), app.origin, "school", "add")
        val run = async(Dispatchers.Unconfined) { sheet.approve() }
        assertEquals(Phase.Showing(app.clock.plusSeconds(15)), sheet.phase)
        assertEquals(
            listOf("alice@example.com", "correct horse battery staple", "example.com", "https://login.example.com"),
            sheet.shown.map { it.value },
        )
        assertFalse("no value in a log", sheet.shown.toString().contains("horse"))
        val result = app.result(sheet)
        assertTrue("nothing but the decision", result.state == "approved" && result.envelope == null && result.bundle == null)
        sheet.hideShown()
        assertEquals(emptyList<ConfirmSheetModel.Shown>(), sheet.shown)
        assertEquals(Phase.Done(Outcome.Shown), sheet.phase)
        run.cancel()
    }

    @Test
    fun theShownValuesHideByThemselves() = runBlocking {
        val app = phone()
        app.fake.askConfirm(FakeConfirmKind.SHOW)
        val time = CompletableDeferred<Unit>()
        val sheet = ConfirmSheetModel(null, app.hub, { app.clock }, app.phone, app.push(), wait = { time.await() }) {}
        sheet.load()
        val run = async(Dispatchers.Unconfined) { sheet.approve() }
        assertEquals(4, sheet.shown.size)
        time.complete(Unit)
        run.await()
        assertEquals(Phase.Done(Outcome.Shown), sheet.phase)
        assertEquals(emptyList<ConfirmSheetModel.Shown>(), sheet.shown)
    }

    @Test
    fun closingTheSheetForgetsTheShownValues() = runBlocking {
        val app = phone()
        val sheet = app.ask(FakeConfirmKind.SHOW)
        val run = async(Dispatchers.Unconfined) { sheet.approve() }
        assertEquals(4, sheet.shown.size)
        app.confirms.closeSheet()
        assertEquals(emptyList<ConfirmSheetModel.Shown>(), sheet.shown)
        run.cancel()
    }

    /** The app went away while the answer was on its way: whoever comes back to it is shown nothing. */
    @Test
    fun valuesThatComeWhileTheAppIsAwayAreNotShown() = runBlocking {
        var away: () -> Unit = {}
        val app = phone(public = { fake ->
            object : PushPublicApi by fake {
                override suspend fun answerConfirmation(ref: PushConfirmRef, answer: ConfirmAnswerBody) =
                    fake.answerConfirmation(ref, answer).also { away() }
            }
        })
        val sheet = app.ask(FakeConfirmKind.SHOW)
        away = { sheet.leaveFront() }
        sheet.approve()
        assertEquals(Phase.Done(Outcome.Shown), sheet.phase)
        assertEquals(emptyList<ConfirmSheetModel.Shown>(), sheet.shown)
        assertEquals("approved", app.result(sheet).state)

        // A prompt or a call that covered the app for a moment, before the answer went out, takes nothing away.
        val next = app.ask(FakeConfirmKind.SHOW)
        away = {
            next.leaveFront()
            next.enterFront()
        }
        val run = async(Dispatchers.Unconfined) { next.approve() }
        assertEquals(4, next.shown.size)
        run.cancel()
    }

    // The prompt

    @Test
    fun aCancelledPromptLeavesTheRequestOpen() = runBlocking {
        val app = phone()
        val sheet = app.ask(FakeConfirmKind.PLAIN)
        app.software.failure = DeviceKeyError.CANCELLED
        sheet.approve()
        assertEquals(Phase.Ready, sheet.phase)
        assertEquals("open", app.result(sheet).state)
        app.software.failure = null
        sheet.approve()
        assertEquals(Phase.Done(Outcome.Approved), sheet.phase)
    }

    /** What the session may approve does not wait for keys that work no more. */
    @Test
    fun aListedRequestOpenToTheSessionNeedsNoLostKeys() = runBlocking {
        val app = phone()
        app.software.lost += app.record()!!.alias
        val id = app.fake.askConfirm(FakeConfirmKind.PLAIN)!!
        app.confirms.refresh()
        val listed = app.confirms.items.first { it.id == id }
        fun sheet(approvable: Boolean) =
            ConfirmSheetModel(
                listed.copy(web = approvable, requires = if (approvable) "any" else "device"), app.hub, { app.clock }, app.phone,
            ) {}
        val open = sheet(approvable = true)
        open.load()
        assertEquals(Phase.Ready, open.phase)
        assertTrue("through the session", open.checked == null && open.canApprove)

        val device = sheet(approvable = false)
        device.load()
        assertTrue("only keys approve it", device.checked != null)
    }

    /** The same by its push: the list says that the session may approve it. One it may not still says that the keys are gone. */
    @Test
    fun aTappedPushWithLostKeysGoesThroughTheSessionWhenItMay() = runBlocking {
        val app = phone()
        val device = app.record()!!.deviceId
        app.software.lost += app.record()!!.alias
        app.fake.addConfirm("cf_any", "Log in?")
        app.confirms.openNotified(PushConfirmRef(app.origin, "cf_any", device, "cap", "school", null))
        val open = app.confirms.sheet!!
        assertEquals(Phase.Ready, open.phase)
        assertTrue("through the session", open.checked == null && open.canApprove)
        app.confirms.closeSheet()

        val sheet = app.ask(FakeConfirmKind.PLAIN)
        assertTrue("only keys approve it", sheet.checked != null)
        sheet.approve()
        assertEquals(Phase.Failed(Problem.KEYS_GONE), sheet.phase)
        app.confirms.closeSheet()

        val context = app.confirms.answerContext("school")
        val named = app.fake.askConfirm(FakeConfirmKind.PLAIN)!!
        assertFalse("left to the banner", app.confirms.openAnswered(named, context))
        app.software.lost.clear()
        assertTrue(app.confirms.openAnswered(named, context))
    }

    /** A new fingerprint was enrolled: the sheet says that the keys are gone, and does not throw them away by itself. */
    @Test
    fun keysThatWorkNoMoreAreSaid() = runBlocking {
        val app = phone()
        val record = app.record()!!
        val sheet = app.ask(FakeConfirmKind.PLAIN)
        app.software.lost += record.alias
        sheet.approve()
        assertEquals(Phase.Failed(Problem.KEYS_GONE), sheet.phase)
        assertEquals("open", app.result(sheet).state)
        assertEquals("the settings offer to make new ones", record, app.record())
    }

    @Test
    fun anotherDeviceDecidingFirstIsShown() = runBlocking {
        val app = phone()
        val sheet = app.ask(FakeConfirmKind.PLAIN)
        app.fake.denyConfirm(sheet.id)
        sheet.approve()
        assertEquals(Phase.Done(Outcome.Decided("denied")), sheet.phase)
    }

    @Test
    fun aPhoneWithoutKeysCanOnlyDeny() = runBlocking {
        val app = phone()
        app.fake.askConfirm(FakeConfirmKind.PLAIN)
        val ref = app.push()
        // The keys are gone from this phone, and the hub does not know it.
        app.phone.forget(app.origin, tellHub = false)
        val sheet = app.tap(ref)
        assertEquals(Phase.Ready, sheet.phase)
        assertFalse(sheet.canApprove)
        assertEquals(DenyOnly.NO_KEYS, sheet.denyOnly)
        sheet.approve()
        assertEquals(Phase.Ready, sheet.phase)
        sheet.deny()
        assertEquals("denied", app.fake.confirmState(ref.id))
    }

    @Test
    fun aSettledRequestOpensAsSettled() = runBlocking {
        val app = phone()
        val id = app.fake.askConfirm(FakeConfirmKind.PLAIN)!!
        app.fake.denyConfirm(id)
        assertEquals(Phase.Done(Outcome.Decided("denied")), app.tap().phase)
    }

    // The network

    /** The hub's public routes, failing on demand. */
    private class Flaky(private val fake: FakeHub) : PushPublicApi by fake {
        var reads: HubError? = null
        var answers: HubError? = null
        var sent = 0

        override suspend fun confirmation(ref: PushConfirmRef) = reads?.let { throw it } ?: fake.confirmation(ref)

        override suspend fun answerConfirmation(ref: PushConfirmRef, answer: ConfirmAnswerBody) {
            sent++
            answers?.let { throw it }
            fake.answerConfirmation(ref, answer)
        }
    }

    @Test
    fun aDocumentThatDoesNotLoadIsReadAgain() = runBlocking {
        lateinit var api: Flaky
        val app = phone { Flaky(it).also { made -> api = made } }
        api.reads = HubError.unreachable()
        val sheet = app.ask(FakeConfirmKind.PLAIN)
        assertEquals(Phase.Failed(Problem.LOAD), sheet.phase)
        assertFalse("another request may take its place", sheet.isDeciding)
        api.reads = null
        sheet.load()
        assertEquals(Phase.Ready, sheet.phase)
    }

    @Test
    fun anAnswerTheHubRefusesIsSaid() = runBlocking {
        lateinit var api: Flaky
        val app = phone { Flaky(it).also { made -> api = made } }
        val sheet = app.ask(FakeConfirmKind.PLAIN)
        api.answers = HubError(HubErrorCode.Invalid, 400)
        sheet.approve()
        assertEquals(Phase.Failed(Problem.SEND), sheet.phase)
        assertEquals("a refusal is not repeated", 1, api.sent)
    }

    // The banner

    @Test
    fun theBannerListsWhatWaitsAndOpensItWithThisPhonesCapability() = runBlocking {
        val app = phone()
        val id = app.fake.askConfirm(FakeConfirmKind.LOGIN)!!
        app.confirms.refresh()
        assertEquals(listOf(id), app.confirms.items.map { it.id })
        app.confirms.open(app.confirms.items.first())
        val sheet = app.confirms.sheet!!
        assertEquals(Phase.Ready, sheet.phase)
        assertTrue(sheet.canApprove && sheet.checked != null)
        sheet.deny()
        assertEquals(Phase.Done(Outcome.Denied), sheet.phase)
        assertEquals(0, app.confirms.items.size)
        app.confirms.closeSheet()

        // Not sent to this phone: a bundle for a receiver, whose device the hub does not name.
        app.fake.addConfirm("cf_other", "Hand it over?", requires = "device", receiver = "Mac" to "YWKM KTLR HZN7 PWC2")
        app.confirms.refresh()
        app.confirms.open(app.confirms.items.first())
        val only = app.confirms.sheet!!
        assertFalse(only.canApprove)
        assertEquals(DenyOnly.OTHER_DEVICE, only.denyOnly)
        only.deny()
        assertEquals(Phase.Done(Outcome.Denied), only.phase)
        assertEquals("denied", app.fake.confirmState("cf_other"))
    }

    @Test
    fun aTappedPushDoesNotTakeThePlaceOfARequestBeingDecided() = runBlocking {
        val app = phone()
        val sheet = app.ask(FakeConfirmKind.PLAIN)
        app.fake.askConfirm(FakeConfirmKind.PLAIN)
        val second = app.push()
        app.confirms.openNotified(second)
        assertEquals(sheet, app.confirms.sheet)
        sheet.deny()
        app.confirms.openNotified(second)
        assertEquals("a decided one gives way", second.id, app.confirms.sheet!!.id)
    }

    // Trust warnings

    @Test
    fun aNewReceiverNamedLikeATrustedOneIsWarnedAbout() = runBlocking {
        val app = phone()
        val twin = app.pin("rcv_mac_0", "mac (paseo) ")
        app.pin("rcv_x", "Mac (Paseo)", module = "notes")
        val sheet = app.ask(FakeConfirmKind.LOGIN)
        sheet.approve()
        assertEquals(Phase.Trusting, sheet.phase)
        assertEquals("this module's receivers only", listOf(twin), sheet.trusted)
        assertEquals(TrustWarning.SameName(twin), sheet.trustWarning)
        sheet.distrust()
        assertEquals(Phase.Done(Outcome.Denied), sheet.phase)
        assertEquals("untrusted", app.result(sheet).reason)
    }

    @Test
    fun aModuleGettingAnotherReceiverWhileOneIsTrustedIsWarnedAbout() = runBlocking {
        val app = phone()
        app.pin("rcv_b", "Bella's Mac")
        val sheet = app.ask(FakeConfirmKind.LOGIN)
        sheet.approve()
        assertEquals(TrustWarning.Another, sheet.trustWarning)
        sheet.trust()
        assertEquals("the person may still trust it", Phase.Done(Outcome.Sent("Mac (Paseo)")), sheet.phase)
    }

    @Test
    fun namesAPersonReadsAsOneAreTheSame() {
        fun same(a: String, b: String) = ConfirmSheetModel.sameName(a, b)
        assertTrue(same("Mac (Paseo)", " mac (paseo)"))
        assertTrue(same("Café", "cafe"))
        assertTrue("full-width", same("Ｍac", "Mac"))
        // The joiners a name may hold are not seen, wherever they stand.
        for (joiner in listOf("\u200D", "\u200C")) {
            assertTrue(same("macbook$joiner-pro", "macbook-pro"))
            assertTrue(same("macbook-pro$joiner", "macbook-pro"))
            assertTrue(same("macbook-pro $joiner", "macbook-pro"))
            assertTrue(same("macbook-pro-${joiner}2", "macbook-pro"))
        }
        assertFalse(same("Mac (Paseo)", "Mac (Work)"))
        // A number a service adds to a name that is taken.
        assertTrue(same("macbook-pro", "macbook-pro-2"))
        assertTrue(same("MacBook-Pro-3", "macbook-pro-12"))
        assertFalse(same("macbook-pro", "macbook"))
        assertFalse(same("mac-mini", "mac"))
        assertFalse("a name that is only a number stays itself", same("-2", "-3"))
    }

    // This phone failing on its own

    /** Pins whose reads or saves fail on demand. */
    private class FlakyPins(private val inner: InMemoryReceiverPinStore = InMemoryReceiverPinStore()) : ReceiverPinStore by inner {
        var failReads = false
        var failSaves = false

        override fun pin(origin: HubOrigin, module: String, receiver: String): ReceiverPin? {
            if (failReads) throw ReceiverPinException()
            return inner.pin(origin, module, receiver)
        }

        override fun pins(origin: HubOrigin): List<ReceiverPin> {
            if (failReads) throw ReceiverPinException()
            return inner.pins(origin)
        }

        override fun save(pin: ReceiverPin) {
            if (failSaves) throw ReceiverPinException()
            inner.save(pin)
        }
    }

    @Test
    fun aPinThatCannotBeSavedKeepsTheKeysAndSendsNothing() = runBlocking {
        val pins = FlakyPins()
        val app = phone(pins = pins)
        val record = app.record()
        val sheet = app.ask(FakeConfirmKind.LOGIN)
        sheet.approve()
        pins.failSaves = true
        sheet.trust()
        assertEquals(Phase.Failed(Problem.DEVICE), sheet.phase)
        assertEquals("the keys stay", record, app.record())
        assertEquals("nothing was sent", "open", app.result(sheet).state)
        assertEquals("nothing was trusted", emptyList<ReceiverPin>(), pins.pins(app.origin))

        pins.failSaves = false
        sheet.tryAgain()
        assertEquals(Phase.Ready, sheet.phase)
        sheet.approve()
        sheet.trust()
        assertEquals(Phase.Done(Outcome.Sent("Mac (Paseo)")), sheet.phase)
    }

    @Test
    fun aPinThatCannotBeReadIsNeverTakenForANewReceiver() = runBlocking {
        val pins = FlakyPins()
        val app = phone(pins = pins)
        pins.failReads = true
        val sheet = app.ask(FakeConfirmKind.LOGIN)
        assertEquals(ReceiverStatus.Unknown, sheet.status)
        sheet.approve()
        assertEquals(Phase.Failed(Problem.DEVICE), sheet.phase)
        assertEquals("no prompt, nothing sent", 0, app.prompts.size)
        assertEquals("open", app.result(sheet).state)

        pins.failReads = false
        sheet.tryAgain()
        sheet.approve()
        assertTrue("${sheet.status}", sheet.status is ReceiverStatus.New)
        assertEquals(Phase.Trusting, sheet.phase)
    }

    /** «Trusted receivers» in the settings: listed with their service, and asked about again once forgotten. */
    @Test
    fun aForgottenReceiverIsAskedAboutAgain() = runBlocking {
        val app = phone()
        app.pin("rcv_mac_1", "Mac (Paseo)", identity = ConfirmFormat.encode(app.fake.receiverIdentity()))
        val page = ConfirmKeysModel(app.hub, app.phone)
        page.show(app.fake.notifySettings().devices)
        val pin = page.receivers.single()
        assertNotEquals("the service's name", "school", page.moduleName(pin.module))
        assertTrue(app.ask(FakeConfirmKind.LOGIN).status is ReceiverStatus.Pinned)

        page.forget(pin).join()
        assertEquals(emptyList<ReceiverPin>(), page.receivers)
        assertTrue(app.ask(FakeConfirmKind.LOGIN).status is ReceiverStatus.New)
    }
}
