package familyhub.app.model

import familyhub.hubkit.tabs.TabAction
import familyhub.hubkit.tabs.TabActionStyle
import familyhub.hubkit.tabs.TabBadge
import familyhub.hubkit.tabs.TabDocument
import familyhub.hubkit.tabs.TabEmpty
import familyhub.hubkit.tabs.TabRow
import familyhub.hubkit.tabs.TabSection
import familyhub.hubkit.tabs.TabTone
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * A tab's screen: the document mapped to what is drawn. The mapping cases of `ModuleTabModelTests`
 * (`fh:ios/FamilyHubTests/ModuleTabs/ModuleTabModelTests.swift`, family-hub v1.11.0).
 */
class TabScreenTest {
    private val full = TabDocument(
        title = "Diary of Dana",
        sections = listOf(
            TabSection(
                id = "today", title = "Today", footer = "Updated at 8:00",
                rows = listOf(
                    TabRow(
                        id = "r1", title = "Maths", subtitle = "Room 12", detail = "8:00", emoji = "📐",
                        badge = TabBadge("Moved", TabTone.Warning), url = "https://school.example.org/a/1",
                        actions = listOf(
                            TabAction("read", "Read"),
                            TabAction("delete", "Delete", TabActionStyle.Destructive, confirm = "Delete it?"),
                        ),
                    ),
                    TabRow(id = "r2", title = "Plain"),
                ),
            ),
            TabSection(id = "bare", rows = listOf(TabRow(id = "r1", title = "Same id, other section"))),
        ),
        empty = TabEmpty("All quiet", "Nothing new."),
        refreshAfter = 60,
    )

    @Test
    fun everyFieldOfTheDocumentReachesTheScreen() {
        val screen = TabScreen.of(full, "Diary")
        assertEquals("Diary of Dana", screen.title)
        assertEquals(TabScreen.Empty("All quiet", "Nothing new."), screen.empty)
        assertFalse(screen.isEmpty)
        assertEquals(listOf("today", "bare"), screen.sections.map { it.id })
        val today = screen.sections[0]
        assertTrue(today.header == "Today" && today.footer == "Updated at 8:00")
        assertTrue(screen.sections[1].header == null && screen.sections[1].footer == null)
        val row = today.rows[0]
        assertTrue(row.id == "r1" && row.section == "today")
        assertTrue(row.title == "Maths" && row.subtitle == "Room 12" && row.detail == "8:00" && row.emoji == "📐")
        assertEquals(TabScreen.Badge("Moved", TabTone.Warning), row.badge)
        assertTrue(row.url == "https://school.example.org/a/1" && row.host == "school.example.org")
        assertEquals(listOf("read", "delete"), row.actions.map { it.id })
        assertEquals(listOf(false, true), row.actions.map { it.isDestructive })
        assertEquals(listOf(null, "Delete it?"), row.actions.map { it.confirm })
        assertEquals(listOf("read"), row.leadingActions.map { it.id })
        assertEquals(listOf("delete"), row.trailingActions.map { it.id })
        val plain = today.rows[1]
        assertTrue(plain.subtitle == null && plain.detail == null && plain.emoji == null && plain.badge == null)
        assertTrue(plain.url == null && plain.host == null && plain.actions.isEmpty())
    }

    /** The host before a link opens is ASCII: a look-alike name shows as its punycode, never as the letters it imitates. */
    @Test
    fun aLinksHostShowsInAscii() {
        val lookAlike = TabScreen.Row(id = "r", section = "s", title = "t", url = "https://exаmple.com/login")
        val host = lookAlike.host!!
        assertTrue(host.startsWith("xn--") && host != "example.com" && host.all { it.code < 0x80 })
        assertEquals("school.example.org", TabScreen.Row(id = "r", section = "s", title = "t", url = "https://School.Example.ORG/").host)
    }

    @Test
    fun theTitleIsTheLabelWhenTheDocumentHasNone() {
        val doc = TabDocument(sections = listOf(TabSection("s", rows = listOf(TabRow("r", "T")))))
        assertEquals("Diary", TabScreen.of(doc, "Diary").title)
    }

    @Test
    fun aDocumentWithoutRowsIsEmptyEvenWithSections() {
        val screen = TabScreen.of(TabDocument(sections = listOf(TabSection("s", rows = emptyList()))), "Diary")
        assertTrue(screen.isEmpty && screen.empty == null)
        assertTrue(TabScreen.of(TabDocument(sections = emptyList()), "Diary").isEmpty)
    }

    @Test
    fun everyToneSurvivesTheMapping() {
        val rows = TabTone.entries.map { TabRow(it.wire, "T", badge = TabBadge("b", it)) }
        val screen = TabScreen.of(TabDocument(sections = listOf(TabSection("s", rows = rows))), "L")
        assertEquals(TabTone.entries.toList(), screen.sections[0].rows.mapNotNull { it.badge?.tone })
    }

    @Test
    fun onlyAnHttpsLinkMakesALinkRow() {
        fun url(text: String): String? =
            TabScreen.of(TabDocument(sections = listOf(TabSection("s", rows = listOf(TabRow("r", "T", url = text))))), "L")
                .sections[0].rows[0].url
        assertEquals("https://example.com/x", url("https://example.com/x"))
        assertNull(url("http://example.com/x"))
        assertNull(url("javascript:alert(1)"))
        assertNull(url("https:///path"))
        assertNull(url("familyhub://open?hub=x"))
    }

    @Test
    fun aModulesTextIsNeverMarkup() {
        // The screen holds the text as it is: Markdown, HTML and links stay characters (the view draws it as it is).
        val text = "**bold** <b>x</b> [a](https://evil.example.com)"
        val doc = TabDocument(
            title = text,
            sections = listOf(
                TabSection(
                    "s", title = text,
                    rows = listOf(TabRow("r", text, subtitle = text, detail = text, badge = TabBadge(text))),
                ),
            ),
        )
        val screen = TabScreen.of(doc, "L")
        assertTrue(screen.title == text && screen.sections[0].header == text)
        assertTrue(screen.sections[0].rows[0].title == text && screen.sections[0].rows[0].subtitle == text)
    }

    @Test
    fun theHeaderHoldsNoMoreThanTheContractsTwoActions() {
        val actions = List(3) { TabAction("a$it", "A$it") }
        val screen = TabScreen.of(TabDocument(sections = emptyList(), actions = actions), "L")
        assertEquals(listOf("a0", "a1"), screen.actions.map { it.id })
    }

    @Test
    fun anActionWithAFormAsksNothingFirst() {
        // The hub refuses `confirm` next to `form`; if a module sent both, the form is the question.
        val action = TabScreen.Action(TabAction("add", "Add", confirm = "Sure?", form = "note"))
        assertEquals("note", action.form)
        assertNull(action.confirm)
    }
}
