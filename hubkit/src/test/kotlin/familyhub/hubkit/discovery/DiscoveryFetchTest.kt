package familyhub.hubkit.discovery

import familyhub.hubkit.client.HubClient
import familyhub.hubkit.client.HubError
import familyhub.hubkit.client.HubErrorCode
import familyhub.hubkit.client.HubOrigin
import familyhub.hubkit.client.InMemorySessionStore
import familyhub.hubkit.client.testIdentity
import familyhub.hubkit.testing.TestHub
import familyhub.hubkit.testing.TestHub.Companion.html
import familyhub.hubkit.testing.TestHub.Companion.json
import kotlinx.coroutines.runBlocking
import mockwebserver3.MockResponse
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Assert.fail
import org.junit.Test

/**
 * The network step of discovery: the cases of `fh:ios/HubKit/Tests/HubKitTests/Discovery/DiscoveryTests.swift`
 * (family-hub v1.11.0) that send a request (`theFetch`, `aFetchThatGetsNoAnswerThrows`,
 * `checkAndAClientFromTheDocument`), which T1.2 left for the client, against a hub on MockWebServer over TLS.
 */
class DiscoveryFetchTest {
    private val hub = TestHub()

    @After
    fun close() = hub.close()

    private fun fetch(answer: MockResponse, isOnline: () -> Boolean = { true }): DiscoveryFetch = runBlocking {
        hub.answer { answer }
        Discovery.fetch(hub.origin, testIdentity, hub.http, isOnline)
    }

    private fun fails(answer: MockResponse? = null, isOnline: () -> Boolean = { true }): HubError = try {
        if (answer == null) {
            runBlocking { Discovery.fetch(hub.origin, testIdentity, hub.http, isOnline) }
        } else {
            fetch(answer, isOnline)
        }
        fail("no HubError")
        error("unreachable")
    } catch (e: HubError) {
        e
    }

    @Test
    fun theFetch() {
        val f = fetch(json(200, DiscoveryTest.NATIVE))
        assertEquals(DiscoveryFetch.Document(Discovery.parse(DiscoveryTest.NATIVE)!!), f)
        val r = hub.last
        assertEquals("${hub.origin}/.well-known/family-hub", r.url.toString())
        assertEquals("GET", r.method)
        assertNull(r.headers["Authorization"])
        assertNull(r.headers["X-Family-Hub"])
        assertNull(r.headers["Origin"])
        assertNull(r.headers["Cookie"])
        assertEquals(testIdentity.userAgent, r.headers["User-Agent"])
        assertEquals("application/json", r.headers["Accept"])
    }

    @Test
    fun a404IsMissingWhateverItsBody() {
        assertEquals(DiscoveryFetch.Missing, fetch(json(404, """{"error":"not_found","message":"not found"}""")))
        val plain = MockResponse.Builder().code(404).setHeader("Content-Type", "text/plain").body("404 page not found").build()
        assertEquals(DiscoveryFetch.Missing, fetch(plain))
        assertEquals(DiscoveryFetch.Missing, fetch(html(404)))
    }

    @Test
    fun a2xxThatIsNotADocumentIsNotAHub() {
        assertEquals(DiscoveryFetch.NotAHub, fetch(html(200, "<html>a blog</html>")))
        assertEquals(DiscoveryFetch.NotAHub, fetch(json(200, """{"name":"Something else"}""")))
        assertEquals(DiscoveryFetch.NotAHub, fetch(json(200, "not json")))
        // The content type decides first: a document served as text is not a hub's answer.
        val text = MockResponse.Builder().code(200).setHeader("Content-Type", "text/plain").body(DiscoveryTest.NATIVE).build()
        assertEquals(DiscoveryFetch.NotAHub, fetch(text))
        val utf8 = MockResponse.Builder().code(200).setHeader("Content-Type", "application/json; charset=utf-8")
            .body(DiscoveryTest.NATIVE).build()
        assertTrue(fetch(utf8) is DiscoveryFetch.Document)
    }

    @Test
    fun aFetchThatGetsNoAnswerThrows() {
        val bad = fails(html(502))
        assertEquals(HubErrorCode.Unreachable, bad.code)
        assertEquals(502, bad.status)
        assertEquals("the hub answered 502 without JSON", bad.message)

        val refused = fails(json(500, """{"error":"internal","message":"x"}"""))
        assertEquals(HubErrorCode.Internal, refused.code)

        val redirect = fails(
            MockResponse.Builder().code(302).setHeader("Location", "https://other.example.org/.well-known/family-hub").build(),
        )
        assertEquals(HubErrorCode.Unreachable, redirect.code)
        // One request per fetch: the redirect was not followed.
        assertEquals(3, hub.requests.size)

        hub.close()
        assertEquals(HubErrorCode.Offline, fails(isOnline = { false }).code)
        assertEquals(HubErrorCode.Unreachable, fails().code)
    }

    @Test
    fun checkAndAClientFromTheDocument() = runBlocking {
        hub.answer { json(200, DiscoveryTest.NATIVE.replace("hub.example.org", "other.example.org")) }
        val v = Discovery.check(hub.origin, testIdentity, http = hub.http)
        assertTrue("$v", v is DiscoveryVerdict.OriginMismatch)

        hub.answer { json(200, DiscoveryTest.NATIVE.replace("https://hub.example.org", hub.origin.string)) }
        assertTrue(Discovery.check(hub.origin, testIdentity, http = hub.http) is DiscoveryVerdict.Ok)

        val doc = Discovery.parse(DiscoveryTest.NATIVE)!!
        val client = HubClient.fromDiscovery(doc, testIdentity, InMemorySessionStore())
        assertNotNull(client)
        assertEquals(HubOrigin.parse("https://hub.example.org"), client!!.origin)
        assertEquals("X-Family-Hub", client.csrfHeader)
        assertNull(HubClient.fromDiscovery(doc.copy(gatekeeper = doc.gatekeeper.copy(publicUrl = "http://hub.example.org")), testIdentity, InMemorySessionStore()))
        assertNull(HubClient.fromDiscovery(doc.copy(gatekeeper = doc.gatekeeper.copy(csrfHeader = "X Bad")), testIdentity, InMemorySessionStore()))
    }

    @Test
    fun theClientsDiscoveryIsTheFetch() = runBlocking {
        hub.answer { json(200, DiscoveryTest.NATIVE) }
        val store = InMemorySessionStore()
        val c = HubClient(hub.origin, "X-Family-Hub", testIdentity, store, http = hub.http)
        assertTrue(c.discovery() is DiscoveryFetch.Document)
        assertEquals("/.well-known/family-hub", hub.last.url.encodedPath)
        assertNull(hub.last.headers["Authorization"])
    }
}
