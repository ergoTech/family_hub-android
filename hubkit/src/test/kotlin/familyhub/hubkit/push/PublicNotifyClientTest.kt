package familyhub.hubkit.push

import familyhub.hubkit.client.HubError
import familyhub.hubkit.client.HubErrorCode
import familyhub.hubkit.client.HubJson
import familyhub.hubkit.client.HubOrigin
import familyhub.hubkit.client.hubError
import familyhub.hubkit.client.testIdentity
import familyhub.hubkit.testing.TestHub
import familyhub.hubkit.testing.TestHub.Companion.html
import familyhub.hubkit.testing.TestHub.Companion.json
import familyhub.hubkit.testing.TestHub.Companion.noContent
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.runBlocking
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import mockwebserver3.RecordedRequest
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.time.Duration
import java.time.Instant

/**
 * The public notify API and the call retry: the cases of `PublicNotifyClientTests.swift`
 * (`fh:ios/HubKit/Tests/HubKitTests/Push`, family-hub v1.11.0), over [TestHub]'s real TLS.
 */
class PublicNotifyClientTest {
    private val hub = TestHub()
    private val client = PublicNotifyClient(testIdentity, hub.http)

    @After
    fun close() = hub.close()

    private fun entry(origin: HubOrigin = hub.origin, secret: String? = SECRET) =
        PushDeviceEntry(DEVICE, origin, ByteArray(32), secret)

    private fun call(origin: HubOrigin = hub.origin, id: String = CALL_ID, exp: Instant = T0.plusSeconds(45)) =
        PushCall(origin, id, DEVICE, CAP, T0, exp)

    private fun RecordedRequest.bodyText(): String = body?.utf8() ?: ""

    /** The headers every public request has, and none it must not. */
    private fun assertPublic(r: RecordedRequest, method: String, path: String) {
        assertEquals(method, r.method)
        assertEquals(path, r.url.encodedPath)
        assertEquals("hub.example.org", r.url.host)
        assertEquals("FamilyHub/1.0.0 (Pixel 9; Android 16)", r.headers["User-Agent"])
        assertEquals("application/json", r.headers["Accept"])
        assertNull(r.headers["X-Family-Hub"])
        assertNull(r.headers["Cookie"])
        assertNull(r.headers["Origin"])
    }

    @Test
    fun theClientKeepsNothingAndTimesOutAfterFiveSeconds() {
        val http = client.http
        assertEquals(5_000, http.connectTimeoutMillis)
        assertEquals(5_000, http.readTimeoutMillis)
        assertEquals(5_000, http.writeTimeoutMillis)
        assertEquals(5_000, http.callTimeoutMillis)
        assertNull(http.cache)
        assertFalse(http.followRedirects)
        assertFalse(http.followSslRedirects)
        assertEquals(okhttp3.CookieJar.NO_COOKIES, http.cookieJar)
    }

    // The device's own updates

    @Test
    fun aTokenUpdateCarriesTheDevicesSecretAndOnlyTheGivenTokens() = runBlocking {
        hub.answer { noContent() }
        client.updateTokens(entry(), voipToken = "ab01", alertToken = null)
        val r = hub.last
        assertPublic(r, "POST", "/api/notify/public/v1/devices/$DEVICE/tokens")
        assertEquals("Device $SECRET", r.headers["Authorization"])
        assertTrue(r.headers["Content-Type"].orEmpty().startsWith("application/json"))
        assertEquals("""{"voip_token":"ab01"}""", r.bodyText())

        client.updateTokens(entry(), voipToken = null, alertToken = "")
        assertEquals("""{"alert_token":""}""", hub.last.bodyText())

        client.updateTokens(entry(), voipToken = "cd", alertToken = "ef")
        assertEquals("""{"alert_token":"ef","voip_token":"cd"}""", hub.last.bodyText())
    }

