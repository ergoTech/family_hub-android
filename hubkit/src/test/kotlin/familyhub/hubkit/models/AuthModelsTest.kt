package familyhub.hubkit.models

import familyhub.hubkit.client.HubJson
import familyhub.hubkit.client.signedInJson
import familyhub.hubkit.client.tokenA
import kotlinx.serialization.DeserializationStrategy
import kotlinx.serialization.builtins.ListSerializer
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.time.Instant

/**
 * Decoding the models of auth and `me` against the JSON of NATIVE.md's examples: `ModelDecodingTests`
 * (`fh:ios/HubKit/Tests/HubKitTests/Models/ModelDecodingTests.swift`, family-hub v1.11.0) for these models.
 */
class AuthModelsTest {
    private fun <T> decode(s: DeserializationStrategy<T>, json: String): T = HubJson.decode(s, json.encodeToByteArray())

    private fun <T> refused(s: DeserializationStrategy<T>, json: String): Boolean =
        runCatching { decode(s, json) }.exceptionOrNull() is IllegalArgumentException

    private fun t(s: String): Instant = HubJson.parseTime(s)!!

    @Test
    fun signedInWithTheHeaderTransport() {
        val s = decode(SignedIn.serializer(), signedInJson(tokenA))
        assertEquals(MePerson("per_alice22222222222", "Alice", Role.Owner, true), s.person)
        assertEquals("The Example Family", s.account.name)
        val token = s.session!!
        assertEquals(SessionKind.App, token.kind)
        assertEquals(t("2026-12-15T16:40:00.000Z"), token.expiresAt)
        assertEquals(43200, token.idleTimeoutSeconds)
        // With the cookie transport there is no session.
        val cookie = decode(
            SignedIn.serializer(),
            """{"person":{"id":"per_b","name":"Bella","role":"member","superadmin":false},"account":{"id":"acc_f","name":"F"}}""",
        )
        assertNull(cookie.session)
    }

    @Test
    fun meWithTheRecoveryNotice() {
        val me = decode(
            Me.serializer(),
            """
            {
              "person": {"id": "per_bella33333333333", "name": "Bella", "role": "member", "superadmin": false},
              "account": {"id": "acc_family2222222222", "name": "The Example Family"},
              "step_up_until": "2026-12-08T16:45:00.000Z",
              "recovery_notice": {"at": "2026-12-08T16:40:00.000Z", "by": {"id": "per_alice22222222222", "name": "Alice"}}
            }
            """,
        )
        assertEquals(Role.Member, me.person.role)
        assertEquals(t("2026-12-08T16:45:00.000Z"), me.stepUpUntil)
        assertEquals("Alice", me.recoveryNotice?.by?.name)
        val plain = decode(
            Me.serializer(),
            """{"person":{"id":"p","name":"A","role":"owner","superadmin":true},"account":{"id":"a","name":"F"},"step_up_until":null}""",
        )
        assertNull(plain.stepUpUntil)
        assertNull(plain.recoveryNotice)
    }

    @Test
    fun meWithAPendingRecovery() {
        val me = decode(
            Me.serializer(),
            """
            {
              "person": {"id": "per_bella33333333333", "name": "Bella", "role": "member", "superadmin": false},
              "account": {"id": "acc_family2222222222", "name": "The Example Family"},
              "pending_recovery": {"created_by": {"id": "per_alice22222222222", "name": "Alice"},
                                   "expires_at": "2026-12-09T16:40:00.000Z"}
            }
            """,
        )
        assertEquals(PersonRef("per_alice22222222222", "Alice"), me.pendingRecovery?.createdBy)
        assertEquals(t("2026-12-09T16:40:00.000Z"), me.pendingRecovery?.expiresAt)
        val plain = decode(
            Me.serializer(),
            """{"person":{"id":"p","name":"A","role":"owner","superadmin":true},"account":{"id":"a","name":"F"}}""",
        )
        assertNull(plain.pendingRecovery)
    }

