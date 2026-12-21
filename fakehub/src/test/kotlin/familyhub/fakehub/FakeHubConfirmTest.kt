package familyhub.fakehub

import familyhub.hubkit.client.HubError
import familyhub.hubkit.client.HubErrorCode
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test
import java.time.Duration
import java.time.Instant

/**
 * How FakeHub takes a session's answer to a confirmation: the rules of `decideOnWeb`
 * (`fh:internal/notify/confirms.go`, family-hub v1.16.0) and their order.
 */
class FakeHubConfirmTest {
    private var clock = Instant.parse("2026-12-21T12:00:00Z")

    private fun hub(stepUpFresh: Boolean = true, confirm: Boolean = true) =
        FakeHub(conditions = FakeHub.Conditions(confirm = confirm), now = { clock }, stepUpFresh = stepUpFresh)

    private fun error(block: suspend () -> Unit): HubError = runBlocking {
        try {
            block()
        } catch (e: HubError) {
            return@runBlocking e
        }
        throw AssertionError("no HubError")
    }

    @Test
    fun anApprovalNeedsAStepUpAndClosesTheRequest() = runBlocking {
        val hub = hub(stepUpFresh = false)
        hub.addConfirm("cf_1", "Log in?")

        assertEquals(HubErrorCode.StepUpRequired, error { hub.approveConfirm("cf_1") }.code)
        assertNull("still open", hub.confirmState("cf_1"))

        hub.grantStepUp()
        hub.approveConfirm("cf_1")
        assertEquals("approved", hub.confirmState("cf_1"))
        assertEquals(emptyList<String>(), hub.pendingConfirms().map { it.id })
    }

    @Test
    fun aDenialNeedsNoStepUpWhoeverMayApprove() = runBlocking {
        val hub = hub(stepUpFresh = false)
        hub.addConfirm("cf_any", "Log in?")
        hub.addConfirm("cf_device", "Hand it over?", requires = "device")

        hub.denyConfirm("cf_any")
        hub.denyConfirm("cf_device")

        assertEquals(listOf("denied", "denied"), listOf("cf_any", "cf_device").map(hub::confirmState))
    }

    @Test
    fun aDeviceIsAskedForBeforeTheStepUp() {
        val hub = hub(stepUpFresh = false)
        hub.addConfirm("cf_1", "Hand it over?", requires = "device")

        val e = error { hub.approveConfirm("cf_1") }

        assertEquals(HubErrorCode.DeviceRequired, e.code)
        assertEquals(403, e.status)
    }

    @Test
    fun aDecidedOneAnswersItsStateToEveryLaterAnswer() {
        val hub = hub()
        hub.addConfirm("cf_1", "Log in?")
        hub.settleConfirm("cf_1", "denied")

        for (e in listOf(error { hub.approveConfirm("cf_1") }, error { hub.denyConfirm("cf_1") })) {
            assertEquals(409, e.status)
            assertEquals("denied", e.decidedState)
        }
        hub.settleConfirm("cf_1", "expired")
        assertEquals(410, error { hub.denyConfirm("cf_1") }.status)
    }

    @Test
    fun noAnswerIsTakenFromItsEndOn() {
        val hub = hub()
        hub.addConfirm("cf_1", "Log in?", expiresIn = Duration.ofMinutes(2))
        clock += Duration.ofMinutes(2)
        assertEquals(HubErrorCode.Expired, error { hub.approveConfirm("cf_1") }.code)
        clock += Duration.ofMinutes(1)
        assertEquals(HubErrorCode.Expired, error { hub.denyConfirm("cf_1") }.code)
    }

    @Test
    fun anUnknownOneAnotherPersonsOrAnOlderHubsIsNotFound() {
        val hub = hub()
        hub.addConfirm("cf_bob", "Log in?", person = "per_bob")
        assertEquals(404, error { hub.approveConfirm("cf_none") }.status)
        assertEquals(404, error { hub.denyConfirm("cf_bob") }.status)

        val old = hub(confirm = false)
        old.addConfirm("cf_1", "Log in?")
        assertEquals(404, error { old.denyConfirm("cf_1") }.status)
    }
}