    @Test
    fun anAndroidPhonesNewTokenGoesAloneWithTheSecret() = runBlocking {
        hub.answer { noContent() }
        client.updateFcmToken(entry(), "fQ1:APA91b-token_0001")
        assertPublic(hub.last, "POST", "/api/notify/public/v1/devices/$DEVICE/tokens")
        assertEquals("Device $SECRET", hub.last.headers["Authorization"])
        assertEquals("""{"fcm_token":"fQ1:APA91b-token_0001"}""", hub.last.bodyText())
    }

    @Test
    fun theSelfDeleteCarriesTheSecret() = runBlocking {
        hub.answer { noContent() }
        client.deleteDevice(entry())
        val r = hub.last
        assertPublic(r, "DELETE", "/api/notify/public/v1/devices/$DEVICE")
        assertEquals("Device $SECRET", r.headers["Authorization"])
        assertEquals("", r.bodyText())
    }

    @Test
    fun anEntryWithoutASecretSendsNothing() {
        hub.answer { noContent() }
        assertEquals(HubErrorCode.Invalid, hubError { client.deleteDevice(entry(secret = null)) }.code)
        assertEquals(HubErrorCode.Invalid, hubError { client.updateTokens(entry(secret = ""), "ab", null) }.code)
        assertTrue(hub.requests.isEmpty())
    }

    @Test
    fun anUnknownDeviceOrWrongSecretIsNotFound() {
        hub.answer { json(404, """{"error":"not_found"}""") }
        val e = hubError { client.updateTokens(entry(), voipToken = "ab", alertToken = null) }
        assertEquals(HubErrorCode.NotFound, e.code)
        assertEquals(404, e.status)
    }

    // Calls

    @Test
    fun theCallsStateIsAskedWithTheCapability() = runBlocking {
        hub.answer { json(200, """{"state":"answered","device":"Apple Watch"}""") }
        val state = client.callState(call())
        assertEquals(CallState(CallPhase.Answered, "Apple Watch"), state)
        assertFalse(state.isRinging)
        val r = hub.last
        assertPublic(r, "GET", "/api/notify/public/v1/calls/$CALL_ID")
        assertEquals("cap=$CAP", r.url.encodedQuery)
        assertNull(r.headers["Authorization"])
    }

    @Test
    fun everyStateReads() = runBlocking {
        val cases = listOf(
            "ringing" to CallPhase.Ringing,
            "answered" to CallPhase.Answered,
            "declined" to CallPhase.Declined,
            "missed" to CallPhase.Missed,
            "ended" to CallPhase.Other("ended"),
        )
        for ((wire, phase) in cases) {
            hub.answer { json(200, """{"state":"$wire"}""") }
            val state = client.callState(call())
            assertEquals(wire, phase, state.state)
            assertEquals(wire, phase == CallPhase.Ringing, state.isRinging)
            assertEquals(wire, phase.wire)
            assertNull(state.device)
        }
    }

    @Test
    fun aStateThatIsNotJsonOrOfAnotherShapeFails() {
        hub.answer { r -> if ("ntf_a" in r.url.encodedPath) html(200) else json(200, """{"status":1}""") }
        val notJson = hubError { client.callState(call(id = "ntf_a")) }
        assertEquals(HubErrorCode.Unreachable, notJson.code)
        assertEquals(200, notJson.status)
        assertEquals(HubErrorCode.BadAnswer, hubError { client.callState(call()) }.code)
        // A state that is not a string is another shape too.
        hub.answer { json(200, """{"state":1}""") }
        assertEquals(HubErrorCode.BadAnswer, hubError { client.callState(call()) }.code)
    }

