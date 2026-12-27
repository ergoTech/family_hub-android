package familyhub.hubkit.tabs

import familyhub.hubkit.icons.PeoplePalette
import kotlinx.serialization.SerializationException
import kotlinx.serialization.json.Json
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * Leads, previews, taps, people and the pages of rows: the cases of `TabPolishTests.swift` and `TabRedesignTests.swift`
 * (`fh:ios/HubKit/Tests/HubKitTests/Tabs/`, family-hub v1.17.1). All of them are optional: an older document reads as it
 * did.
 */
class TabPagesTest {
    private fun document(json: String): TabDocument = TabJson.document(Json.parseToJsonElement(json))

    private fun rows(json: String): List<TabRow> =
        document("""{"version":1,"sections":[{"id":"s","rows":[$json]}]}""").sections.single().rows

    private fun row(json: String): TabRow = rows(json).single()

    private fun page(json: String): TabPage = TabJson.page(Json.parseToJsonElement(json))

    @Test
    fun aDocumentWithTheNewFieldsIsRead() {
        val doc = document(
            """{"version":1,"sections":[{"id":"logins","title":"Logins","preview":4,"rows":[
              {"id":"r1","title":"shop","lead":{"monogram":"s","key":"shop.example.com"}},
              {"id":"r2","title":"done","lead":{"symbol":"done","tone":"success"}},
              {"id":"r3","title":"Connect","lead":{"symbol":"link","tone":"accent"},"tap":"pair",
               "actions":[{"id":"pair","title":"Connect","icon":"link"}]},
              {"id":"r4","title":"Shared","page":true,
               "people":[{"id":"p1","name":"Ann","color":4},{"id":"p2","name":"Bob","initial":"R","me":true}]}
            ]}]}""",
        )
        val section = doc.sections.single()
        assertEquals(4, section.preview)
        val (shop, done, connect, shared) = section.rows
        assertEquals(TabLead(monogram = "s", key = "shop.example.com"), shop.lead)
        assertEquals(TabLead.Drawable.Monogram("S", "shop.example.com"), shop.lead?.drawable)
        assertEquals(TabLead.Drawable.Symbol("done", TabTone.Success, status = true), done.lead?.drawable)
        assertEquals("pair", connect.tap)
        assertEquals(TabLead.Drawable.Symbol("link", TabTone.Accent, status = false), connect.lead?.drawable)
        assertEquals("link", connect.actions.single().icon)
        assertTrue(shared.page && !connect.page)
        assertEquals(listOf(4, null), shared.people.map { it.color })
        assertEquals(listOf(4, PeoplePalette.index("p2")), shared.people.map { it.colorIndex })
        assertEquals(listOf("A", "R"), shared.people.map { it.displayInitial })
        assertEquals(listOf(false, true), shared.people.map { it.me })
        // It writes back to what it read.
        assertEquals(doc, TabJson.document(TabJson.write(doc)))
    }

    @Test
    fun anOlderDocumentReadsAsBefore() {
        val doc = document(
            """{"version":1,"sections":[{"id":"s","title":"Today","rows":[
              {"id":"r1","title":"Milk","emoji":"🥛","detail":"9:00","actions":[{"id":"done","title":"Done"}],
               "people":[{"id":"alice","name":"Alice"}]}]}]}""",
        )
        val row = doc.sections.single().rows.single()
        assertEquals(0, doc.sections.single().preview)
        assertTrue(row.lead == null && row.tap == null && !row.page && row.emoji == "🥛")
        assertEquals(PeoplePalette.index("alice"), row.people.single().colorIndex)
        val again = TabJson.write(doc).toString()
        for (key in listOf("preview", "lead", "tap", "page", "color", "icon", "me")) assertFalse(key, "\"$key\"" in again)
        assertTrue(row("""{"id":"r","title":"T","people":null}""").people.isEmpty())
    }

