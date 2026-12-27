package familyhub.app.model

import familyhub.app.ui.tabs.metaText
import familyhub.hubkit.tabs.TabAction
import familyhub.hubkit.tabs.TabActionStyle
import familyhub.hubkit.tabs.TabBadge
import familyhub.hubkit.tabs.TabDocument
import familyhub.hubkit.tabs.TabEmpty
import familyhub.hubkit.tabs.TabLead
import familyhub.hubkit.tabs.TabPerson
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
        assertEquals("https://school.example.org/a/1", row.url)
        assertEquals(listOf("read", "delete"), row.actions.map { it.id })
        assertEquals(listOf(false, true), row.actions.map { it.isDestructive })
        assertEquals(listOf(null, "Delete it?"), row.actions.map { it.confirm })
        assertEquals(listOf("read"), row.leadingActions.map { it.id })
        assertEquals(listOf("delete"), row.trailingActions.map { it.id })
        val plain = today.rows[1]
        assertTrue(plain.subtitle == null && plain.detail == null && plain.emoji == null && plain.badge == null)
        assertTrue(plain.url == null && plain.actions.isEmpty())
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

    // Taps, previews, menus and people (`TabPolishAppTests.swift` and `TabRedesignAppTests.swift`, family-hub v1.17.1)

    private val done = TabAction("done", "Done", icon = "checkmark")
    private val pair = TabAction("pair", "Connect", icon = "link")
    private val delete = TabAction("delete", "Delete", TabActionStyle.Destructive, confirm = "Delete?", icon = "trash")
    private val edit = TabAction("edit", "Edit", form = "f")

    private fun section(vararg rows: TabRow, preview: Int = 0, pages: Boolean = true): TabScreen.Section =
        TabScreen.of(TabDocument(sections = listOf(TabSection("s", rows = rows.toList(), preview = preview))), "Tab", pages).sections[0]

    @Test
    fun aRowsTapFollowsItsPageLinkTapOrMenu() {
        val rows = section(
            TabRow("page", "P", actions = listOf(done), page = true, url = "https://example.com/x"),
            TabRow("link", "L", url = "https://example.com/x", actions = listOf(done)),
            TabRow("tap", "T", actions = listOf(pair), lead = TabLead.symbol("link", TabTone.Accent), tap = "pair"),
            TabRow("menu", "M", actions = listOf(done, delete)),
            TabRow("none", "N"),
        ).rows
        assertEquals(
            listOf(
                TabScreen.Row.Routing.Page, TabScreen.Row.Routing.Link, TabScreen.Row.Routing.Tap(TabScreen.Action(pair)),
                TabScreen.Row.Routing.Menu, TabScreen.Row.Routing.None,
            ),
            rows.map { it.routing },
        )
    }

    @Test
    fun aTapNeverGoesWithAPageOrALinkAndMustNameAnAction() {
        val rows = section(
            TabRow("a", "A", actions = listOf(pair), page = true, tap = "pair"),
            TabRow("b", "B", url = "https://example.com", actions = listOf(pair), tap = "pair"),
            TabRow("c", "C", actions = listOf(pair), tap = "missing"),
        ).rows
        assertTrue(rows.all { it.tap == null })
        assertEquals("an unknown tap falls back to the menu", TabScreen.Row.Routing.Menu, rows[2].routing)
        // Without the hub's pages, the page is ignored and the tap stands.
        val older = section(TabRow("a", "A", actions = listOf(pair), page = true, tap = "pair"), pages = false).rows.single()
        assertTrue(!older.page && older.tap?.id == "pair")
    }

    @Test
    fun theMoreButtonShowsOnlyWhereItAddsSomething() {
        val rows = section(
            TabRow("menu", "M", actions = listOf(done, delete)),
            TabRow("soleTap", "T", actions = listOf(pair), tap = "pair"),
            TabRow("tapAndMore", "T2", actions = listOf(pair, delete), tap = "pair"),
            TabRow("page", "P", actions = listOf(done), page = true),
            TabRow("link", "L", url = "https://example.com", actions = listOf(done)),
            TabRow("bare", "B"),
        ).rows
        assertEquals(listOf(true, false, true, false, false, false), rows.map { it.showsMore })
    }

    @Test
    fun aCallToActionIsATapWithAnAccentLead() {
        val rows = section(
            TabRow("cta", "Connect", actions = listOf(pair), lead = TabLead.symbol("link", TabTone.Accent), tap = "pair"),
            TabRow("plain", "Connect", actions = listOf(pair), lead = TabLead.symbol("link"), tap = "pair"),
            TabRow("noTap", "Connect", actions = listOf(pair), lead = TabLead.symbol("link", TabTone.Accent)),
        ).rows
        assertEquals(listOf(true, false, false), rows.map { it.isCallToAction })
    }

    @Test
    fun theStartSwipeHoldsTheFirstPlainActionAndTheMenuPutsDestructiveLast() {
        val row = section(TabRow("r", "R", actions = listOf(delete, done, edit))).rows.single()
        assertEquals(listOf("done"), row.leadingActions.map { it.id })
        assertEquals(listOf("delete"), row.trailingActions.map { it.id })
        assertEquals(listOf("done", "edit"), row.plainActions.map { it.id })
        assertEquals("checkmark", row.plainActions[0].icon)
        assertNull("an icon this app does not know", TabScreen.Action(TabAction("x", "X", icon = "rocket")).icon)
    }

    @Test
    fun aSectionFoldsWhenItsPreviewHidesMoreThanOneRow() {
        for ((preview, count, shown) in listOf(Triple(0, 9, 9), Triple(4, 5, 5), Triple(4, 6, 4), Triple(3, 5, 3), Triple(3, 4, 4))) {
            val folded = section(*Array(count) { TabRow("r$it", "Row $it") }, preview = preview)
            assertEquals("$preview of $count", shown, folded.shownRows.size)
            assertEquals("$preview of $count", shown < count, folded.foldsRows)
            assertEquals("the section's page has them all", count, folded.rows.size)
        }
    }

    @Test
    fun theSectionsSearchMatchesTitleSubtitleAndDetail() {
        val searched = section(
            TabRow("a", "greenmarket.example", subtitle = "shop.greenmarket.example"),
            TabRow("b", "Bank", detail = "16 min ago"),
            TabRow("c", "Caf\u00e9 Cr\u00e8me", subtitle = "Paris"),
        )
        fun found(query: String) = searched.rowsMatching(query).map { it.id }
        assertEquals(listOf("a", "b", "c"), found(" "))
        assertEquals(listOf("a"), found("SHOP"))
        assertEquals(listOf("b"), found("16 min"))
        assertEquals("case and accents do not matter", listOf("c"), found(" cafe creme "))
        assertTrue(found("nothing").isEmpty())
    }

    @Test
    fun aScreenKeepsTheContractsEightPeople() {
        val people = List(10) { TabPerson("p$it", "P$it") }
        assertEquals(8, section(TabRow("r", "T", people = people)).rows.single().people.size)
    }

    @Test
    fun aLeadOfANewerHubLeavesTheEmoji() {
        val row = section(TabRow("r", "T", emoji = "🔑", lead = TabLead.symbol("rocket"))).rows.single()
        assertTrue(row.lead == null && row.emoji == "🔑")
    }

    /** `metaLinesSplitAtTheirDots` of the iPhone's tests, whose own layout breaks a line before a dot and drops it. */
    @Test
    fun noLineUnderATitleCanStartWithADot() {
        val dot = "${Char(0xA0)}· "
        assertEquals("248 KB${dot}2 h ago", metaText(null, "248 KB · 2 h ago").text)
        val both = metaText("8:00", "248 KB · 2 h ago").text
        assertEquals(2, Regex(Regex.escape(dot)).findAll(both).count())
        assertFalse(both.contains(" ·"))
        assertEquals("only a dot between two spaces", "Our family·since 12:10", metaText(null, "Our family·since 12:10").text)
    }
}
