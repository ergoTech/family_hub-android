package familyhub.fakehub

import familyhub.hubkit.client.HubError
import familyhub.hubkit.client.HubErrorCode
import familyhub.hubkit.discovery.DiscoveryFetch
import familyhub.hubkit.models.SetupFieldType
import familyhub.hubkit.tabs.FormRequest
import familyhub.hubkit.tabs.TabActionRequest
import familyhub.hubkit.tabs.TabActionStyle
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Assert.fail
import org.junit.Test

/**
 * FakeHub's people-and-pages sample: `FakeHubPeopleTests` of
 * `fh:ios/HubKit/Tests/HubKitTests/Tabs/TabRedesignTests.swift` (family-hub v1.17.1).
 */
class FakeHubPeopleTest {
    private val hub = FakeHub().apply { offerPeoplePages() }
    private val edit = TabActionRequest("today", "t1", "edit")

    private fun error(block: suspend () -> Any?): HubError = runBlocking {
        try {
            block()
        } catch (e: HubError) {
            return@runBlocking e
        }
        fail("expected an error")
        throw AssertionError()
    }

    @Test
    fun discoveryAdvertisesPagesAndFormFields() = runBlocking {
        val doc = (FakeHub().discovery() as DiscoveryFetch.Document).document
        assertTrue(doc.tabPages)
        assertEquals(listOf("textarea", "emoji", "choice", "people"), doc.formFields)
        val older = FakeHub(conditions = FakeHub.Conditions(tabPages = false))
        val old = (older.discovery() as DiscoveryFetch.Document).document
        assertFalse(old.tabPages)
        assertTrue(old.formFields.isEmpty())
        older.offerPeoplePages()
        assertEquals("an older hub has no such route", HubErrorCode.NotFound, error { older.tabPage("school", "en", "today", "t1") }.code)
    }

    @Test
    fun theListHasPeopleAndPagesAndAPlusAction() = runBlocking {
        val doc = hub.tab("school", "en")
        assertEquals(listOf("today", "later"), doc.sections.map { it.id })
        val first = doc.sections[0].rows.first()
        assertTrue(first.page)
        assertEquals(listOf("alice", "bella"), first.people.map { it.id })
        assertTrue(first.people[0].me)
        assertEquals("the family's order", listOf(1, 4), first.people.map { it.color })
        val plain = doc.sections[0].rows.first { it.id == "t3" }
        assertTrue(!plain.page && plain.actions.isNotEmpty())
        assertEquals(3, doc.sections[1].rows[0].people.size)
        assertEquals(listOf("add" to "plus"), doc.actions.map { it.id to it.icon })
    }

    @Test
    fun aPageHasThePeopleTextAndFactsBlocksAndGoneIs404() = runBlocking {
        val page = hub.tabPage("school", "en", "today", "t1")
        assertEquals(listOf("people", "text", "facts"), page.blocks.map { it.type })
        assertEquals("task", page.edit?.form)
        assertEquals(TabActionStyle.Destructive, page.actions.last().style)
        // A row that is not there, one with no page, and one of another section.
        for ((section, row) in listOf("today" to "nope", "today" to "t3", "later" to "t1")) {
            val e = error { hub.tabPage("school", "en", section, row) }
            assertEquals("$section $row", HubErrorCode.Gone, e.code)
            assertTrue(e.isGone && e.status == 404)
        }
    }

    @Test
    fun anActionChangesThePageAndDoneRemovesTheRow() = runBlocking {
        val snoozed = hub.tabAction("school", "en", TabActionRequest("today", "t1", "snooze"))
        assertEquals("Snoozed", snoozed.toast)
        assertEquals("snoozed", hub.tabPage("school", "en", "today", "t1").badge?.text)
        hub.tabAction("school", "en", TabActionRequest("today", "t1", "done"))
        assertTrue(error { hub.tabPage("school", "en", "today", "t1") }.isGone)
        assertEquals(HubErrorCode.ActionRefused, error { hub.tabAction("school", "en", TabActionRequest("today", "t1", "done")) }.code)
    }

    @Test
    fun theEditFormOffersTheFamilyPerOpeningAndPrefills() = runBlocking {
        val form = hub.form("school", "task", "en", edit)
        assertEquals(
            listOf(
                SetupFieldType.Emoji, SetupFieldType.Text, SetupFieldType.Textarea, SetupFieldType.Datetime,
                SetupFieldType.People, SetupFieldType.Choice, SetupFieldType.Choice,
            ),
            form.fields.map { it.type },
        )
        val people = form.fields.first { it.key == "people" }
        assertEquals(listOf("alice", "bella", "carlos", "dana"), people.options.map { it.id })
        assertEquals("the hub sets the options' colours too", listOf(1, 4, 2, 3), people.options.map { it.color })
        val values = form.fields.associate { it.key to it.value }
        assertEquals("alice,bella", values["people"])
        assertTrue(values["emoji"] == "👧" && values["alert"] == "call")
        val new = hub.form("school", "task", "en", TabActionRequest.document("add"))
        assertEquals("alice", new.fields.first { it.key == "people" }.value)
        assertEquals("an action the row does not offer", HubErrorCode.FormRefused, error {
            hub.form("school", "task", "en", TabActionRequest("today", "t3", "edit"))
        }.code)
    }

    @Test
    fun savingSendsTheValuesAndChangesTheTask() = runBlocking {
        val values = mapOf(
            "emoji" to "🧒", "title" to "Check Carlos", "text" to "line 1\nline 2", "when" to "2026-12-12T22:00:00+01:00",
            "people" to "alice,carlos", "alert" to "none", "repeat" to "daily",
        )
        assertEquals("Saved", hub.submitForm("school", "task", "en", FormRequest(values, edit)).toast)
        val page = hub.tabPage("school", "en", "today", "t1")
        assertTrue(page.title == "Check Carlos" && page.emoji == "🧒")
        assertNull(page.badge)
        assertEquals("line 1\nline 2", page.blocks[1].text)
        assertEquals(values, hub.receivedForms().last().request.values)

        val added = hub.submitForm("school", "task", "en", FormRequest(values, TabActionRequest.document("add")))
        assertEquals("Added", added.toast)
        assertEquals(4, added.document!!.sections.first { it.id == "today" }.rows.size)
    }

    @Test
    fun theHubRefusesWhatTheNewTypesDoNotAllow() {
        fun send(vararg values: Pair<String, String>) =
            error { hub.submitForm("school", "task", "en", FormRequest(mapOf(*values), edit)) }.code
        assertEquals("not an emoji", HubErrorCode.Invalid, send("emoji" to "ab"))
        assertEquals("repeats", HubErrorCode.Invalid, send("people" to "alice,alice"))
        assertEquals("a choice is one id", HubErrorCode.Invalid, send("alert" to "call,none"))
        assertEquals("not an option", HubErrorCode.Invalid, send("alert" to "x"))
        assertEquals(HubErrorCode.Invalid, send("text" to "a".repeat(4001)))
        assertEquals("the module's own check", HubErrorCode.FormRefused, send("title" to "", "people" to "alice"))
    }
}