    @Test
    fun theSessionsList() {
        val list = decode(
            ListSerializer(SessionInfo.serializer()),
            """
            [
              {"id": "ses_phone22222222222", "kind": "app", "label": "Family Hub AI on iPhone", "client": "Family Hub AI",
                "platform": "iPhone", "created_at": "2026-12-08T16:40:00.000Z", "last_seen_at": "2026-12-08T17:02:00.000Z",
                "expires_at": "2026-12-15T16:40:00.000Z", "current": true},
              {"id": "ses_laptop2222222222", "kind": "browser", "label": "Chrome on Mac", "client": "Chrome", "platform": "Mac",
                "created_at": "2026-12-07T08:10:00.000Z", "last_seen_at": "2026-12-08T09:30:00.000Z",
                "expires_at": "2026-12-14T08:10:00.000Z", "current": false},
              {"id": "ses_other22222222222", "kind": "browser", "label": "Browser", "client": null, "platform": null,
                "created_at": "2026-12-07T08:10:00.000Z", "last_seen_at": "2026-12-08T09:30:00.000Z",
                "expires_at": "2026-12-14T08:10:00.000Z", "current": false}
            ]
            """,
        )
        assertEquals(listOf(SessionKind.App, SessionKind.Browser, SessionKind.Browser), list.map { it.kind })
        assertTrue(list[0].current && list[0].client == "Family Hub AI")
        assertNull(list[2].client)
        assertNull(list[2].platform)
    }

    @Test
    fun passkeysWithTheAppName() {
        val list = decode(
            ListSerializer(Passkey.serializer()),
            """
            [{"id":"pk_a","name":"Family Hub AI","created_at":"2026-12-08T16:40:00.000Z","last_used_at":null,"app":"Family Hub AI"},
             {"id":"pk_b","name":"iPhone","created_at":"2026-12-08T16:40:00.000Z","last_used_at":"2026-12-08T16:41:00.000Z"}]
            """,
        )
        assertEquals("Family Hub AI", list[0].app)
        assertNull(list[0].lastUsedAt)
        assertNull(list[1].app)
        assertEquals(t("2026-12-08T16:41:00.000Z"), list[1].lastUsedAt)
    }

    @Test
    fun tokenInfoReadsCoOwnerAsFalseWhenMissingOrNull() {
        val base = """{"kind":"owner","name":"Bella""""
        assertFalse(decode(TokenInfo.serializer(), "$base}").coOwner)
        assertFalse(decode(TokenInfo.serializer(), """$base,"co_owner":null}""").coOwner)
        assertTrue(decode(TokenInfo.serializer(), """$base,"co_owner":true}""").coOwner)
        assertTrue(refused(TokenInfo.serializer(), """$base,"co_owner":"true"}"""))
        assertEquals(InviteKind.Other("someday"), decode(TokenInfo.serializer(), """{"kind":"someday","name":"B"}""").kind)
        assertEquals(
            listOf(InviteKind.Setup, InviteKind.Owner, InviteKind.Member, InviteKind.Device, InviteKind.Recovery),
            listOf("setup", "owner", "member", "device", "recovery").map(InviteKind::fromWire),
        )
    }

    /** Swift's synthesized `Codable`: a required key that is missing, `null` or of another kind is an error. */
    @Test
    fun aRequiredKeyIsRequired() {
        val person = """{"id":"p","name":"A","role":"owner","superadmin":true}"""
        assertTrue(refused(MePerson.serializer(), person.replace(""","superadmin":true""", "")))
        assertTrue(refused(MePerson.serializer(), person.replace("true", "null")))
        assertTrue(refused(MePerson.serializer(), person.replace("\"owner\"", "\"admin\"")))
        assertTrue(refused(MePerson.serializer(), person.replace("\"A\"", "5")))
        val token = """{"id":"ses_a","token":"t","kind":"app","expires_at":"2026-12-15T16:40:00.000Z","idle_timeout_seconds":1}"""
        assertTrue(refused(SessionToken.serializer(), token.replace(""""kind":"app",""", "")))
        assertTrue(refused(SessionToken.serializer(), token.replace("2026-12-15T16:40:00.000Z", "yesterday")))
        assertTrue(refused(SessionToken.serializer(), token.replace("\"kind\":\"app\"", "\"kind\":\"cookie\"")))
        // Unknown keys are ignored.
        assertEquals("p", decode(MePerson.serializer(), person.replace("{", """{"later":[1,{"a":null}],""")).id)
    }

    @Test
    fun aTokenIsNeverPrinted() {
        val token = decode(SignedIn.serializer(), signedInJson(tokenA)).session!!
        assertFalse(token.toString().contains(tokenA))
        assertTrue(SessionToken.isWellFormed(tokenA))
        listOf("", tokenA.dropLast(1), "$tokenA=", tokenA.replace('a', '+'), tokenA.replace('a', '/')).forEach {
            assertFalse(it, SessionToken.isWellFormed(it))
        }
    }
}
