package familyhub.hubkit.client

import familyhub.hubkit.icons.PngCheck
import familyhub.hubkit.icons.TestPngs
import familyhub.hubkit.models.ModuleAccess
import familyhub.hubkit.testing.TestHub
import familyhub.hubkit.testing.TestHub.Companion.html
import familyhub.hubkit.testing.TestHub.Companion.json
import familyhub.hubkit.testing.TestHub.Companion.noContent
import kotlinx.coroutines.runBlocking
import mockwebserver3.MockResponse
import okio.Buffer
import org.junit.After
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * The calls of `account/modules/{id}/...` and `account/icons` against a hub on MockWebServer: `theRequestPutsTheModeAndOnly
 * SelectedSendsPeople` and `theHubsRefusalsComeThroughAsTheirCodes` of `ModuleAccessTests.swift`
 * (`fh:ios/HubKit/Tests/HubKitTests/Models/ModuleAccessTests.swift`, family-hub v1.11.0), and the requests of
 * `HubClient.swift` for the rest.
 */
class HubClientModulesTest {
    private val hub = TestHub()

    @After
    fun close() = hub.close()

    private fun client() = hub.client(signedIn = true)

    private fun png(body: ByteArray, type: String = "image/png", status: Int = 200): MockResponse =
        MockResponse.Builder().code(status).setHeader("Content-Type", type).body(Buffer().write(body)).build()

    private fun assertWrite(method: String, path: String) {
        val r = hub.last
        assertEquals(method, r.method)
        assertEquals(path, r.url.encodedPath)
        assertEquals("1", r.headers["X-Family-Hub"])
        assertEquals("Session $tokenA", r.headers["Authorization"])
        assertNull(r.headers["Origin"])
    }

    // access

    @Test
    fun theAccessRequestPutsTheModeAndOnlySelectedSendsPeople() = runBlocking {
        hub.enqueue(json(200, """{"mode":"selected","people":["per_bob"]}"""))
        val stored = client().setModuleAccess("school", ModuleAccess.selected(listOf("per_bob")))
        assertEquals(ModuleAccess.selected(listOf("per_bob")), stored)
        assertWrite("PUT", "/api/account/modules/school/access")
        assertEquals("""{"mode":"selected","people":["per_bob"]}""", hub.last.body!!.utf8())
        assertEquals("application/json", hub.last.headers["Content-Type"]?.substringBefore(";"))

        hub.enqueue(json(200, """{"mode":"selected","people":[]}"""))
        client().setModuleAccess("a/b", ModuleAccess.selected(emptyList()))
        assertEquals("/api/account/modules/a%2Fb/access", hub.last.url.encodedPath)
        assertEquals("""{"mode":"selected","people":[]}""", hub.last.body!!.utf8())

        hub.enqueue(json(200, """{"mode":"all"}"""))
        assertEquals(ModuleAccess.All, client().setModuleAccess("school", ModuleAccess.All))
        assertEquals("""{"mode":"all"}""", hub.last.body!!.utf8())
    }

    @Test
    fun theHubsRefusalsComeThroughAsTheirCodes() {
        for ((status, code, expected) in listOf(
            Triple(400, "invalid", HubErrorCode.Invalid),
            Triple(403, "forbidden", HubErrorCode.Forbidden),
            Triple(403, "step_up_required", HubErrorCode.StepUpRequired),
            Triple(404, "not_found", HubErrorCode.NotFound),
            Triple(429, "rate_limited", HubErrorCode.RateLimited),
        )) {
            hub.enqueue(json(status, """{"error":"$code","message":"no"}"""))
            val e = hubError { client().setModuleAccess("school", ModuleAccess.All) }
            assertEquals(code, expected, e.code)
            assertEquals(status, e.status)
        }
    }

    @Test
    fun anAccessAnswerThatIsNotAnAccessIsABadAnswer() {
        hub.enqueue(json(200, """{"mode":"everyone"}"""))
        assertEquals(HubErrorCode.BadAnswer, hubError { client().setModuleAccess("school", ModuleAccess.All) }.code)
        hub.enqueue(noContent())
        assertEquals(HubErrorCode.Unreachable, hubError { client().setModuleAccess("school", ModuleAccess.All) }.code)
    }

