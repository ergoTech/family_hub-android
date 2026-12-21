package familyhub.app.model

import familyhub.app.R
import familyhub.app.model.ConfirmSheetModel.Outcome
import familyhub.app.model.ConfirmSheetModel.Phase
import familyhub.fakehub.FakeHub
import familyhub.hubkit.auth.PasskeyError
import familyhub.hubkit.client.HubApi
import familyhub.hubkit.client.HubError
import familyhub.hubkit.client.HubErrorCode
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertSame
import org.junit.Assert.assertTrue
import org.junit.Test
import java.time.Duration
import java.time.Instant

/**
 * A confirmation's sheet on FakeHub, with the real app authenticator behind the step-up: the hub's answers of
 * `fh:docs/PUSH.md`, "Session routes" (family-hub v1.16.0), and what each leaves on the sheet and in the banner.
 */
class ConfirmSheetModelTest {
    private var app: FamilyApp? = null

    @After
    fun tearDown() {
        app?.close()
    }

    /** The hub's client: counts the answers sent, and fails the next one when told to. */
    private class Api(private val fake: FakeHub) : HubApi by fake {
        var approvals = 0
        var denials = 0

        /** The next answer reaches the hub and this is thrown in place of the hub's word. */
        var lost: Throwable? = null

        /** The next answer does not reach the hub. */
        var failure: Throwable? = null

        override suspend fun approveConfirm(id: String) {
            approvals++
            answer { fake.approveConfirm(id) }
        }

        override suspend fun denyConfirm(id: String) {
            denials++
            answer { fake.denyConfirm(id) }
        }

        private suspend fun answer(send: suspend () -> Unit) {
            failure?.let { failure = null; throw it }
            send()
            lost?.let { lost = null; throw it }
        }
    }

    private class Rig(val app: FamilyApp, val api: Api) {
        val fake get() = app.fake
        val confirms get() = app.hub.confirms

        /** The banner's newest request, opened by a tap. */
        suspend fun open(): ConfirmSheetModel {
            confirms.refresh()
            confirms.open(confirms.items.first())
            return confirms.sheet!!
        }
    }

    private fun rig(stepUpFresh: Boolean = false): Rig {
        lateinit var api: Api
        val made = FamilyApp.make(
            stepUpFresh = stepUpFresh,
            conditions = FakeHub.Conditions(confirm = true),
            client = { fake -> Api(fake).also { api = it } },
        )
        app = made
        return Rig(made, api)
    }

    // Approve

    @Test
    fun anApprovalAsksTheStepUpOnceAndIsStored() = runBlocking {
        val rig = rig()
        rig.fake.addConfirm("cf_1", "Log in?", moduleId = "vault", moduleName = "Vault")
        val sheet = rig.open()
        assertTrue(sheet.canApprove)

        sheet.approve()

        assertEquals(Phase.Done(Outcome.Approved), sheet.phase)
        assertEquals("approved", rig.fake.confirmState("cf_1"))
        val action = rig.app.hub.text(R.string.android_stepup_action_confirm, "Vault · vault")
        assertEquals(listOf(rig.app.hub.text(R.string.stepup_text, action)), rig.app.reasons)
        assertEquals("the banner lets it go at once", 0, rig.confirms.items.size)
        assertNotNull("the outcome stays until it is closed", rig.confirms.sheet)
    }

    @Test
    fun aCancelledStepUpLeavesTheRequestWaiting() = runBlocking {
        val rig = rig()
        rig.fake.addConfirm("cf_1", "Log in?")
        val sheet = rig.open()
        rig.app.env.verifier.failure = PasskeyError.CANCELLED

        sheet.approve()

        assertEquals(Phase.Ready, sheet.phase)
        assertNull(rig.fake.confirmState("cf_1"))
        assertEquals(1, rig.confirms.items.size)
        assertNull(rig.app.model.dialog)
    }

