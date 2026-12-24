package familyhub.hubkit.client

import familyhub.hubkit.links.LinkHost
import familyhub.hubkit.tabs.TabAction
import familyhub.hubkit.tabs.TabActionRequest
import familyhub.hubkit.tabs.TabActionStyle
import familyhub.hubkit.tabs.TabBadge
import familyhub.hubkit.tabs.TabDocument
import familyhub.hubkit.tabs.TabEmpty
import familyhub.hubkit.tabs.TabJson
import familyhub.hubkit.tabs.TabPin
import familyhub.hubkit.tabs.TabRow
import familyhub.hubkit.tabs.TabTone
import familyhub.hubkit.testing.TestHub
import familyhub.hubkit.testing.TestHub.Companion.json
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Assert.fail
import org.junit.Test

/**
 * The calls of a module's tab against a hub on MockWebServer: `aTabIsAskedInTheAppsLanguageAndDecodes` and the tab tests
 * after it of `PushTabsClientTests.swift` (`fh:ios/HubKit/Tests/HubKitTests/Push/PushTabsClientTests.swift`, family-hub
 * v1.11.0), and the pins of `TabModelsTests.swift`.
 */
class HubClientTabsTest {
    private val hub = TestHub()

    @After
    fun close() = hub.close()

    private fun client() = hub.client(signedIn = true)

    private fun assertRequest(method: String, path: String, write: Boolean) {
        val r = hub.last
        assertEquals(method, r.method)
        assertEquals(path, r.url.encodedPath)
        assertEquals("Session $tokenA", r.headers["Authorization"])
        assertEquals(if (write) "1" else null, r.headers["X-Family-Hub"])
    }

    private val document = """
        {"version":1,"title":"Notes","refresh_after":60,"future":"ignored",
         "sections":[{"id":"today","title":"Today","footer":"Swipe to delete.","rows":[
            {"id":"n1","title":"Buy milk","subtitle":"every day at 9:00","detail":"in 2 h","emoji":"🥛",
             "badge":{"text":"new","tone":"accent"},"url":"https://example.com/n1",
             "actions":[{"id":"delete","title":"Delete","style":"destructive","confirm":"Delete the note?"},
                        {"id":"done","title":"Done"}]},
            {"id":"n2","title":"Plain","badge":{"text":"?","tone":"sparkly"},"actions":[{"id":"x","title":"X","style":"loud"}]}]},
          {"id":"later","rows":null}],
         "empty":{"title":"No notes","text":"Add one from the assistant."}}
    """.trimIndent()

    @Test
    fun aTabIsAskedInTheAppsLanguageAndDecodes() = runBlocking {
        hub.enqueue(json(200, document))
        val doc = client().tab("notes", "pt-BR")
        assertRequest("GET", "/api/account/modules/notes/tab", write = false)
        assertEquals("lang=pt-BR", hub.last.url.query)

        assertEquals(1, doc.version)
        assertEquals("Notes", doc.title)
        assertEquals(60, doc.refreshAfter)
        assertEquals(listOf("today", "later"), doc.sections.map { it.id })
        assertTrue(doc.sections[1].rows.isEmpty() && doc.sections[1].title == null)
        val row = doc.sections[0].rows[0]
        assertEquals("every day at 9:00", row.subtitle)
        assertEquals("in 2 h", row.detail)
        assertEquals("🥛", row.emoji)
        assertEquals(TabBadge("new", TabTone.Accent), row.badge)
        assertEquals("https://example.com/n1", row.httpsUrl)
        assertEquals(
            listOf(TabAction("delete", "Delete", TabActionStyle.Destructive, "Delete the note?"), TabAction("done", "Done")),
            row.actions,
        )
        val plain = doc.sections[0].rows[1]
        assertEquals("an unknown tone is neutral", TabTone.Neutral, plain.badge?.tone)
        assertEquals("an unknown style is the default", TabActionStyle.Default, plain.actions[0].style)
        assertTrue(plain.url == null && plain.httpsUrl == null)
        assertEquals(TabEmpty("No notes", "Add one from the assistant."), doc.empty)
        assertFalse(doc.isEmpty)
        assertEquals(emptyList<TabAction>(), doc.actions)

        // It writes back to what it read (without the unknown field).
        assertEquals(doc, TabJson.document(TabJson.write(doc)))
    }

