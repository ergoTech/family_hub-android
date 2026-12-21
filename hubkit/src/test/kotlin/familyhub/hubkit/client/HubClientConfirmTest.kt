package familyhub.hubkit.client

import familyhub.hubkit.testing.TestHub
import familyhub.hubkit.testing.TestHub.Companion.json
import familyhub.hubkit.testing.TestHub.Companion.noContent
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

/**
 * `POST /api/me/confirms/{id}` (`fh:docs/PUSH.md`, "Session routes", family-hub v1.16.0) against a hub on MockWebServer:
 * the two decisions, and the hub's refusals as their codes.
 */
class HubClientConfirmTest {
    private val hub = TestHub()

    @After
    fun close() = hub.close()

    private fun client() = hub.client(signedIn = true)

    @Test
    fun anAnswerIsAWriteWithTheDecisionAlone() = runBlocking {
        hub.enqueue(noContent())
        client().approveConfirm("ntf_k3v7q2m9x4b8c1d5")
        val r = hub.last
        assertEquals("POST", r.method)
        assertEquals("/api/me/confirms/ntf_k3v7q2m9x4b8c1d5", r.url.encodedPath)
        assertEquals("""{"decision":"approved"}""", r.body!!.utf8())
        assertEquals("1", r.headers["X-Family-Hub"])
        assertEquals("Session $tokenA", r.headers["Authorization"])

        hub.enqueue(noContent())
        client().denyConfirm("a/b")
        assertEquals("/api/me/confirms/a%2Fb", hub.last.url.encodedPath)
        assertEquals("""{"decision":"denied"}""", hub.last.body!!.utf8())
    }

    @Test
    fun theHubsRefusalsComeThroughAsTheirCodes() {
        for ((status, code, expected) in listOf(
            Triple(403, "device_required", HubErrorCode.DeviceRequired),
            Triple(403, "step_up_required", HubErrorCode.StepUpRequired),
            Triple(404, "not_found", HubErrorCode.NotFound),
            Triple(410, "expired", HubErrorCode.Expired),
        )) {
            hub.enqueue(json(status, """{"error":"$code","message":"no"}"""))
            val e = hubError { client().approveConfirm("ntf_1") }
            assertEquals(code, expected, e.code)
            assertEquals(status, e.status)
            assertNull(e.decidedState)
        }
    }

    @Test
    fun aDecidedOneSaysWhatItCameTo() {
        hub.enqueue(json(409, """{"error":"decided","message":"already","state":"denied"}"""))
        val e = hubError { client().approveConfirm("ntf_1") }
        assertEquals(HubErrorCode.Decided, e.code)
        assertEquals("denied", e.decidedState)

        for (body in listOf("""{"error":"decided"}""", """{"error":"decided","state":null}""", """{"error":"decided","state":{}}""")) {
            hub.enqueue(json(409, body))
            assertNull(body, hubError { client().denyConfirm("ntf_1") }.decidedState)
        }
    }
}