    @Test
    fun aSecondTapWhileThePromptIsOpenSendsNothing() = runBlocking {
        val rig = rig()
        rig.fake.addConfirm("cf_1", "Log in?")
        val sheet = rig.open()
        val hold = CompletableDeferred<Unit>()
        rig.app.env.verifier.hold = hold

        val first = async(Dispatchers.Unconfined) { sheet.approve() }
        assertEquals(Phase.Working, sheet.phase)
        sheet.approve()
        sheet.deny()
        hold.complete(Unit)
        first.await()

        assertEquals("the first call and its repeat after the step-up", 2, rig.api.approvals)
        assertEquals(0, rig.api.denials)
        assertEquals(Phase.Done(Outcome.Approved), sheet.phase)
    }

    // Deny

    @Test
    fun aDenialAsksNothing() = runBlocking {
        val rig = rig()
        rig.fake.addConfirm("cf_1", "Log in?")
        val sheet = rig.open()

        sheet.deny()

        assertEquals(Phase.Done(Outcome.Denied), sheet.phase)
        assertEquals("denied", rig.fake.confirmState("cf_1"))
        assertEquals(emptyList<String>(), rig.app.reasons)
        assertEquals(0, rig.confirms.items.size)
    }

    // The hub's refusals

    @Test
    fun anotherAnswerThatCameFirstIsShown() = runBlocking {
        val rig = rig(stepUpFresh = true)
        for ((i, state) in listOf("approved", "denied", "no_devices").withIndex()) {
            rig.fake.addConfirm("cf_$i", "Log in?")
            val sheet = rig.open()
            rig.fake.settleConfirm("cf_$i", state)

            if (i % 2 == 0) sheet.deny() else sheet.approve()

            assertEquals(Phase.Done(Outcome.Decided(state)), sheet.phase)
            assertEquals(0, rig.confirms.items.size)
            rig.confirms.closeSheet()
        }
    }

    @Test
    fun anExpiredOneSaysSo() = runBlocking {
        val rig = rig(stepUpFresh = true)
        rig.fake.addConfirm("cf_1", "Log in?")
        val sheet = rig.open()
        rig.fake.settleConfirm("cf_1", "expired")

        sheet.approve()

        assertEquals(Phase.Done(Outcome.Expired), sheet.phase)
        assertEquals(0, rig.confirms.items.size)
    }

    @Test
    fun aRequestTheHubNoLongerHasIsNotOpenAnyMore() = runBlocking {
        val rig = rig()
        rig.fake.addConfirm("cf_1", "Log in?")
        val sheet = rig.open()
        rig.api.failure = HubError(HubErrorCode.NotFound, 404)

        sheet.deny()

        assertEquals(Phase.Done(Outcome.Decided(null)), sheet.phase)
    }

    @Test
    fun deviceRequiredTakesApproveAwayAndLeavesDeny() = runBlocking {
        val rig = rig()
        // The list said the web app may approve it; the hub, asked again, says a device must.
        rig.fake.addConfirm("cf_1", "Log in?")
        val sheet = rig.open()
        rig.api.failure = HubError(HubErrorCode.DeviceRequired, 403)

        sheet.approve()

        assertEquals(Phase.Ready, sheet.phase)
        assertFalse(sheet.canApprove)
        assertEquals("no prompt for an approval the hub does not take", emptyList<String>(), rig.app.reasons)
        assertEquals("still open", 1, rig.confirms.items.size)

        sheet.approve()
        assertEquals(1, rig.api.approvals)
        sheet.deny()
        assertEquals(Phase.Done(Outcome.Denied), sheet.phase)
    }

    @Test
    fun aRequestForADeviceABundleOrAPairingCanOnlyBeDenied() = runBlocking {
        val rig = rig(stepUpFresh = true)
        rig.fake.addConfirm("cf_device", "Log in?", requires = "device")
        rig.fake.addConfirm("cf_bundle", "Hand it over?", requires = "device", receiver = "Mac (Paseo)" to "YWKM KTLR HZN7 PWC2")
        // Whatever `web` says, a device is a device, and the other way round.
        rig.fake.addConfirm("cf_odd", "Log in?", requires = "device", web = true)
        rig.fake.addConfirm("cf_any", "Log in?", requires = "any", web = false)
        rig.confirms.refresh()

        for (request in rig.confirms.items) {
            rig.confirms.open(request)
            val sheet = rig.confirms.sheet!!
            assertFalse(request.id, sheet.canApprove)
            sheet.approve()
            assertEquals(Phase.Ready, sheet.phase)
            sheet.deny()
            assertEquals("denied", rig.fake.confirmState(request.id))
            rig.confirms.closeSheet()
        }
        assertEquals(0, rig.api.approvals)
    }

