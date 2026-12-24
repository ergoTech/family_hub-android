package familyhub.hubkit.client

import familyhub.hubkit.testing.TestHub
import familyhub.hubkit.testing.TestHub.Companion.json
import familyhub.hubkit.testing.TestHub.Companion.noContent
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.time.Instant

/**
 * The log, the sessions' writes and «Delete everything» against a hub on MockWebServer (`accountAudit`, `adminAudit`,
 * `deleteSession`, `revokeOtherSessions`, `deleteAccount` of `fh:ios/HubKit/Sources/HubKit/Client/HubClient.swift`,
 * family-hub v1.11.0), and «Delete my account» (`SelfDeleteTests` of `fh:ios/HubKit/Tests/HubKitTests/Models/`,
 * family-hub v1.17.1).
 */
class HubClientAuditTest {
    private val hub = TestHub()

    @After
    fun close() = hub.close()

    private fun client() = hub.client(signedIn = true)

    private val entry = """{"id":"a2","at":"2026-12-10T10:00:00Z","action":"auth.login","actor":"per_alice","ip":"203.0.113.7"}"""

    @Test
    fun theFamilysLogIsAGetWithTheLimitAndTheCursor() = runBlocking {
        hub.enqueue(json(200, "[$entry]"))
        val first = client().accountAudit(before = null, limit = 50)
        assertEquals("GET", hub.last.method)
        assertEquals("/api/account/audit", hub.last.url.encodedPath)
        assertEquals("limit=50", hub.last.url.encodedQuery)
        assertEquals(listOf("a2"), first.map { it.id })
        assertEquals("per_alice", first[0].actorId)
        assertEquals(Instant.parse("2026-12-10T10:00:00Z"), first[0].at)

        hub.enqueue(json(200, "[]"))
        assertTrue(client().accountAudit(before = "a2", limit = 50).isEmpty())
        assertEquals("before=a2&limit=50", hub.last.url.encodedQuery)
        // An empty cursor is no cursor.
        hub.enqueue(json(200, "[]"))
        client().accountAudit(before = "", limit = 20)
        assertEquals("limit=20", hub.last.url.encodedQuery)
    }

    @Test
    fun theHubsLogIsTheAdminRoute() = runBlocking {
        hub.enqueue(json(200, "[$entry]"))
        assertEquals(1, client().adminAudit(before = "z", limit = 50).size)
        assertEquals("/api/admin/audit", hub.last.url.encodedPath)
        assertEquals("before=z&limit=50", hub.last.url.encodedQuery)
    }

    @Test
    fun theAnswerMayBeAListNullOrAnObjectHoldingOne() = runBlocking {
        hub.enqueue(json(200, "null"))
        assertTrue(client().accountAudit(null, 50).isEmpty())
        hub.enqueue(json(200, """{"entries":[$entry]}"""))
        assertEquals(1, client().accountAudit(null, 50).size)
        hub.enqueue(json(200, """{"entries":null,"items":[$entry,$entry]}"""))
        assertEquals(2, client().accountAudit(null, 50).size)
        hub.enqueue(json(200, "{}"))
        assertTrue(client().accountAudit(null, 50).isEmpty())
    }

    @Test
    fun anActorIsAnIdAnObjectOrNone() = runBlocking {
        hub.enqueue(
            json(
                200,
                """
                [
                  {"id":"3","at":"2026-12-10T10:00:00Z","action":"a","actor":{"id":"per_bob","name":"Bob"},"actor_name":"Old"},
                  {"id":"2","at":"2026-12-10T10:00:00Z","action":"b","actor":{"id":"per_bob"},"actor_name":"Bob","target":"school",
                   "detail":{"assistant":"claude"}},
                  {"id":"1","at":"2026-12-10T10:00:00Z","action":"c","actor":null},
                  {"id":"0","at":"2026-12-10T10:00:00Z","action":"d","actor":7}
                ]
                """.trimIndent(),
            ),
        )
        val entries = client().accountAudit(null, 50)
        assertEquals("per_bob" to "Bob", entries[0].actorId to entries[0].actorName)
        assertEquals("per_bob" to "Bob", entries[1].actorId to entries[1].actorName)
        assertEquals("school", entries[1].target)
        assertEquals(mapOf("assistant" to "claude"), entries[1].detail)
        assertNull(entries[2].actorId)
        assertNull(entries[3].actorId)
        assertTrue(entries[3].detail.isEmpty())
    }

