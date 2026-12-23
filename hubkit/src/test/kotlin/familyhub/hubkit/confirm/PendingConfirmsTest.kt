package familyhub.hubkit.confirm

import familyhub.hubkit.client.HubError
import familyhub.hubkit.client.HubErrorCode
import familyhub.hubkit.client.client
import familyhub.hubkit.client.tokenA
import familyhub.hubkit.testing.TestHub
import familyhub.hubkit.testing.TestHub.Companion.html
import familyhub.hubkit.testing.TestHub.Companion.json
import kotlinx.coroutines.runBlocking
import mockwebserver3.MockResponse
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Assert.fail
import org.junit.Test
import java.time.Instant

/**
 * `GET /api/me/confirms` (`fh:docs/PUSH.md`, "Session routes") against a hub on MockWebServer: the model of
 * `PendingConfirm` (`fh:ios/HubKit/Sources/HubKit/Confirm/ConfirmModels.swift`, family-hub v1.11.0), how its JSON is
 * read, and the answer of a hub that has no such route.
 */
class PendingConfirmsTest {
    private val hub = TestHub()

    @After
    fun close() = hub.close()

    private fun client() = hub.client(signedIn = true)

    private fun read(body: String): List<PendingConfirm> = runBlocking {
        hub.enqueue(json(200, body))
        client().pendingConfirms()
    }

    private fun failure(body: () -> Unit): HubError {
        try {
            body()
        } catch (e: HubError) {
            return e
        }
        fail("no HubError")
        throw AssertionError()
    }

    @Test
    fun theRequestIsAPlainGetWithTheSession() {
        read("""{"confirms":[]}""")

        val r = hub.last
        assertEquals("GET", r.method)
        assertEquals("/api/me/confirms", r.url.encodedPath)
        assertEquals("Session $SESSION", r.headers["Authorization"])
        assertNull(r.headers["X-Family-Hub"])
    }

    @Test
    fun anEntryIsReadWithEveryKey() {
        val list = read(
            """{"confirms":[{"id":"cf_1","module":"vault","module_name":"Vault · vault","title":"Share a login",
            |"lines":["site: example.org","user: alice"],"code":"4821","requires":"device",
            |"created_at":"2026-12-18T10:00:00Z","expires_at":"2026-12-18T10:05:00.5Z","web":true,
            |"receiver":{"name":"Mac (Paseo)","fingerprint":"YWKM KTLR HZN7 PWC2"}}]}""".trimMargin(),
        )

        val c = list.single()
        assertEquals("cf_1", c.id)
        assertEquals("vault", c.module)
        assertEquals("Vault · vault", c.moduleName)
        assertEquals("Share a login", c.title)
        assertEquals(listOf("site: example.org", "user: alice"), c.lines)
        assertEquals("4821", c.code)
        assertEquals("device", c.requires)
        assertEquals("2026-12-18T10:00:00Z", c.createdAt)
        assertEquals(Instant.parse("2026-12-18T10:05:00.500Z"), c.expires)
        assertTrue(c.web)
        assertEquals(PendingConfirm.Receiver("Mac (Paseo)", "YWKM KTLR HZN7 PWC2"), c.receiver)
    }

    /** A pairing (`trust`, family-hub v1.16.0) comes with the receiver it pairs; only a device approves it. */
    @Test
    fun aPairingNamesItsReceiverAndIsNotApprovableHere() {
        val c = read(
            """{"confirms":[{"id":"cf_3","module":"vault","title":"Pair macbook-pro?","code":"YWKM","requires":"device",
            |"receiver":{"name":"macbook-pro","fingerprint":"YWKM KTLR HZN7 PWC2"}}]}""".trimMargin(),
        ).single()

        assertEquals(PendingConfirm.Receiver("macbook-pro", "YWKM KTLR HZN7 PWC2"), c.receiver)
        assertEquals(false, c.approvable)
        assertEquals("whatever the hub says of the web app", false, c.copy(web = true).approvable)
    }

    @Test
    fun aKeyThatIsMissingOrNullReadsAsEmpty() {
        val c = read("""{"confirms":[{"id":"cf_2","module":"vault","title":null,"lines":null,"web":null}]}""").single()

        assertEquals("cf_2", c.id)
        // `module_name` falls back to the module's id, as in Swift.
        assertEquals("vault", c.moduleName)
        assertEquals("", c.title)
        assertEquals(emptyList<String>(), c.lines)
        assertEquals("", c.code)
        assertEquals("", c.requires)
        assertEquals(false, c.web)
        assertNull(c.receiver)
        assertNull(c.expires)
    }

