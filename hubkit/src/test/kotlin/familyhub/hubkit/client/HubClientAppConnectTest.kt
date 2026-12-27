package familyhub.hubkit.client

import familyhub.hubkit.auth.KeyAttestation
import familyhub.hubkit.testing.TestHub
import familyhub.hubkit.testing.TestHub.Companion.json
import kotlinx.coroutines.runBlocking
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Test
import java.time.Instant

/**
 * `POST /api/auth/app-connect/token` (`gk:docs/NATIVE.md` v0.13.0, "App connect"; the `HubClient` cases of
 * `fh:ios/HubKit/Tests/HubKitTests/AppConnect/AppConnectFlowTests.swift`, family-hub `8b0179f`).
 */
class HubClientAppConnectTest {
    private val hub = TestHub()
    private val code = "A".repeat(43)
    private val verifier = "dBjftJeZ4CVP-mB92K27uhbUJU1p1r_wW1gFWFOEjXk"
    private val answer = """{"token":"${"T".repeat(43)}","expires_at":"2026-12-09T10:10:00Z"}"""

    @After
    fun close() = hub.close()

    @Test
    fun theExchangePostsCodeAndVerifierWithNativeHeadersAndNoOrigin() = runBlocking {
        hub.enqueue(json(200, answer))
        val grant = hub.client().exchangeAppConnect(code, verifier)

        assertEquals("T".repeat(43), grant.token)
        assertEquals(Instant.parse("2026-12-09T10:10:00Z"), grant.expiresAt)
        val r = hub.last
        assertEquals("POST", r.method)
        assertEquals("/api/auth/app-connect/token", r.url.encodedPath)
        assertEquals("1", r.headers["X-Family-Hub"])
        assertEquals("FamilyHub/1.0.0 (Pixel 9; Android 16)", r.headers["User-Agent"])
        for (name in listOf("Authorization", "Origin", "Cookie", "Sec-Fetch-Site", "Sec-Fetch-Mode")) assertNull(name, r.headers[name])
        val expected = JsonObject(mapOf("code" to JsonPrimitive(code), "verifier" to JsonPrimitive(verifier)))
        assertEquals(expected, HubJson.parse(r.body!!.toByteArray()))
    }

    /** Exactly the four keys of the contract: an Android body carries neither `key_id` nor `attestation`. */
    @Test
    fun theAttestationGoesWithTheCodeAsTheAndroidFormat() = runBlocking {
        hub.enqueue(json(200, answer))
        hub.client().exchangeAppConnect(code, verifier, KeyAttestation(listOf(byteArrayOf(-1, -2, -1), byteArrayOf(-5))))

        val expected = """{"attestation_format":"android-key","certificate_chain":["__7_","-w"],"code":"$code","verifier":"$verifier"}"""
        assertEquals(HubJson.parse(expected.encodeToByteArray()), HubJson.parse(hub.last.body!!.toByteArray()))
    }

    @Test
    fun aHeldSessionIsNotSentWithTheExchange() = runBlocking {
        hub.enqueue(json(200, answer))
        val client = hub.client(signedIn = true)
        assertNotNull(client.currentSession())
        client.exchangeAppConnect(code, verifier)
        assertNull(hub.last.headers["Authorization"])
    }

    @Test
    fun theExchangeMapsTheErrors() {
        fun error(status: Int, wire: String, vararg headers: Pair<String, String>): HubError {
            hub.enqueue(json(status, """{"error":"$wire","message":"no"}""", *headers))
            return hubError { hub.client().exchangeAppConnect(code, verifier) }
        }
        assertEquals(HubErrorCode.NotFound, error(404, "not_found").code)
        assertEquals(HubErrorCode.AttestationInvalid, error(400, "attestation_invalid").code)
        val limited = error(429, "rate_limited", "Retry-After" to "9")
        assertEquals(HubErrorCode.RateLimited, limited.code)
        assertEquals(9, limited.retryAfter)
    }

    @Test
    fun aBadAnswerIsABadAnswer() {
        hub.enqueue(json(200, """{"nope":1}"""))
        assertEquals(HubErrorCode.BadAnswer, hubError { hub.client().exchangeAppConnect(code, verifier) }.code)
    }
}