    // tab pins

    @Test
    fun aTabPinPutsTheBooleanUnderTheSessionWithTheCsrfHeader() = runBlocking {
        hub.enqueue(noContent())
        client().setTabPin("school", true)
        assertWrite("PUT", "/api/me/tabs/school")
        assertEquals("""{"pinned":true}""", hub.last.body!!.utf8())
        assertEquals("application/json", hub.last.headers["Content-Type"]?.substringBefore(";"))

        hub.enqueue(noContent())
        client().setTabPin("a/b", false)
        assertEquals("/api/me/tabs/a%2Fb", hub.last.url.encodedPath)
        assertEquals("""{"pinned":false}""", hub.last.body!!.utf8())
    }

    @Test
    fun aTabPinTheHubRefusesComesThroughAsItsCode() {
        hub.enqueue(json(404, """{"error":"not_found","message":"no such module tab"}"""))
        assertEquals(HubErrorCode.NotFound, hubError { client().setTabPin("school", true) }.code)
        hub.enqueue(json(400, """{"error":"invalid","message":"pinned must be a boolean"}"""))
        assertEquals(HubErrorCode.Invalid, hubError { client().setTabPin("school", true) }.code)
    }

    @Test
    fun aTabPinIdThatMovesThePathIsRefusedBeforeAnythingIsSent() {
        for (id in listOf("", ".", "..")) {
            assertEquals(HubErrorCode.Invalid, hubError { client().setTabPin(id, true) }.code)
            assertEquals(id, 0, hub.requests.size)
        }
    }

    // enable, disable

    @Test
    fun enableAndDisablePostWithTheCsrfHeaderAndAnEmptyObject() = runBlocking {
        hub.enqueue(noContent())
        client().setModuleEnabled("school", true)
        assertWrite("POST", "/api/account/modules/school/enable")
        assertEquals("{}", hub.last.body!!.utf8())

        hub.enqueue(noContent())
        client().setModuleEnabled("school", false)
        assertWrite("POST", "/api/account/modules/school/disable")
    }

    @Test
    fun anIdThatMovesThePathIsRefusedBeforeAnythingIsSent() {
        for (id in listOf("", ".", "..")) {
            val e = hubError { client().setModuleEnabled(id, true) }
            assertEquals(HubErrorCode.Invalid, e.code)
            assertEquals(id, 0, hub.requests.size)
        }
        hub.enqueue(noContent())
        runBlocking { client().setModuleEnabled("a?b#c", true) }
        assertEquals("/api/account/modules/a%3Fb%23c/enable", hub.last.url.encodedPath)
    }

    // setup

    @Test
    fun setupIsReadWithAGetAndWrittenWithAPutOfValues() = runBlocking {
        hub.enqueue(json(200, """{"fields":[{"key":"login","label":"Login","type":"text","required":true,"set":false}],"configured":false}"""))
        val s = client().setup("school")
        assertEquals("GET", hub.last.method)
        assertEquals("/api/account/modules/school/setup", hub.last.url.encodedPath)
        assertNull(hub.last.headers["X-Family-Hub"])
        assertEquals("login", s.fields.single().key)

        hub.enqueue(json(200, """{"fields":[],"configured":true}"""))
        val put = client().putSetup("school", linkedMapOf("login" to "a", "password" to ""))
        assertTrue(put.configured)
        assertWrite("PUT", "/api/account/modules/school/setup")
        assertEquals("""{"values":{"login":"a","password":""}}""", hub.last.body!!.utf8())
    }

    @Test
    fun theStatusIsAGet() = runBlocking {
        hub.enqueue(json(200, """{"configured":true,"healthy":false,"detail":"down"}"""))
        val s = client().moduleStatus("photos")
        assertEquals("GET", hub.last.method)
        assertEquals("/api/account/modules/photos/status", hub.last.url.encodedPath)
        assertFalse(s.healthy)
        assertEquals("down", s.detail)
    }

    // icons