    @Test
    fun noConfirmationsIsAnEmptyListWhateverTheHubWritesForIt() {
        assertEquals(emptyList<PendingConfirm>(), read("""{"confirms":[]}"""))
        // Go writes a nil slice as null; a hub may also leave the key out.
        assertEquals(emptyList<PendingConfirm>(), read("""{"confirms":null}"""))
        assertEquals(emptyList<PendingConfirm>(), read("""{}"""))
    }

    @Test
    fun theHubsOrderIsKept() {
        val ids = read("""{"confirms":[{"id":"b"},{"id":"a"},{"id":"c"}]}""").map { it.id }

        assertEquals(listOf("b", "a", "c"), ids)
    }

    @Test
    fun anEntryWithoutAnIdOrWithAKeyOfAnotherTypeMakesTheAnswerUnreadable() {
        for (body in listOf(
            """{"confirms":[{"module":"vault"}]}""",
            """{"confirms":[{"id":"a","title":5}]}""",
            """{"confirms":[{"id":"a","lines":"x"}]}""",
            """{"confirms":[{"id":"a","receiver":{"name":"Mac"}}]}""",
            """{"confirms":"none"}""",
        )) {
            hub.enqueue(json(200, body))
            val error = failure { runBlocking { client().pendingConfirms() } }
            assertEquals(body, HubErrorCode.BadAnswer, error.code)
        }
    }

    @Test
    fun theModuleLabelEndsWithTheModulesId() {
        assertEquals("Vault · vault", ConfirmFormat.moduleLabel("Vault", "vault"))
        assertEquals("Vault · vault", ConfirmFormat.moduleLabel("Vault · vault", "vault"))
        assertEquals("vault", ConfirmFormat.moduleLabel("", "vault"))
        assertEquals("vault", ConfirmFormat.moduleLabel("  \n", "vault"))
        assertEquals("vault", ConfirmFormat.moduleLabel("vault", "vault"))
        assertEquals("vault", ConfirmFormat.moduleLabel(null, "vault"))
        // A module picks its own name, even another module's: the id still follows.
        assertEquals("Mail · vault", ConfirmFormat.moduleLabel("Mail", "vault"))
        assertEquals("Vault", ConfirmFormat.moduleLabel(" Vault ", ""))
    }

    @Test
    fun theLabelOfAnEntryIsItsModuleNamesLabel() {
        assertEquals("Vault · vault", PendingConfirm("a", "vault", "Vault", "t", code = "", requires = "", createdAt = "", expiresAt = "").moduleLabel)
    }

    // A hub from before confirmations

    @Test
    fun aHubWithoutTheRouteAnswersWithAPlainTextNotFoundMeaningNone() = runBlocking {
        // Go's mux: "404 page not found", text/plain, not the hub's JSON.
        hub.enqueue(MockResponse.Builder().code(404).setHeader("Content-Type", "text/plain; charset=utf-8").body("404 page not found\n").build())

        assertEquals(emptyList<PendingConfirm>(), client().pendingConfirms())
    }

    @Test
    fun aJsonNotFoundMeansNoneToo() = runBlocking {
        hub.enqueue(json(404, """{"error":"not_found","message":"not found"}"""))

        assertEquals(emptyList<PendingConfirm>(), client().pendingConfirms())
    }

    @Test
    fun aProxysNotFoundPageMeansNoneToo() = runBlocking {
        hub.enqueue(html(404, "<html><body>Not Found</body></html>"))

        assertEquals(emptyList<PendingConfirm>(), client().pendingConfirms())
    }

    @Test
    fun otherFailuresAreNotNone() {
        hub.enqueue(html(502))
        assertEquals(HubErrorCode.Unreachable, failure { runBlocking { client().pendingConfirms() } }.code)

        hub.enqueue(json(500, """{"error":"internal","message":"x"}"""))
        assertEquals(HubErrorCode.Internal, failure { runBlocking { client().pendingConfirms() } }.code)

        hub.enqueue(json(401, """{"error":"no_session","message":"x"}"""))
        assertEquals(HubErrorCode.NoSession, failure { runBlocking { client().pendingConfirms() } }.code)

        hub.enqueue(json(403, """{"error":"forbidden","message":"x"}"""))
        assertEquals(HubErrorCode.Forbidden, failure { runBlocking { client().pendingConfirms() } }.code)
    }

    private companion object {
        /** The token `TestHub.client(signedIn = true)` signs in with. */
        val SESSION = familyhub.hubkit.client.tokenA
    }
}
