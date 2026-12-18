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
 * Adding, renaming and removing a passkey, and the device links, against a hub on MockWebServer (`passkeyBegin`,
 * `passkeyFinish`, `renamePasskey`, `deviceLinks`, `createDeviceLink`, `deleteDeviceLink` of
 * `fh:ios/HubKit/Sources/HubKit/Client/HubClient.swift`, family-hub v1.11.0).
 */
class HubClientPasskeysTest {
    private val hub = TestHub()

    @After
    fun close() = hub.close()

    private fun client() = hub.client(signedIn = true)

    private fun assertCall(method: String, path: String) {
        val r = hub.last
        assertEquals(method, r.method)
        assertEquals(path, r.url.encodedPath)
        // The CSRF header goes with writes only.
        if (method != "GET") assertEquals("1", r.headers["X-Family-Hub"])
        assertEquals("Session $tokenA", r.headers["Authorization"])
        assertNull(r.headers["Origin"])
    }

    @Test
    fun aBeginAnswersTheOptionsAsRawJson() = runBlocking {
        hub.enqueue(json(200, """{"options":{"challenge":"abc","rp":{"id":"hub.example.org"}}}"""))
        val options = client().passkeyBegin()
        assertCall("POST", "/api/me/passkeys/begin")
        assertEquals("{}", hub.last.body!!.utf8())
        assertEquals("""{"challenge":"abc","rp":{"id":"hub.example.org"}}""", options.json.decodeToString())
    }

    @Test
    fun aFinishSendsTheCredentialAndLeavesOutNoNameAndTheTransport() = runBlocking {
        hub.enqueue(json(200, """{"id":"pk_new","name":"Pixel","created_at":"2026-12-18T10:00:00Z","app":"Family Hub AI"}"""))
        val passkey = client().passkeyFinish("""{"id":"cred","type":"public-key"}""".encodeToByteArray(), name = null)
        assertCall("POST", "/api/me/passkeys/finish")
        assertEquals("""{"credential":{"id":"cred","type":"public-key"}}""", hub.last.body!!.utf8())
        assertEquals("pk_new", passkey.id)
        assertEquals("Family Hub AI", passkey.app)
        assertNull(passkey.lastUsedAt)

        hub.enqueue(json(200, """{"id":"pk_new","name":"Kitchen","created_at":"2026-12-18T10:00:00Z"}"""))
        client().passkeyFinish("""{"id":"cred"}""".encodeToByteArray(), name = "Kitchen")
        assertEquals("""{"credential":{"id":"cred"},"name":"Kitchen"}""", hub.last.body!!.utf8())
    }

    @Test
    fun aRenameIsAPatchOfTheName() = runBlocking {
        hub.enqueue(json(200, """{"id":"pk_1","name":"Bella's iPhone","created_at":"2026-12-18T10:00:00Z","last_used_at":"2026-12-18T11:00:00Z"}"""))
        val renamed = client().renamePasskey("pk_1", "Bella's iPhone")
        assertCall("PATCH", "/api/me/passkeys/pk_1")
        assertEquals("""{"name":"Bella's iPhone"}""", hub.last.body!!.utf8())
        assertEquals("Bella's iPhone", renamed.name)
        assertEquals(Instant.parse("2026-12-18T11:00:00Z"), renamed.lastUsedAt)
    }

    @Test
    fun theLastPasskeyIsRefusedAsAConflict() {
        hub.enqueue(json(409, """{"error":"conflict","message":"the last passkey cannot be deleted"}"""))
        val e = hubError { client().deletePasskey("pk_1") }
        assertEquals(HubErrorCode.Conflict, e.code)
        assertCall("DELETE", "/api/me/passkeys/pk_1")
    }

    @Test
    fun deviceLinksAreListedWithoutTheirUrlAndNullIsEmpty() = runBlocking {
        hub.enqueue(json(200, """[{"id":"inv_1","created_at":"2026-12-18T10:00:00Z","expires_at":"2026-12-19T10:00:00Z"}]"""))
        val links = client().deviceLinks()
        assertCall("GET", "/api/me/device-links")
        assertEquals(listOf("inv_1"), links.map { it.id })
        assertEquals(Instant.parse("2026-12-19T10:00:00Z"), links.single().expiresAt)

        hub.enqueue(json(200, "null"))
        assertTrue(client().deviceLinks().isEmpty())
    }

    @Test
    fun aDeviceLinkIsAPostAndItsUrlIsAnsweredOnceAndNeverPrinted() = runBlocking {
        hub.enqueue(json(201, """{"id":"inv_2","url":"https://hub.example.org/join#t=SECRETDEVICE","expires_at":"2026-12-19T10:00:00Z"}"""))
        val link = client().createDeviceLink()
        assertCall("POST", "/api/me/device-links")
        assertEquals("{}", hub.last.body!!.utf8())
        assertEquals("https://hub.example.org/join#t=SECRETDEVICE", link.url)
        assertFalse(link.toString().contains("SECRETDEVICE"))
    }

    @Test
    fun theSixthDeviceLinkIsAConflictAndAWithdrawalOfOneThatIsGoneIsNotFound() {
        hub.enqueue(json(409, """{"error":"conflict","message":"withdraw a pending device link first"}"""))
        assertEquals(HubErrorCode.Conflict, hubError { client().createDeviceLink() }.code)

        hub.enqueue(json(404, """{"error":"not_found","message":"no such link"}"""))
        assertEquals(HubErrorCode.NotFound, hubError { client().deleteDeviceLink("inv_9") }.code)
        assertCall("DELETE", "/api/me/device-links/inv_9")

        hub.enqueue(noContent())
        runBlocking { client().deleteDeviceLink("inv_2") }
        assertCall("DELETE", "/api/me/device-links/inv_2")
    }

    @Test
    fun anIdThatMovesThePathIsRefusedBeforeAnythingIsSent() {
        for (id in listOf("", ".", "..")) {
            assertEquals(HubErrorCode.Invalid, hubError { client().deleteDeviceLink(id) }.code)
            assertEquals(HubErrorCode.Invalid, hubError { client().renamePasskey(id, "x") }.code)
            assertEquals(HubErrorCode.Invalid, hubError { client().deletePasskey(id) }.code)
        }
        assertEquals(0, hub.requests.size)
    }
}
