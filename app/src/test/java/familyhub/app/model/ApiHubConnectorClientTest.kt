package familyhub.app.model

import familyhub.hubkit.client.ClientIdentity
import familyhub.hubkit.client.HubClient
import familyhub.hubkit.client.InMemorySessionStore
import familyhub.hubkit.client.StoredSession
import familyhub.hubkit.testing.TestHub
import familyhub.hubkit.testing.TestHub.Companion.html
import familyhub.hubkit.testing.TestHub.Companion.json
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.time.Instant

/** [ApiHubConnector] over the real [HubClient], against a hub on MockWebServer over TLS. */
class ApiHubConnectorClientTest {
    private val hub = TestHub()
    private val store = InMemorySessionStore()
    private val token = "A".repeat(42) + "a"
    private val saved = SavedHub(origin = hub.origin.string, name = "F")

    @After
    fun close() = hub.close()

    private val discovery = """
        {"name":"Family Hub","version":"1.11.0","api_level":1,
         "gatekeeper":{"native_level":1,"public_url":"${hub.origin}","rp_id":"hub.example.org",
           "csrf_header":"X-Family-Hub","session_scheme":"Session","native_sessions":true,"device_links":true,
           "recovery":true}}
    """.trimIndent()

    private val me = """{"person":{"id":"per_a","name":"Alice","role":"owner","superadmin":true},"account":{"id":"acc_a","name":"F"}}"""

    private val account = """
        {"id":"acc_a","name":"F","members":null,"invites":null,
         "modules":[{"id":"school","name":"School","enabled":true,"configured":true,"healthy":true,
                     "tab":{"title":{"en":"Diary"},"icon":"book"}}]}
    """.trimIndent()

    private fun connector(): ApiHubConnector {
        store.save(StoredSession(hub.origin, "per_a", "ses_a", token, Instant.now().plusSeconds(3600)))
        val identity = ClientIdentity(version = "0.1.0", model = "Pixel 9", systemVersion = "16")
        return ApiHubConnector(
            apiFor = { HubClient(hub.origin, "X-Family-Hub", identity, store, personId = "per_a", http = hub.http) },
            language = { "en" },
        )
    }

    private fun answer(discoveryAnswer: String = discovery, meAnswer: mockwebserver3.MockResponse = json(200, me)) =
        hub.answer { r ->
            when (r.url.encodedPath) {
                "/.well-known/family-hub" -> json(200, discoveryAnswer)
                "/api/me" -> meAnswer
                "/api/account" -> json(200, account)
                else -> html(404)
            }
        }

    @Test
    fun aSignedInHubGivesTheShell() = runBlocking {
        answer()
        val connection = connector().connect(saved)
        assertTrue("$connection", connection is Connection.SignedIn)
        val shell = (connection as Connection.SignedIn).session.shell()
        assertEquals(Person("Alice", superadmin = true), shell.person)
        assertEquals(listOf(ModuleTab("school", "Diary")), shell.moduleTabs)
        assertEquals("Session $token", hub.last.headers["Authorization"])
    }

    @Test
    fun noSessionIsSignedOutAndTheTokenIsDropped() = runBlocking {
        answer(meAnswer = json(401, """{"error":"no_session","message":"no session"}"""))
        assertEquals(Connection.SignedOut, connector().connect(saved))
        assertNull(store.session(hub.origin, "per_a"))
    }

    @Test
    fun aProxyPageIsUnreachable() = runBlocking {
        hub.answer { html(502) }
        assertEquals(Connection.Failed(HubProblem.Unreachable), connector().connect(saved))
    }

    @Test
    fun aDocumentOfAnotherOriginIsBlocked() = runBlocking {
        answer(discoveryAnswer = discovery.replace(hub.origin.string, "https://other.example.org"))
        assertEquals(Connection.Failed(HubProblem.Blocked), connector().connect(saved))
    }
}