    @Test
    fun answerAndDeclineSendTheCapabilityAndTheDevice() = runBlocking {
        hub.answer { noContent() }
        val expected = JsonObject(mapOf("cap" to JsonPrimitive(CAP), "device" to JsonPrimitive(DEVICE)))
        client.answer(call())
        val a = hub.last
        assertPublic(a, "POST", "/api/notify/public/v1/calls/$CALL_ID/answer")
        assertNull(a.headers["Authorization"])
        assertEquals(expected, HubJson.parse(a.bodyText()))

        client.decline(call())
        val d = hub.last
        assertPublic(d, "POST", "/api/notify/public/v1/calls/$CALL_ID/decline")
        assertEquals(expected, HubJson.parse(d.bodyText()))
    }

    @Test
    fun aCallGoesToTheHubOfItsDeviceEntryNotToThePayloadsText() {
        // A call is made by the opener only after `api` matched the entry's hub; its base is the entry's origin.
        val origin = HubOrigin.parse("https://hub.example.com:8443")!!
        assertEquals("https://hub.example.com:8443/api/notify/public/v1", call(origin).api)
        val r = client.request("GET", origin, "calls/x")
        assertEquals("https://hub.example.com:8443/api/notify/public/v1/calls/x", r.url.toString())
    }

    @Test
    fun anIdIsOneSegmentAndCannotMoveTheRequest() = runBlocking {
        hub.answer { json(200, """{"state":"ringing"}""") }
        client.callState(call(id = "ntf/../x?y"))
        assertEquals("/api/notify/public/v1/calls/ntf%2F..%2Fx%3Fy", hub.last.url.encodedPath)
        assertEquals("cap=$CAP", hub.last.url.encodedQuery)
        assertEquals(HubErrorCode.Invalid, hubError { client.callState(call(id = "..")) }.code)
        assertEquals(1, hub.requests.size)
    }

    // The retry

    /** A clock that the retry's sleep moves forward, recording every wait in seconds. */
    private class TestClock(start: Instant) {
        var now: Instant = start
            private set
        val slept = mutableListOf<Long>()

        val retry = CallRetry(now = { now }, sleep = { d ->
            slept += d.seconds
            now = now.plus(d)
        })
    }

    /** An attempt that fails with [errors] in order, then succeeds; counts its tries. */
    private class Script(errors: List<Throwable>) {
        private val left = ArrayDeque(errors)
        var tries = 0
            private set

        fun attempt(): String {
            tries++
            left.removeFirstOrNull()?.let { throw it }
            return "ok"
        }
    }

    private fun status(s: Int, retryAfter: Int? = null) = HubError(
        if (s == 429) HubErrorCode.RateLimited else HubErrorCode.Internal, s, "", retryAfter = retryAfter,
    )

    @Test
    fun itRetriesWithDoublingWaitsUntilItSucceeds() = runBlocking {
        val clock = TestClock(T0)
        val script = Script(
            listOf(status(503), HubError.offline(), HubError.unreachable(message = "timed out"), status(408), status(500)),
        )
        assertEquals("ok", clock.retry.run(T0.plusSeconds(60)) { script.attempt() })
        assertEquals(6, script.tries)
        assertEquals(listOf(1L, 2L, 4L, 8L, 16L), clock.slept)
    }

    @Test
    fun retryAfterIsHonouredUpToSixtySeconds() = runBlocking {
        val clock = TestClock(T0)
        val script = Script(listOf(status(429, retryAfter = 7), status(429, retryAfter = 600), status(502)))
        clock.retry.run(T0.plusSeconds(300)) { script.attempt() }
        // The doubling goes on under Retry-After.
        assertEquals(listOf(7L, 60L, 4L), clock.slept)
    }

    @Test
    fun itStopsAtTheDeadlineWithTheLastError() {
        val clock = TestClock(T0)
        val script = Script(List(100) { status(503) })
        // A call that rang 45 s: the deadline is exp + 15 s.
        val theCall = call(exp = T0.plusSeconds(45))
        val e = hubError { clock.retry.run(theCall.answerDeadline) { script.attempt() } }
        assertEquals(503, e.status)
        // 1 + 2 + 4 + 8 + 16 = 31 s; the next wait (32 s) would end after 60 s.
        assertEquals(listOf(1L, 2L, 4L, 8L, 16L), clock.slept)
        assertEquals(6, script.tries)
        assertFalse(clock.now.isAfter(theCall.answerDeadline))
    }

