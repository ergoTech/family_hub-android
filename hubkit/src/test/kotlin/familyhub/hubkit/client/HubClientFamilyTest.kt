package familyhub.hubkit.client

import familyhub.hubkit.testing.TestHub
import familyhub.hubkit.testing.TestHub.Companion.json
import familyhub.hubkit.testing.TestHub.Companion.noContent
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.time.Instant

/**
 * The family's writes against a hub on MockWebServer: the invite, a person's removal, the recovery links of both routes,
 * the assistant connections and the recovery notice (`createInvite`, `removeMember`, `createMemberRecovery`,
 * `createOwnerRecovery`, `connections`, `acknowledgeRecoveryNotice` of
 * `fh:ios/HubKit/Sources/HubKit/Client/HubClient.swift`, family-hub v1.11.0).
 */
class HubClientFamilyTest {
    private val hub = TestHub()

    @After
    fun close() = hub.close()

    private fun client() = hub.client(signedIn = true)

    private fun assertWrite(method: String, path: String) {
        val r = hub.last
        assertEquals(method, r.method)
        assertEquals(path, r.url.encodedPath)
        assertEquals("1", r.headers["X-Family-Hub"])
        assertEquals("Session $tokenA", r.headers["Authorization"])
        assertNull(r.headers["Origin"])
    }

    @Test
    fun anInviteIsAPostOfTheNameAndAnswersTheLinkOnce() = runBlocking {
        hub.enqueue(json(200, """{"id":"inv_1","url":"https://hub.example.org/join#t=SECRETTOKEN","expires_at":"2026-12-19T10:00:00Z"}"""))
        val link = client().createInvite("Carlos")
        assertWrite("POST", "/api/account/invites")
        assertEquals("""{"name":"Carlos"}""", hub.last.body!!.utf8())
        assertEquals("inv_1", link.id)
        assertEquals("https://hub.example.org/join#t=SECRETTOKEN", link.url)
        assertEquals(Instant.parse("2026-12-19T10:00:00Z"), link.expiresAt)
        // The link is a secret until redeemed: the printed object has none of it.
        assertFalse(link.toString().contains("SECRETTOKEN"))
        assertTrue(link.toString().contains("inv_1"))
    }

    @Test
    fun aRecoveryLinkIsAPostWithAnEmptyObjectAndItsPrintedFormHasNoLink() = runBlocking {
        val answer = """{"id":"inv_2","url":"https://hub.example.org/join#t=OTHERSECRET","expires_at":"2026-12-19T10:00:00Z","person":{"id":"per_bob","name":"Bob"}}"""
        hub.enqueue(json(200, answer))
        val link = client().createMemberRecovery("per_bob")
        assertWrite("POST", "/api/account/members/per_bob/recovery")
        assertEquals("{}", hub.last.body!!.utf8())
        assertEquals("Bob", link.person.name)
        assertFalse(link.toString().contains("OTHERSECRET"))

        hub.enqueue(json(200, answer))
        client().createOwnerRecovery("per_marek")
        assertWrite("POST", "/api/admin/owners/per_marek/recovery")
    }

    @Test
    fun theWithdrawalsAndTheRemovalAreDeletesWithTheCsrfHeader() = runBlocking {
        hub.enqueue(noContent())
        client().deleteMemberRecovery("per_bob")
        assertWrite("DELETE", "/api/account/members/per_bob/recovery")
        hub.enqueue(noContent())
        client().deleteOwnerRecovery("per_marek")
        assertWrite("DELETE", "/api/admin/owners/per_marek/recovery")
        hub.enqueue(noContent())
        client().removeMember("per_bob")
        assertWrite("DELETE", "/api/account/members/per_bob")
        hub.enqueue(noContent())
        client().acknowledgeRecoveryNotice()
        assertWrite("DELETE", "/api/me/recovery-notice")
        hub.enqueue(noContent())
        client().revokeConnection("grt_1")
        assertWrite("DELETE", "/api/account/connections/grt_1")
    }

    @Test
    fun recoveryRefusedComesThroughAsItsCode() {
        hub.enqueue(json(403, """{"error":"recovery_refused","message":"no"}"""))
        val e = hubError { client().createMemberRecovery("per_alice") }
        assertEquals(HubErrorCode.RecoveryRefused, e.code)
    }

    @Test
    fun anIdThatMovesThePathIsRefusedBeforeAnythingIsSent() {
        for (id in listOf("", ".", "..")) {
            assertEquals(HubErrorCode.Invalid, hubError { client().removeMember(id) }.code)
            assertEquals(HubErrorCode.Invalid, hubError { client().createMemberRecovery(id) }.code)
        }
        assertEquals(0, hub.requests.size)
    }

    @Test
    fun connectionsReadTheGrantIdTheResourceInEitherFormAndNullAsEmpty() = runBlocking {
        hub.enqueue(
            json(
                200,
                """
                [
                  {"grant_id":"grt_1","resource":"school","assistant":"claude","client_name":"Claude",
                   "person":{"id":"per_bob","name":"Bob"},"created_at":"2026-12-10T10:00:00Z"},
                  {"id":"key_2","grant_id":"","resource":{"id":"photos","name":"Photos"},"assistant":"other",
                   "client_name":"My bot","label":"home","person":{"id":"per_bob","name":"Bob"}}
                ]
                """.trimIndent(),
            ),
        )
        val connections = client().connections()
        assertEquals("GET", hub.last.method)
        assertEquals("/api/account/connections", hub.last.url.encodedPath)
        assertEquals(listOf("grt_1", "key_2"), connections.map { it.id })
        assertEquals("school", connections[0].resource.id)
        assertNull(connections[0].resource.name)
        assertEquals("Photos", connections[1].resource.name)
        assertEquals("home", connections[1].label)
        assertEquals(Instant.parse("2026-12-10T10:00:00Z"), connections[0].createdAt)

        hub.enqueue(json(200, "null"))
        assertTrue(client().connections().isEmpty())
    }

    @Test
    fun aConnectionWithoutAnIdIsABadAnswer() {
        hub.enqueue(json(200, """[{"resource":"school","assistant":"claude","client_name":"Claude","person":{"id":"p","name":"n"}}]"""))
        assertEquals(HubErrorCode.BadAnswer, hubError { client().connections() }.code)
    }
}