    @Test
    fun theIconListIsAGetAndNullIsEmpty() = runBlocking {
        hub.enqueue(json(200, """{"school":"98f7e2d3ca0c09d2","hello":"7f4712f6c774af28"}"""))
        assertEquals(
            mapOf("school" to "98f7e2d3ca0c09d2", "hello" to "7f4712f6c774af28"),
            client().moduleIcons(),
        )
        assertEquals("GET", hub.last.method)
        assertEquals("/api/account/icons", hub.last.url.encodedPath)
        hub.enqueue(json(200, "null"))
        assertEquals(emptyMap<String, String>(), client().moduleIcons())
    }

    @Test
    fun anIconIsFetchedByItsVersionedUrl() = runBlocking {
        hub.enqueue(png(TestPngs.school))
        val bytes = client().moduleIcon("school", "98f7e2d3ca0c09d2")
        assertArrayEquals(TestPngs.school, bytes)
        val r = hub.last
        assertEquals("GET", r.method)
        assertEquals("/api/account/icons/school", r.url.encodedPath)
        assertEquals("98f7e2d3ca0c09d2", r.url.queryParameter("v"))
        assertEquals("v=98f7e2d3ca0c09d2", r.url.encodedQuery)
        assertEquals("Session $tokenA", r.headers["Authorization"])
        assertNull(r.headers["X-Family-Hub"])
        assertEquals("application/json", r.headers["Accept"])
    }

    @Test
    fun theHashIsEscapedInTheQuery() = runBlocking {
        hub.enqueue(png(TestPngs.school))
        client().moduleIcon("school", "a&b=c d")
        assertEquals("a&b=c d", hub.last.url.queryParameter("v"))
        assertEquals(1, hub.last.url.querySize)
    }

    @Test
    fun anAnswerThatIsNotAPngIsABadAnswer() {
        hub.enqueue(png(TestPngs.school, type = "text/html"))
        val e = hubError { client().moduleIcon("school", "98f7e2d3ca0c09d2") }
        assertEquals(HubErrorCode.BadAnswer, e.code)
        hub.enqueue(png(TestPngs.school, type = "IMAGE/PNG"))
        assertArrayEquals(TestPngs.school, runBlocking { client().moduleIcon("school", "98f7e2d3ca0c09d2") })
    }

    @Test
    fun aMissingIconIsAnErrorWithItsCode() {
        hub.enqueue(json(404, """{"error":"not_found","message":"no such icon"}"""))
        assertEquals(HubErrorCode.NotFound, hubError { client().moduleIcon("school", "98f7e2d3ca0c09d2") }.code)
        hub.enqueue(html(502))
        assertEquals(HubErrorCode.Unreachable, hubError { client().moduleIcon("school", "98f7e2d3ca0c09d2") }.code)
    }

    @Test
    fun aHugeIconIsReadOnlyOneByteBeyondTheLimit() = runBlocking {
        // 20 MiB: the client takes MAX_BYTES + 1 and stops, so the check refuses it as too large and nothing is held.
        val huge = ByteArray(20 shl 20)
        hub.enqueue(png(huge))
        val bytes = client().moduleIcon("school", "98f7e2d3ca0c09d2")
        assertEquals(PngCheck.MAX_BYTES + 1, bytes.size)
        assertEquals(PngCheck.Failure.TooLarge(PngCheck.MAX_BYTES + 1), PngCheck.failure(bytes))
    }

    @Test
    fun anIconOfExactlyTheLimitIsReadWhole() = runBlocking {
        val exact = TestPngs.padTo(TestPngs.school, PngCheck.MAX_BYTES)
        hub.enqueue(png(exact))
        val bytes = client().moduleIcon("school", "98f7e2d3ca0c09d2")
        assertArrayEquals(exact, bytes)
        assertNull(PngCheck.failure(bytes))
    }

    @Test
    fun noSessionOnAnIconDropsTheSessionLikeAnyOtherCall() {
        val store = InMemorySessionStore()
        val c = hub.client(store, signedIn = true)
        hub.enqueue(json(401, """{"error":"no_session","message":"no session"}"""))
        assertEquals(HubErrorCode.NoSession, hubError { c.moduleIcon("school", "98f7e2d3ca0c09d2") }.code)
        assertNull(c.currentSession())
    }
}
