package familyhub.hubkit.client

import familyhub.hubkit.testing.TestHub
import familyhub.hubkit.testing.TestHub.Companion.html
import familyhub.hubkit.testing.TestHub.Companion.json
import familyhub.hubkit.testing.TestHub.Companion.noContent
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.cancelAndJoin
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonPrimitive
import mockwebserver3.MockResponse
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.util.concurrent.TimeUnit

/**
 * `HubErrorTests` (`fh:ios/HubKit/Tests/HubKitTests/Client/HubErrorTests.swift`, family-hub v1.11.0): every answer
 * mapped as `HubTransport.swift:47-62` does, through a real request.
 */
class HubErrorMappingTest {
    private val hub = TestHub()

    @After
    fun close() = hub.close()

    private fun failing(answer: MockResponse, isOnline: () -> Boolean = { true }): HubError {
        hub.answer { answer }
        val c = hub.client(isOnline = isOnline)
        return hubError { c.me() }
    }

    @Test
    fun theHubsCodes() {
        listOf(
            Triple(401, "no_session", HubErrorCode.NoSession),
            Triple(403, "step_up_required", HubErrorCode.StepUpRequired),
            Triple(403, "forbidden", HubErrorCode.Forbidden),
            Triple(403, "access_ended", HubErrorCode.AccessEnded),
            Triple(403, "recovery_refused", HubErrorCode.Other("recovery_refused")),
            Triple(404, "not_found", HubErrorCode.NotFound),
            Triple(409, "conflict", HubErrorCode.Conflict),
            Triple(400, "invalid", HubErrorCode.Invalid),
            Triple(429, "rate_limited", HubErrorCode.RateLimited),
            Triple(502, "upstream", HubErrorCode.Upstream),
            Triple(500, "internal", HubErrorCode.Internal),
            Triple(418, "teapot", HubErrorCode.Other("teapot")),
        ).forEach { (status, wire, code) ->
            val e = failing(json(status, """{"error":"$wire","message":"words"}"""))
            assertEquals(wire, code, e.code)
            assertEquals(wire, status, e.status)
            assertEquals(wire, "words", e.message)
            assertEquals(wire, e.code.wire)
        }
    }

    @Test
    fun rateLimitedCarriesRetryAfter() {
        val body = """{"error":"rate_limited","message":"slow down"}"""
        val e = failing(json(429, body, "Retry-After" to "17"))
        assertEquals(HubErrorCode.RateLimited, e.code)
        assertEquals(17, e.retryAfter)
        assertEquals(9, failing(json(429, body, "Retry-After" to " 9 ")).retryAfter)
        // Nothing usable: no wait is said.
        for (value in listOf("0", "-3", "soon", "Wed, 21 Oct 2026 07:28:00 GMT", "1.5")) {
            assertNull(value, failing(json(429, body, "Retry-After" to value)).retryAfter)
        }
        assertNull(failing(json(429, body)).retryAfter)
    }

    @Test
    fun upstreamCarriesTheModuleAndTheReasonAndOtherKeys() {
        val e = failing(
            json(502, """{"error":"upstream","message":"a module is not installed","module":"weather","reason":"not_deployed","fields":["a"]}"""),
        )
        assertEquals(HubErrorCode.Upstream, e.code)
        assertEquals("weather", e.module)
        assertEquals("not_deployed", e.reason)
        assertEquals(JsonArray(listOf(JsonPrimitive("a"))), e.details["fields"])
        assertNull(e.details["error"])
        assertNull(e.details["message"])
    }

    @Test
    fun aJsonErrorWithoutACodeIsInternal() {
        for (body in listOf("{}", """{"error":""}""", """{"error":5}""", "[]", "not json")) {
            val e = failing(json(500, body))
            assertEquals(body, HubErrorCode.Internal, e.code)
            assertEquals(500, e.status)
        }
    }

    @Test
    fun aProxyPageIsUnreachable() {
        for (status in listOf(502, 503, 504, 520, 521, 522, 523, 524, 530, 500, 404, 401)) {
            val e = failing(html(status))
            assertEquals(HubErrorCode.Unreachable, e.code)
            assertEquals(status, e.status)
            assertTrue(e.isConnectivity)
        }
    }

    @Test
    fun aCaptivePortalsHtml200IsUnreachable() {
        assertEquals(HubErrorCode.Unreachable, failing(html(200, "<html>Sign in to the Wi-Fi</html>")).code)
    }