    // No word from the hub

    @Test
    fun anAnswerTheHubDidNotTakeCanBeGivenAgain() = runBlocking {
        val rig = rig(stepUpFresh = true)
        rig.fake.addConfirm("cf_1", "Log in?")
        val sheet = rig.open()
        rig.api.failure = HubError.unreachable()

        sheet.approve()
        assertEquals(Phase.NotSent, sheet.phase)
        assertEquals(1, rig.confirms.items.size)

        sheet.tryAgain()
        assertEquals("nothing goes out by itself", 1, rig.api.approvals)
        assertEquals(Phase.Ready, sheet.phase)
        sheet.approve()
        assertEquals(Phase.Done(Outcome.Approved), sheet.phase)
    }

    /** The hub took the answer and its word got lost: the next try must not say that somebody else approved. */
    @Test
    fun anAnswerWhoseWordWasLostIsStillThisPersons() = runBlocking {
        val rig = rig(stepUpFresh = true)
        rig.fake.addConfirm("cf_1", "Log in?")
        val sheet = rig.open()
        rig.api.lost = HubError.unreachable()

        sheet.approve()
        sheet.tryAgain()
        sheet.approve()

        assertEquals(Phase.Done(Outcome.Approved), sheet.phase)
    }

    @Test
    fun aLostApprovalIsShownAsApprovedEvenWhenThePersonThenDenies() = runBlocking {
        val rig = rig(stepUpFresh = true)
        rig.fake.addConfirm("cf_1", "Log in?")
        val sheet = rig.open()
        rig.api.lost = HubError.unreachable()

        sheet.approve()
        sheet.tryAgain()
        sheet.deny()

        assertEquals("approved is what it came to", Phase.Done(Outcome.Approved), sheet.phase)
    }

    /** An approval and then a denial went out, both without a word: whichever the hub took is this person's. */
    @Test
    fun ofTwoLostAnswersTheOneTheHubTookIsThisPersons() = runBlocking {
        val rig = rig(stepUpFresh = true)
        rig.fake.addConfirm("cf_1", "Log in?")
        val sheet = rig.open()
        rig.api.lost = HubError.unreachable()
        sheet.approve()
        sheet.tryAgain()
        rig.api.failure = HubError.unreachable()
        sheet.deny()
        sheet.tryAgain()

        sheet.deny()

        assertEquals(Phase.Done(Outcome.Approved), sheet.phase)
    }

    /** The hub refused the answer in its own words, so an approval found later is not this one. */
    @Test
    fun anAnswerTheHubRefusedIsNotTakenForAnotherDevicesAnswer() = runBlocking {
        val rig = rig(stepUpFresh = true)
        rig.fake.addConfirm("cf_1", "Log in?")
        val sheet = rig.open()
        rig.api.failure = HubError(HubErrorCode.RateLimited, 429)
        sheet.approve()
        assertEquals(Phase.NotSent, sheet.phase)
        rig.fake.settleConfirm("cf_1", "approved")

        sheet.tryAgain()
        sheet.approve()

        assertEquals(Phase.Done(Outcome.Decided("approved")), sheet.phase)
    }

    // The countdown

    private fun counting(rig: Rig, clock: () -> Instant, settled: MutableList<String> = mutableListOf()) = runBlocking {
        rig.confirms.refresh()
        ConfirmSheetModel(rig.confirms.items.first(), rig.app.hub, clock) { settled += it }
    }

    @Test
    fun theCountdownRoundsUpAndEndsTheRequestAtZero() = runBlocking {
        val rig = rig()
        rig.fake.addConfirm("cf_1", "Log in?", expiresIn = Duration.ofMinutes(2))
        rig.confirms.refresh()
        val end = rig.confirms.items.first().expires!!
        var clock = end.minusMillis(90_001)
        val settled = mutableListOf<String>()
        val sheet = counting(rig, { clock }, settled)
        assertEquals(91L, sheet.secondsLeft)

        clock = end.minusMillis(1)
        sheet.tick()
        assertEquals(1L, sheet.secondsLeft)
        assertEquals(Phase.Ready, sheet.phase)

        clock = end
        sheet.tick()
        assertEquals(0L, sheet.secondsLeft)
        assertEquals(Phase.Done(Outcome.Expired), sheet.phase)
        assertEquals(listOf("cf_1"), settled)
    }