    @Test
    fun anEntryWithoutAnIdOrADetailThatIsNotTextIsABadAnswer() {
        hub.enqueue(json(200, """[{"at":"2026-12-10T10:00:00Z","action":"a"}]"""))
        assertEquals(HubErrorCode.BadAnswer, hubError { client().accountAudit(null, 50) }.code)
        hub.enqueue(json(200, """[{"id":"1","at":"2026-12-10T10:00:00Z","action":"a","detail":{"n":1}}]"""))
        assertEquals(HubErrorCode.BadAnswer, hubError { client().accountAudit(null, 50) }.code)
        hub.enqueue(json(200, """[{"id":"1","at":"yesterday","action":"a"}]"""))
        assertEquals(HubErrorCode.BadAnswer, hubError { client().accountAudit(null, 50) }.code)
    }

    @Test
    fun deletingTheFamilySendsTheNameAndForgetsTheSession() = runBlocking {
        hub.enqueue(noContent())
        val client = client()
        assertNotNull(client.currentSession())
        client.deleteAccount("Our Family")
        assertEquals("DELETE", hub.last.method)
        assertEquals("/api/account", hub.last.url.encodedPath)
        assertEquals("1", hub.last.headers["X-Family-Hub"])
        assertEquals("""{"confirm":"Our Family"}""", hub.last.body!!.utf8())
        assertNull(client.currentSession())
    }

    @Test
    fun aModuleThatFailsIsNamedAndTheSessionStays() = runBlocking {
        hub.enqueue(json(502, """{"error":"upstream","message":"a module did not erase the account","module":"school"}"""))
        val client = client()
        val failed = hubError { client.deleteAccount("Our Family") }
        assertEquals(HubErrorCode.Upstream, failed.code)
        assertEquals("school", failed.module)
        assertNull(failed.reason)
        assertNotNull(client.currentSession())

        hub.enqueue(json(502, """{"error":"upstream","message":"not installed","module":"weather","reason":"not_deployed"}"""))
        val kept = hubError { client.deleteAccount("Our Family") }
        assertEquals("weather" to "not_deployed", kept.module to kept.reason)
        assertNotNull(client.currentSession())
    }

    @Test
    fun deletingMyAccountIsADeleteOfMeWithMyNameAndForgetsTheSession() = runBlocking {
        hub.enqueue(noContent())
        val client = client()
        client.deleteMe("Bella")
        assertEquals("DELETE", hub.last.method)
        assertEquals("/api/me", hub.last.url.encodedPath)
        assertEquals("1", hub.last.headers["X-Family-Hub"])
        assertTrue(hub.last.headers["Authorization"].orEmpty().startsWith("Session "))
        assertEquals("""{"confirm":"Bella"}""", hub.last.body!!.utf8())
        assertNull("the hub ended it", client.currentSession())
    }

    @Test
    fun theRefusalsOfDeletingMyAccountAreTheirOwnCodesAndKeepTheSession() = runBlocking {
        for ((wire, code) in listOf("last_owner" to HubErrorCode.LastOwner, "superadmin" to HubErrorCode.Superadmin)) {
            hub.enqueue(json(409, """{"error":"$wire","message":"no"}"""))
            val client = client()
            val refused = hubError { client.deleteMe("Bella") }
            assertEquals(code, refused.code)
            assertEquals(409, refused.status)
            assertEquals(wire, refused.code.wire)
            assertNotNull(client.currentSession())
        }
    }

    @Test
    fun endingASessionIsADeleteAndSigningOutTheOthersIsAPost() = runBlocking {
        hub.enqueue(noContent())
        client().deleteSession("ses_laptop2222222222")
        assertEquals("DELETE", hub.last.method)
        assertEquals("/api/me/sessions/ses_laptop2222222222", hub.last.url.encodedPath)

        hub.enqueue(noContent())
        client().revokeOtherSessions()
        assertEquals("POST", hub.last.method)
        assertEquals("/api/me/sessions/revoke", hub.last.url.encodedPath)
    }
}
