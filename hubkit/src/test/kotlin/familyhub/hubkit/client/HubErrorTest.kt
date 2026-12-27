package familyhub.hubkit.client

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class HubErrorTest {
    @Test
    fun theHubsCodesAreRead() {
        assertEquals(HubErrorCode.NoSession, HubErrorCode.fromWire("no_session"))
        assertEquals(HubErrorCode.StepUpRequired, HubErrorCode.fromWire("step_up_required"))
        assertEquals(HubErrorCode.Upstream, HubErrorCode.fromWire("upstream"))
    }

    @Test
    fun aCodeOfANewerContractIsKeptAsIs() {
        val code = HubErrorCode.fromWire("something_new")
        assertEquals(HubErrorCode.Other("something_new"), code)
        assertEquals("something_new", code.wire)
    }

    @Test
    fun everyKnownCodeRoundTrips() {
        listOf(
            HubErrorCode.NoSession, HubErrorCode.StepUpRequired, HubErrorCode.Forbidden, HubErrorCode.AccessEnded,
            HubErrorCode.NotFound, HubErrorCode.Conflict, HubErrorCode.Invalid, HubErrorCode.RateLimited,
            HubErrorCode.Upstream, HubErrorCode.Internal, HubErrorCode.Unreachable, HubErrorCode.Offline,
            HubErrorCode.BadAnswer, HubErrorCode.AttestationInvalid,
        ).forEach { assertEquals(it, HubErrorCode.fromWire(it.wire)) }
    }

    @Test
    fun onlyOfflineAndUnreachableAreConnectivity() {
        assertTrue(HubError.offline().isConnectivity)
        assertTrue(HubError.unreachable().isConnectivity)
        assertFalse(HubError(HubErrorCode.NoSession, 401).isConnectivity)
        assertFalse(HubError(HubErrorCode.Upstream, 502).isConnectivity)
    }
}