    @Test
    fun aTapAfterTheEndSendsNothing() = runBlocking {
        val rig = rig(stepUpFresh = true)
        rig.fake.addConfirm("cf_1", "Log in?")
        rig.confirms.refresh()
        var clock = Instant.now()
        val sheet = counting(rig, { clock })
        clock = clock.plus(Duration.ofHours(1))

        sheet.approve()

        assertEquals(Phase.Done(Outcome.Expired), sheet.phase)
        assertEquals(0, rig.api.approvals)
    }

    /** The hub may have taken the answer whose word was lost: the end of the countdown does not call it expired. */
    @Test
    fun theEndAfterALostAnswerIsNotCalledExpired() = runBlocking {
        val rig = rig(stepUpFresh = true)
        rig.fake.addConfirm("cf_1", "Log in?")
        var clock = Instant.now()
        val sheet = counting(rig, { clock })
        rig.api.lost = HubError.unreachable()
        sheet.approve()
        clock = clock.plus(Duration.ofHours(1))

        sheet.tick()
        assertEquals("still says that there was no answer", Phase.NotSent, sheet.phase)
        sheet.tryAgain()
        assertEquals("no longer open, and no word of how", Phase.Done(Outcome.Decided(null)), sheet.phase)
    }

    /** The end passes while the prompt is open: the hub judges the answer, and a cancelled prompt ends the request. */
    @Test
    fun theEndDuringThePromptWaitsForThePrompt() = runBlocking {
        val rig = rig()
        rig.fake.addConfirm("cf_1", "Log in?")
        var clock = Instant.now()
        val sheet = counting(rig, { clock })
        val hold = CompletableDeferred<Unit>()
        rig.app.env.verifier.hold = hold
        rig.app.env.verifier.failure = PasskeyError.CANCELLED

        val run = async(Dispatchers.Unconfined) { sheet.approve() }
        clock = clock.plus(Duration.ofHours(1))
        sheet.tick()
        assertEquals(Phase.Working, sheet.phase)
        hold.complete(Unit)
        run.await()

        assertEquals(Phase.Done(Outcome.Expired), sheet.phase)
    }

    // The sheet and the banner

    @Test
    fun oneSheetAtATimeAndAClosedOneLeavesItsRequestOpen() = runBlocking {
        val rig = rig()
        rig.fake.addConfirm("cf_1", "First")
        val sheet = rig.open()
        rig.fake.addConfirm("cf_2", "Second")
        rig.confirms.refresh()
        rig.confirms.open(rig.confirms.items.first())
        assertSame("the one on screen stays", sheet, rig.confirms.sheet)

        rig.confirms.closeSheet()
        assertNull(rig.confirms.sheet)
        assertEquals(1, rig.confirms.closedCount)
        assertEquals(listOf("cf_2", "cf_1"), rig.confirms.items.map { it.id })

        rig.confirms.closeSheet()
        assertEquals("no sheet was open", 1, rig.confirms.closedCount)
    }

    /** A read that left before the answer brings the old list: the banner does not come back with it. */
    @Test
    fun aListReadBeforeTheAnswerDoesNotBringTheRequestBack() = runBlocking {
        var gate: CompletableDeferred<Unit>? = null
        val made = FamilyApp.make(conditions = FakeHub.Conditions(confirm = true), client = { fake ->
            object : HubApi by fake {
                override suspend fun pendingConfirms() = fake.pendingConfirms().also { gate?.await() }
            }
        }).also { app = it }
        made.fake.addConfirm("cf_1", "Log in?")
        val confirms = made.hub.confirms
        confirms.refresh()
        confirms.open(confirms.items.first())
        gate = CompletableDeferred()

        val read = async(Dispatchers.Unconfined) { confirms.refresh() }
        confirms.sheet!!.deny()
        gate.complete(Unit)
        read.await()

        assertEquals(0, confirms.items.size)
    }
}