    @Test
    fun aWaitThatEndsExactlyAtTheDeadlineIsStillTaken() = runBlocking {
        val clock = TestClock(T0)
        val script = Script(listOf(status(503), status(503)))
        // 1 s, then 2 s: the second wait ends at the deadline itself.
        assertEquals("ok", clock.retry.run(T0.plusSeconds(3)) { script.attempt() })
        assertEquals(listOf(1L, 2L), clock.slept)
    }

    @Test
    fun aRefusalIsNotRetried() {
        for (s in listOf(400, 401, 403, 404, 409, 410, 422)) {
            val clock = TestClock(T0)
            val script = Script(listOf(HubError(HubErrorCode.NotFound, s, "")))
            assertEquals(s, hubError { clock.retry.run(T0.plusSeconds(60)) { script.attempt() } }.status)
            assertEquals("$s", 1, script.tries)
            assertTrue("$s", clock.slept.isEmpty())
        }
    }

    @Test
    fun otherErrorsAreNotRetried() {
        assertFalse(CallRetry.isRetryable(CancellationException("cancelled")))
        // HubKit maps transport errors to HubError first.
        assertFalse(CallRetry.isRetryable(java.io.IOException("timed out")))
        assertFalse(CallRetry.isRetryable(HubError.badAnswer(200, "shape")))
        assertFalse(CallRetry.isRetryable(HubError.unreachable(200, "the hub answered without JSON")))
        assertTrue(CallRetry.isRetryable(HubError.unreachable(502, "a proxy's page")))
        assertTrue(CallRetry.isRetryable(HubError.offline()))
        assertTrue(CallRetry.isRetryable(HubError.unreachable()))
    }

    @Test
    fun anErrorThatIsNotAHubErrorIsThrownAtOnce() {
        val clock = TestClock(T0)
        val script = Script(listOf(IllegalStateException("broken")))
        val thrown = runCatching { runBlocking { clock.retry.run(T0.plusSeconds(60)) { script.attempt() } } }
        assertTrue(thrown.exceptionOrNull() is IllegalStateException)
        assertEquals(1, script.tries)
        assertTrue(clock.slept.isEmpty())
    }

    @Test
    fun theRetryWorksOverTheRealClient() = runBlocking {
        val counter = Script(listOf(status(503), status(503)))
        hub.answer {
            if (runCatching { counter.attempt() }.isSuccess) {
                noContent()
            } else {
                json(503, """{"error":"internal","message":"busy"}""")
            }
        }
        val clock = TestClock(T0)
        val theCall = call()
        clock.retry.run(theCall.answerDeadline) { client.answer(theCall) }
        assertEquals(3, hub.requests.size)
        assertEquals(listOf(1L, 2L), clock.slept)
    }

    @Test
    fun theDefaultSleepWaitsTheGivenTime() = runBlocking {
        // The default clock and sleep: one retry of a second.
        val script = Script(listOf(status(503)))
        val started = System.nanoTime()
        assertEquals("ok", CallRetry().run(Instant.now().plusSeconds(10)) { script.attempt() })
        assertTrue(Duration.ofNanos(System.nanoTime() - started) >= Duration.ofMillis(950))
    }

    private companion object {
        const val SECRET = "SSSSSSSSSSSSSSSSSSSSSSSSSSSSSSSSSSSSSSSSSSS"
        const val CAP = "CCCCCCCCCCCCCCCCCCCCCCCCCCCCCCCCCCCCCCCCCCC"
        const val DEVICE = "dAlice-Pixel-0000001"
        const val CALL_ID = "ntf_k3v7q2m9x4b8c1d5"
        val T0: Instant = Instant.ofEpochSecond(1_765_357_200)
    }
}