    @Test
    fun aLeadTheAppCannotDrawIsNone() {
        assertNull(TabLead.symbol("rocket-of-a-newer-hub").drawable)
        assertNull(TabLead().drawable)
        // A monogram wins over a symbol (the hub allows one), and keeps at most two characters.
        assertEquals(TabLead.Drawable.Monogram("AB", null), TabLead(symbol = "key", monogram = "abc").drawable)
        // A letter keeps its combining mark: two characters, three code points.
        assertEquals(TabLead.Drawable.Monogram("E\u0301X", null), TabLead.monogram("e\u0301xy").drawable)
        // An unknown tone is neutral; a lead of another shape is dropped, not the row.
        assertEquals(TabTone.Neutral, row("""{"id":"r","title":"t","lead":{"symbol":"key","tone":"sparkly"}}""").lead?.tone)
        val broken = row("""{"id":"r","title":"t","lead":"key","emoji":"🔑"}""")
        assertTrue(broken.lead == null && broken.emoji == "🔑")
    }

    @Test
    fun aPreviewThatIsNotOneIsNone() {
        fun preview(value: String) = document("""{"version":1,"sections":[{"id":"s","preview":$value,"rows":[]}]}""").sections.single().preview
        assertEquals(0, preview("-3"))
        assertEquals(0, preview("\"all\""))
        assertEquals(0, preview("null"))
        assertEquals(7, preview("7"))
    }

    @Test
    fun aPersonsColourIsTheHubsElseTheHash() {
        assertEquals(4, TabPerson("alice", "A", color = 4).colorIndex)
        assertEquals(7, TabPerson("alice", "A").colorIndex)
        assertEquals("out of the palette", 7, TabPerson("alice", "A", color = 9).colorIndex)
        assertNull(row("""{"id":"r","title":"T","people":[{"id":"p","name":"P","color":"red"}]}""").people.single().color)
    }

    @Test
    fun theInitialIsTheGivenOneElseTheNamesFirstLetterUpperCased() {
        assertEquals("Є", TabPerson("a", "євген").displayInitial)
        assertEquals("Z", TabPerson("a", "Alice", initial = "Z").displayInitial)
        assertEquals("?", TabPerson("a", "").displayInitial)
        assertEquals("B", FormOption("b", "bella").displayInitial)
        assertEquals(4, FormOption("alice", "Alice", color = 4).colorIndex)
        assertEquals(7, FormOption("alice", "Alice").colorIndex)
    }

    @Test
    fun aPageReadsItsBlocksAndKeepsWhatItDoesNotKnowOutOfSight() {
        val page = page(
            """{"version":1,"emoji":"👧","title":"Check","subtitle":"today, 21:15","badge":{"text":"call","tone":"accent"},
             "blocks":[{"type":"people","title":"For","people":[{"id":"alice","name":"You"}]},
                       {"type":"text","title":"Text","text":"a\nb"},
                       {"type":"facts","facts":[{"label":"Next","value":"today"}]},
                       {"type":"chart","title":"?","text":{"of":"a newer hub"},"facts":7},{"type":"text"}],
             "actions":[{"id":"done","title":"Done"},{"id":"del","title":"Delete","style":"destructive","confirm":"Sure?"}],
             "edit":{"id":"edit","title":"Edit","form":"task"},"lead":{"symbol":"laptop"},"steps":["of a newer hub"]}""",
        )
        assertTrue(page.title == "Check" && page.emoji == "👧" && page.badge?.tone == TabTone.Accent)
        assertEquals(
            listOf(TabBlock.Kind.People, TabBlock.Kind.Text, TabBlock.Kind.Facts, null, TabBlock.Kind.Text),
            page.blocks.map { it.kind },
        )
        assertEquals(listOf(true, true, true, false, false), page.blocks.map { it.isDrawable })
        assertEquals("a\nb", page.blocks[1].text)
        assertEquals(TabFact("Next", "today"), page.blocks[2].facts.single())
        assertEquals(TabActionStyle.Destructive, page.actions[1].style)
        assertEquals("task", page.edit?.form)
        assertEquals(TabLead.Drawable.Symbol("laptop", TabTone.Neutral, status = false), page.lead?.drawable)
        assertThrows(SerializationException::class.java) { page("""{"version":1}""") }
    }

    @Test
    fun onlyAPlainFirstActionIsTinted() {
        val done = TabAction("done", "Done")
        val reset = TabAction("reset", "Forget", confirm = "Forget?")
        val delete = TabAction("delete", "Delete", TabActionStyle.Destructive)
        fun tints(vararg actions: TabAction) = TabPage(title = "P", actions = actions.toList()).tintsFirstAction
        assertTrue(tints(done, delete))
        assertFalse("a careful first action", tints(reset, done))
        assertFalse("a destructive first action", tints(delete, done))
        assertFalse(tints())
    }
}