    @Test
    fun aRowsLinkIsHttpsOnly() {
        for (url in listOf("http://example.com", "javascript:alert(1)", "https://", "familyhub://open?hub=x", "https:///path")) {
            assertNull(url, TabRow("r", "t", url = url).httpsUrl)
        }
        assertNotNull(TabRow("r", "t", url = "HTTPS://example.com/a").httpsUrl)
        // The hub refuses a Unicode host; were one to arrive, the host shown is its punycode, never the lookalike letters.
        val lookalike = TabRow("r", "t", url = "https://ex\u0430mple.com/x")
        assertEquals("xn--exmple-4nf.com", LinkHost.ascii(lookalike.url!!))
    }

    /** What a hub newer than v1.17.1 may say: keys, a symbol, an icon and a tone this app does not know. */
    @Test
    fun aNewerHubsExtraKeysAreIgnored() = runBlocking {
        hub.enqueue(
            json(
                200,
                """{"version":1,"attention":{"x":1},"sections":[{"id":"s","title":"S","search":true,"rows":[
                    {"id":"r","title":"Row","live":{"until":"x"},"lead":{"symbol":"spaceship","tone":"glowing"},
                     "actions":[{"id":"a","title":"A","icon":"spaceship","copy":"text"}]}]}]}""",
            ),
        )
        val doc = client().tab("notes", "en")
        val row = doc.sections.single().rows.single()
        assertEquals("Row", row.title)
        assertNull(row.lead?.drawable)
        assertEquals(listOf("a"), row.actions.map { it.id })
    }

    @Test
    fun aRowsPageIsAskedByItsIdsInTheAppsLanguage() = runBlocking {
        hub.enqueue(json(200, """{"version":1,"title":"Check","blocks":[{"type":"chart"}],"edit":{"id":"e","title":"Edit","form":"f"}}"""))
        val page = client().tabPage("notes", "uk", "to:day", "n.1")
        assertRequest("GET", "/api/account/modules/notes/tab/page", write = false)
        val url = hub.last.url
        assertEquals(listOf("uk", "to:day", "n.1"), listOf("lang", "section", "row").map(url::queryParameter))
        assertEquals("Check", page.title)
        assertFalse(page.blocks.single().isDrawable)
        assertEquals("f", page.edit?.form)
    }

    @Test
    fun aGoneRowsPageIsToldFromTheHubsOtherFailures() = runBlocking {
        val cases = listOf(
            Triple(404, """{"error":"gone","message":"This task is gone."}""", HubErrorCode.Gone),
            Triple(404, """{"error":"not_found","message":"no such tab"}""", HubErrorCode.NotFound),
            Triple(502, """{"error":"upstream","module":"notes","reason":"tab"}""", HubErrorCode.Upstream),
            Triple(403, """{"error":"module_off","message":"off"}""", HubErrorCode.ModuleOff),
        )
        for ((status, body, code) in cases) {
            hub.enqueue(json(status, body))
            try {
                client().tabPage("notes", "en", "s", "r")
                fail("$code should throw")
            } catch (e: HubError) {
                assertEquals(code, e.code)
                assertEquals("$code", status == 404, e.isGone)
            }
        }
    }

    /** A `confirm` of the answer to an action (an in-place confirmation, a later task) is not read: the toast shows. */
    @Test
    fun anActionAnswerWithAConfirmationStillGivesItsToast() = runBlocking {
        hub.enqueue(json(200, """{"toast":"Sent","confirm":"ntf_0123456789abcdef"}"""))
        val result = client().tabAction("notes", "en", TabActionRequest("s", "r", "a"))
        assertEquals("Sent", result.toast)
        assertNull(result.document)
    }