    @Test
    fun anAnswerWithoutJsonWhereJsonIsDueIsUnreachable() {
        assertEquals(HubErrorCode.Unreachable, failing(noContent()).code)
        val plain = MockResponse.Builder().code(200).setHeader("Content-Type", "text/plain").body(ME_JSON).build()
        assertEquals(HubErrorCode.Unreachable, failing(plain).code)
        val none = MockResponse.Builder().code(200).body(ME_JSON).build()
        assertEquals(HubErrorCode.Unreachable, failing(none).code)
    }

    /** A redirect is answered as it is, never followed, and is an unreachable hub, even with a JSON body. */
    @Test
    fun aRedirectIsNotFollowed() {
        for (status in listOf(301, 302, 303, 307, 308)) {
            hub.requests.clear()
            val page = MockResponse.Builder().code(status).setHeader("Location", "https://other.example.org/")
                .setHeader("Content-Type", "text/html").build()
            assertEquals(HubErrorCode.Unreachable, failing(page).code)
            val sameHub = MockResponse.Builder().code(status).setHeader("Location", "${hub.origin}/api/me")
                .setHeader("Content-Type", "application/json").body("""{"error":"no_session"}""").build()
            val e = failing(sameHub)
            assertEquals(HubErrorCode.Unreachable, e.code)
            assertEquals(status, e.status)
            assertEquals(2, hub.requests.size)
        }
    }

    @Test
    fun noNetworkIsOffline() {
        hub.close()
        val e = hubError { hub.client(isOnline = { false }).me() }
        assertEquals(HubErrorCode.Offline, e.code)
        assertTrue(e.isConnectivity)
    }

    @Test
    fun noAnswerIsUnreachable() {
        // Nobody listens.
        hub.close()
        assertEquals(HubErrorCode.Unreachable, hubError { hub.client().me() }.code)
        // An unknown host.
        val c = HubClient(HubOrigin.parse("https://hub.invalid.net")!!, "X-Family-Hub", testIdentity, InMemorySessionStore(), http = TestHub.client())
        assertEquals(HubErrorCode.Unreachable, hubError { c.me() }.code)
    }

    @Test
    fun aCertificateTheDeviceDoesNotTrustIsUnreachable() {
        // The default trust store does not have the test certificate.
        val c = HubClient(hub.origin, "X-Family-Hub", testIdentity, InMemorySessionStore(),
            http = okhttp3.OkHttpClient.Builder().dns { listOf(java.net.InetAddress.getLoopbackAddress()) }.build())
        assertEquals(HubErrorCode.Unreachable, hubError { c.me() }.code)
    }

    @Test
    fun aHubThatStopsAnsweringIsUnreachable() {
        val slow = MockResponse.Builder().code(200).setHeader("Content-Type", "application/json").body(ME_JSON)
            .headersDelay(5, TimeUnit.SECONDS).build()
        hub.answer { slow }
        val quick = hub.http.newBuilder().build()
        val c = HubClient(hub.origin, "X-Family-Hub", testIdentity, InMemorySessionStore(), http = quick)
        // The hardened client's own read timeout is 60 s; a call timeout of the base shows the mapping.
        val timed = HubClient(hub.origin, "X-Family-Hub", testIdentity, InMemorySessionStore(),
            http = quick.newBuilder().callTimeout(300, TimeUnit.MILLISECONDS).build())
        assertEquals(HubErrorCode.Unreachable, hubError { timed.me() }.code)
        assertEquals(60_000, c.http.readTimeoutMillis)
    }

    @Test
    fun aCancelledCallIsACancellationNotAnError() = runBlocking {
        val slow = MockResponse.Builder().code(200).setHeader("Content-Type", "application/json").body(ME_JSON)
            .headersDelay(5, TimeUnit.SECONDS).build()
        hub.answer { slow }
        val c = hub.client()
        var caught: Throwable? = null
        val call = launch {
            try {
                c.me()
            } catch (e: Throwable) {
                caught = e
                throw e
            }
        }
        // Wait until the request reached the hub, then cancel while it waits for the answer.
        while (hub.requests.isEmpty()) delay(10)
        call.cancelAndJoin()
        assertTrue("$caught", caught is CancellationException)
        assertTrue("$caught", caught !is HubError)
    }

    @Test
    fun aWrongShapeIsABadAnswer() {
        val e = failing(json(200, """{"person":{"id":1}}"""))
        assertEquals(HubErrorCode.BadAnswer, e.code)
        assertEquals(200, e.status)
        assertEquals(HubErrorCode.BadAnswer, failing(json(200, "not json")).code)
        assertEquals(HubErrorCode.BadAnswer, failing(json(200, ME_JSON.replace("true", "TRUE"))).code)
    }
}
