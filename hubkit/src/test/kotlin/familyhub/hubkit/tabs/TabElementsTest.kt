package familyhub.hubkit.tabs

import familyhub.hubkit.client.HubOrigin
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * The elements of tabs since family-hub v1.18.0 as a client reads them: the documents of
 * `fh:pkg/contract/tab_elements_test.go` (its refusals are the hub's checks, not a client's), and the cases of
 * `fh:ios/HubKit/Tests/HubKitTests/Tabs/TabElementsTests.swift`, both of v1.22.0.
 */
class TabElementsTest {
    private fun document(json: String): TabDocument = TabJson.document(Json.parseToJsonElement(json))

    private fun page(json: String): TabPage = TabJson.page(Json.parseToJsonElement(json))

    private fun result(json: String): TabActionResult = Json.decodeFromString(TabActionResultJson, json)

    private fun action(fields: String): TabAction =
        document("""{"version":1,"sections":[],"actions":[{"id":"a","title":"A"$fields}]}""").actions.single()

    /** `elementsTab` of the Go test. */
    private val elements = document(
        """{
          "version": 1,
          "actions": [{"id": "add", "title": "Add"}],
          "attention": {"title": "Solve the captcha on shop.example.net and tap “Done”", "subtitle": "Your assistant's request · since 12:18",
            "tone": "warning", "action": {"id": "screen", "title": "Open browser screen", "icon": "screen", "live": "l-0123456789abcdef"}},
          "sections": [
            {"id": "files", "title": "Files", "search": "Search files", "preview": 5, "rows": [
              {"id": "f1", "title": "tickets.pdf", "subtitle": "248 KB · 2 h ago", "lead": {"symbol": "file-pdf"},
               "actions": [
                 {"id": "download", "title": "Download", "icon": "download", "url": "https://hub.example.net/api/browser/public/f/t/tickets.pdf"},
                 {"id": "copy", "title": "Copy link", "icon": "copy", "copy": "https://hub.example.net/api/browser/public/f/t/tickets.pdf"},
                 {"id": "open", "title": "Open screen", "icon": "screen", "live": "l-0123456789abcdef"},
                 {"id": "delete", "title": "Delete", "icon": "trash", "style": "destructive", "confirm": "Delete it?"}]}]},
            {"id": "sites", "search": true, "rows": [{"id": "s1", "title": "shop.example.net", "lead": {"symbol": "globe"}}]},
            {"id": "plain", "search": false, "footer": "Scan the code on your phone.", "phone": {"footer": "Copy the code."},
             "rows": [{"id": "p1", "title": "Code"}]}
          ]
        }""",
    )

    @Test
    fun aDocumentWithTheElementsIsReadAndWrittenBack() {
        val attention = elements.attention!!
        assertEquals("Solve the captcha on shop.example.net and tap “Done”", attention.title)
        assertEquals("Your assistant's request · since 12:18", attention.subtitle)
        assertEquals(TabTone.Warning, attention.tone)
        assertEquals(TabAction.Kind.Live("l-0123456789abcdef"), attention.action.kind)
        assertEquals(listOf(TabSearch("Search files"), TabSearch(), null), elements.sections.map { it.search })
        assertEquals("Copy the code.", elements.sections[2].shownFooter)
        val url = "https://hub.example.net/api/browser/public/f/t/tickets.pdf"
        assertEquals(
            listOf(TabAction.Kind.Link(url), TabAction.Kind.Copy(url), TabAction.Kind.Live("l-0123456789abcdef"), null),
            elements.sections[0].rows[0].actions.map { it.kind },
        )

        val written = TabJson.write(elements)
        val sections = written.getValue("sections").jsonArray.map { it.jsonObject }
        assertEquals(JsonPrimitive("Search files"), sections[0]["search"])
        assertEquals(JsonPrimitive(true), sections[1]["search"])
        assertFalse("no search is left out", "search" in sections[2])
        assertEquals(elements, TabJson.document(written))
    }