    @Test
    fun theDocumentsOwnActionsAreRead() = runBlocking {
        hub.enqueue(json(200, """{"version":1,"sections":[],"actions":[{"id":"add","title":"Add","form":"note"},{"id":"all","title":"All"}]}"""))
        val doc = client().tab("notes", "en")
        assertEquals(listOf("add", "all"), doc.actions.map { it.id })
        assertEquals("note", doc.actions[0].form)
        assertEquals(TabDocument.MAX_ACTIONS, doc.actions.size)
        assertTrue(doc.isEmpty)
    }

    @Test
    fun anActionSendsItsIdsAndReadsTheNewDocument() = runBlocking {
        hub.enqueue(json(200, """{"document":$document,"toast":"Deleted"}"""))
        val result = client().tabAction("notes", "pt-BR", TabActionRequest("today", "n1", "delete"))
        assertEquals("Deleted", result.toast)
        assertEquals(2, result.document?.sections?.size)
        assertRequest("POST", "/api/account/modules/notes/tab/action", write = true)
        assertEquals("the module answers the action in the app's language too", "lang=pt-BR", hub.last.url.query)
        assertEquals("""{"action":"delete","row":"n1","section":"today"}""", hub.last.body!!.utf8())
    }

    @Test
    fun aDocumentActionIsSentWithNoSectionAndNoRow() = runBlocking {
        hub.enqueue(json(200, "{}"))
        client().tabAction("notes", "en", TabActionRequest.document("add"))
        assertEquals("""{"action":"add","row":"","section":""}""", hub.last.body!!.utf8())
    }

    @Test
    fun anActionWithoutADocumentMeansLoadAgain() = runBlocking {
        hub.enqueue(json(200, "{}"))
        val result = client().tabAction("notes", "ru", TabActionRequest("s", "r", "a"))
        assertTrue(result.document == null && result.toast == null)
    }

    @Test
    fun aRefusedActionCarriesTheModulesSentence() = runBlocking {
        hub.enqueue(json(422, """{"error":"action_refused","message":"This note is shared: ask Bella."}"""))
        try {
            client().tabAction("notes", "ru", TabActionRequest("s", "r", "delete"))
            fail("the refusal should throw")
        } catch (e: HubError) {
            assertEquals(HubErrorCode.ActionRefused, e.code)
            assertEquals(422, e.status)
            assertEquals("This note is shared: ask Bella.", e.refusal)
        }
        assertNull(HubError(HubErrorCode.Upstream, message = "x").refusal)
        assertNull("an empty sentence is no refusal", HubError(HubErrorCode.ActionRefused, 422, "").refusal)
    }

    @Test
    fun aTabsFailuresMapAsTheHubsOtherModuleRoutes() = runBlocking {
        val cases = listOf(
            Triple(502, """{"error":"upstream","module":"notes","reason":"tab"}""", HubErrorCode.Upstream),
            Triple(403, """{"error":"module_off","message":"off"}""", HubErrorCode.ModuleOff),
            Triple(404, """{"error":"not_found","message":"no"}""", HubErrorCode.NotFound),
        )
        for ((status, body, code) in cases) {
            hub.enqueue(json(status, body))
            try {
                client().tab("notes", "ru")
                fail("$code should throw")
            } catch (e: HubError) {
                assertEquals(code, e.code)
            }
        }
    }

    @Test
    fun aDocumentOfAnotherShapeIsABadAnswer() = runBlocking {
        hub.enqueue(json(200, """{"sections":[]}"""))
        try {
            client().tab("notes", "ru")
            fail("a document without a version is not one")
        } catch (e: HubError) {
            assertEquals(HubErrorCode.BadAnswer, e.code)
        }
    }

    @Test
    fun aTabPinReadsItsFields() = runBlocking {
        hub.enqueue(json(200, """{"modules":[{"id":"notes","name":"Hello notes","pinned":true},{"id":"bare"}]}"""))
        val pins = client().tabPins()
        assertRequest("GET", "/api/me/tabs", write = false)
        assertEquals(listOf(TabPin("notes", "Hello notes", true), TabPin("bare", "", false)), pins)
    }
}