    @Test
    fun aSearchIsTrueOrAPlaceholder() {
        fun search(value: String) = document("""{"version":1,"sections":[{"id":"s","search":$value,"rows":[]}]}""").sections.single().search
        assertEquals(TabSearch(), search("true"))
        assertEquals(TabSearch("Find"), search("\"Find\""))
        // Go refuses a number, an object and a list; here they are no search, and the tab stays.
        for (value in listOf("false", "null", "\"\"", "1", "{}", "[]")) assertNull(value, search(value))
    }

    @Test
    fun anAttentionCardHasTwoTonesAndIsLeftOutWhenItCannotBeRead() {
        fun attention(json: String) = document("""{"version":1,"sections":[],"attention":$json}""").attention
        val other = attention("""{"title":"x","tone":"accent","action":{"id":"a","title":"A"}}""")!!
        assertEquals("any other tone is a warning", TabTone.Warning, other.tone)
        assertNull("a posted action", other.action.kind)
        assertEquals(TabTone.Danger, attention("""{"title":"x","tone":"danger","action":{"id":"a","title":"A"}}""")!!.tone)
        assertNull("no action", attention("""{"title":"x"}"""))
        assertNull(attention("\"soon\""))
    }

    @Test
    fun theAppRunsACopyALinkAndALiveScreenItself() {
        val link = "https://hub.example.net/x"
        assertEquals(TabAction.Kind.Copy(link), action(""","copy":"$link"""").kind)
        assertEquals(TabAction.Kind.Link(link), action(""","url":"$link"""").kind)
        assertEquals(TabAction.Kind.Live("l-0123456789abcdef"), action(""","live":"l-0123456789abcdef"""").kind)
        assertNull("not https", action(""","url":"http://hub.example.net/x"""").kind)
        assertNull("no credentials", action(""","url":"https://user:pw@hub.example.net/x"""").kind)
        assertNull("lowercase hex only", action(""","live":"l-0123456789ABCDEF"""").kind)
        assertNull(action(""","live":"x-0123456789abcdef"""").kind)
        assertNull(action(""","live":"l-0123456789abcdef0"""").kind)
        assertNull("a form is not run here", action(""","form":"f","copy":"x"""").kind)
        assertNull("a value of another type", action(""","copy":7""").kind)
        assertNull(action("").kind)
    }

    @Test
    fun anActionsAnswerMayNameALiveScreen() {
        assertEquals(TabActionResult(toast = "Open it in the app", live = "l-0123456789abcdef"), result("""{"toast":"Open it in the app","live":"l-0123456789abcdef"}"""))
        assertNull("not a session's id", result("""{"live":"l-0123"}""").live)
        assertNull(result("""{"toast":"Done"}""").live)
        // The document of an answer is read as any other, its attention too.
        val document = TabJson.write(elements)
        assertEquals(elements, result(JsonObject(mapOf("document" to document)).toString()).document)
    }

    /** `elementsPage` of the Go test, whose hub has already dropped what is not of a block's own type. */
    @Test
    fun aPageWithACodeStepsAndKeysIsRead() {
        val blocks = page(
            """{
              "version": 1, "title": "Connect to Vault",
              "blocks": [
                {"type": "qr", "title": "Type or scan in Vault", "text": "K7QXM2PAR9TDW4HE", "caption": "K7QX M2PA R9TD W4HE"},
                {"type": "steps", "title": "How to connect", "steps": ["Open Vault on your phone.", "Scan the code."],
                 "phone": {"steps": ["Copy the code.", "Paste it in Vault."]}},
                {"type": "steps", "steps": ["Only"], "phone": {}},
                {"type": "facts", "facts": [{"label": "Browser key", "value": "YWKM KTLR HZN7 PWC2", "mono": true}, {"label": "Checked", "value": "now"}]},
                {"type": "chart", "title": "A newer block", "text": "x", "caption": "y", "steps": ["z"]},
                {"type": "qr", "caption": "no text"},
                {"type": "steps"}
              ]
            }""",
        ).blocks
        val (qr, steps, only, facts, chart) = blocks
        assertEquals(TabBlock("qr", "Type or scan in Vault", text = "K7QXM2PAR9TDW4HE", caption = "K7QX M2PA R9TD W4HE"), qr)
        assertEquals("a phone shows the phone's", listOf("Copy the code.", "Paste it in Vault."), steps.shownSteps)
        assertEquals(listOf("Only"), only.shownSteps)
        assertEquals(listOf(true, false), facts.facts.map { it.mono })
        assertEquals("an unknown type keeps its type and title", TabBlock("chart", "A newer block"), chart)
        assertEquals(listOf(true, true, true, true, false, false, false), blocks.map { it.isDrawable })
        val many = page("""{"title":"x","blocks":[{"type":"steps","steps":[${(1..12).joinToString { "\"s$it\"" }}]}]}""")
        assertEquals(TabLimits.MAX_STEPS, many.blocks.single().shownSteps.size)
    }

    @Test
    fun aFileTypeIsDrawnInItsOwnColourWhateverTheTone() {
        assertEquals(
            TabLead.Drawable.Tinted("file-pdf", TabTint(0xFF3B30, 0xFF453A)),
            TabLead.symbol("file-pdf", TabTone.Danger).drawable,
        )
        assertEquals(TabLead.Drawable.Symbol("globe", TabTone.Neutral, status = false), TabLead.symbol("globe").drawable)
        for (name in TabIcons.names) assertEquals(name, name == "file" || name.startsWith("file-"), name in TabIcons.tints)
        assertTrue(TabIcons.names.containsAll(listOf("globe", "screen", "power", "moon", "download", "share", "copy", "clock")))
        assertTrue(TabIcons.tints.keys.none(TabIcons::isStatus))
    }

    @Test
    fun aModulesPublicSubPathOpensAtOnce() {
        val origin = HubOrigin.parse("https://hub.example.net")!!
        fun opens(url: String, module: String = "browser") = TabLinks.opensAtOnce(url, origin, module)
        assertTrue(opens("https://hub.example.net/api/browser/public/f/T0k3n/tickets.pdf"))
        assertTrue(opens("https://HUB.example.net:443/api/browser/public/f/x"))
        assertFalse("another module's path", opens("https://hub.example.net/api/browser/public/f/x", "vault"))
        for (url in listOf(
            "https://hub.example.net/api/browser/publicx/f",
            "https://hub.example.net/api/browser/f/x",
            "https://other.example.net/api/browser/public/f/x",
            "https://hub.example.net:8443/api/browser/public/f/x",
            "http://hub.example.net/api/browser/public/f/x",
            "https://u:p@hub.example.net/api/browser/public/f/x",
            "https://hub.example.net/api/browser/public/../../api/me",
            "https://hub.example.net/api/browser/public/%2e%2e/api/me",
            "https://hub.example.net/api/browser/public/a%2Fb",
            "https://hub.example.net/api/browser/public/..\\..\\me",
            // A browser drops a tab and a line break from a URL: what is left here is a dot segment.
            "https://hub.example.net/api/browser/public/.\t./me",
            "https://hub.example.net/api/browser/public/.\n./me",
        )) assertFalse(url, opens(url))
    }

    @Test
    fun aLinkIsHttpsWithAHostThatShowsInAscii() {
        assertTrue(TabLinks.isHttps("HTTPS://shop.example.net/a?b#c"))
        val long = "https://shop.example.net/"
        assertTrue(TabLinks.isHttps(long.padEnd(2048, 'a')))
        for (url in listOf("shop.example.net", "http://shop.example.net", "intent://x", "https:///a", "https://%73hop.example.net/", long.padEnd(2049, 'a'))) {
            assertFalse(url.take(40), TabLinks.isHttps(url))
        }
    }
}
