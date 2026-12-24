package familyhub.app.model

import familyhub.fakehub.FakeHub
import familyhub.hubkit.client.HubApi
import familyhub.hubkit.client.HubError
import familyhub.hubkit.client.HubErrorCode
import familyhub.hubkit.tabs.TabActionRequest
import familyhub.hubkit.tabs.TabActionResult
import familyhub.hubkit.tabs.TabDocument
import familyhub.hubkit.tabs.TabPage
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.async
import kotlinx.coroutines.cancelAndJoin
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import kotlinx.coroutines.yield
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * A row's page on FakeHub's people-and-pages sample: the page cases of `TabRedesignAppTests.swift`
 * (`fh:ios/FamilyHubTests/ModuleTabs/`, family-hub v1.17.1), and what the reads and the failures leave on screen.
 */
class RowPageModelTest {
    private var app: FamilyApp? = null

    @After
    fun tearDown() {
        app?.close()
    }

    /** Fails or holds the page's reads when told to. */
    private class PageApi(private val fake: FakeHub) : HubApi by fake {
        var pages = 0
        var tabs = 0
        var fail: Throwable? = null

        /** When set, a read answers (with the page it saw) only once this is completed. */
        var gate: CompletableDeferred<Unit>? = null

        /** The same for the reads of the tab. */
        var tabGate: CompletableDeferred<Unit>? = null

        /** Fails the next action. */
        var failAction: Throwable? = null

        override suspend fun tab(moduleId: String, language: String): TabDocument {
            tabs++
            tabGate?.await()
            return fake.tab(moduleId, language)
        }

        override suspend fun tabAction(moduleId: String, language: String, request: TabActionRequest): TabActionResult {
            gate?.await()
            failAction?.let { throw it }
            return fake.tabAction(moduleId, language, request)
        }

        override suspend fun tabPage(moduleId: String, language: String, section: String, row: String): TabPage {
            pages++
            fail?.let { throw it }
            val page = fake.tabPage(moduleId, language, section, row)
            gate?.await()
            return page
        }
    }

    private lateinit var api: PageApi
    private lateinit var list: ModuleTabModel

    private fun page(row: String = "t1", section: String = "today", conditions: FakeHub.Conditions = FakeHub.Conditions()): RowPageModel =
        runBlocking {
            val made = FamilyApp.make(stepUpFresh = true, conditions = conditions, client = { fake -> PageApi(fake).also { api = it } })
            app = made
            made.fake.offerPeoplePages()
            list = ModuleTabModel("school", "Diary", made.hub, "en")
            list.load()
            RowPageModel(section, row, list).also { it.load() }
        }

    private fun RowPageModel.action(id: String) = TabScreen.Action(page!!.actions.first { it.id == id })

    @Test
    fun theHubsDiscoveryGatesThePages() {
        page()
        assertTrue(list.screen!!.row("today", "t1")!!.page)
        assertFalse(list.screen!!.row("today", "t3")!!.page)
        app?.close()
        page(conditions = FakeHub.Conditions(tabPages = false))
        assertFalse("an older hub", list.screen!!.row("today", "t1")!!.page)
    }

    @Test
    fun anActionRefreshesTheListAndThePageAndAGoneRowEndsThePage() = runBlocking {
        val model = page()
        assertEquals("Check Bella's homework", model.page?.title)
        model.choose(model.action("snooze"))
        assertEquals("snoozed", model.page?.badge?.text)
        assertEquals("the list behind took the answer", "snoozed", list.screen!!.row("today", "t1")?.badge?.text)
        assertEquals("Snoozed", list.flash)
        assertNull(model.running)

        model.choose(model.action("delete"))
        val asked = model.confirming!!
        assertEquals("Delete this task?", asked.confirm)
        assertEquals("nothing before the yes", listOf("snooze"), app!!.fake.receivedTabActions().map { it.action })
        val reads = api.tabs
        model.confirm(asked)
        assertTrue("the row is gone: the screen goes back", model.gone)
        assertNull(list.screen!!.row("today", "t1"))
        assertEquals("and the tab is read again", reads + 1, api.tabs)
        assertEquals("the list says it", "Deleted", list.flash)
    }

    @Test
    fun aRowGoneMeanwhileEndsThePageWithTheModulesSentenceOnTheList() = runBlocking {
        val model = page()
        val snooze = model.action("snooze")
        app!!.fake.tabAction("school", "en", TabActionRequest("today", "t1", "done"))
        model.choose(snooze)
        assertTrue(model.gone)
        assertNull(model.error)
        assertEquals("This is no longer there: reload the tab.", (list.error as HubError).refusal)
        assertNull(list.screen!!.row("today", "t1"))
    }

    /** The read that finds the row gone runs with the page's screen, which leaves at once: the tab's read must not go with it. */
    @Test
    fun theTabIsReadAgainEvenWhenTheGonePagesScreenHasLeft() = runBlocking {
        val model = page()
        app!!.fake.tabAction("school", "en", TabActionRequest("today", "t1", "done"))
        val gate = CompletableDeferred<Unit>()
        api.tabGate = gate
        val screen = launch { model.load() }
        while (!model.gone) yield()
        screen.cancelAndJoin()
        gate.complete(Unit)
        withTimeout(5_000) { while (list.screen!!.row("today", "t1") != null) yield() }
    }

    @Test
    fun anActionThatFailsAfterThePageWasLeftIsToldOnTheList() = runBlocking {
        val model = page()
        val snooze = model.action("snooze")
        val gate = CompletableDeferred<Unit>()
        api.gate = gate
        api.failAction = HubError(HubErrorCode.Upstream, 502, "down", module = "school")
        val action = launch { model.choose(snooze) }
        while (model.running == null) yield()
        model.close()
        val reads = api.pages
        gate.complete(Unit)
        action.join()
        assertNull(model.error)
        assertEquals(HubErrorCode.Upstream, (list.error as HubError).code)
        assertEquals("a page that was left is not read", reads, api.pages)
    }

    @Test
    fun aRefusalAfterThePageWasLeftReadsTheTabAgain() = runBlocking {
        val model = page()
        val snooze = model.action("snooze")
        val gate = CompletableDeferred<Unit>()
        api.gate = gate
        val action = launch { model.choose(snooze) }
        while (model.running == null) yield()
        app!!.fake.tabAction("school", "en", TabActionRequest("today", "t1", "done"))
        model.close()
        gate.complete(Unit)
        action.join()
        assertEquals("This is no longer there: reload the tab.", (list.error as HubError).refusal)
        assertNull(list.screen!!.row("today", "t1"))
    }

    @Test
    fun aRowWithoutAPageIsGoneAtOnce() {
        val model = page(row = "t3")
        assertTrue(model.gone && model.page == null && model.loadError == null)
    }

    @Test
    fun aFailedReadIsTheErrorStateAtFirstAndAnAlertOverAShownPage() = runBlocking {
        val model = page()
        api.fail = HubError(HubErrorCode.Upstream, 502, "down", module = "school")
        model.load()
        assertTrue(model.page != null && model.error != null && model.loadError == null && !model.gone)

        val fresh = RowPageModel("today", "t2", list)
        fresh.load()
        assertTrue(fresh.page == null && fresh.loadError != null && fresh.error == null)
        api.fail = null
        fresh.load()
        assertTrue(fresh.page != null && fresh.loadError == null)
    }

    @Test
    fun withoutTheNetworkAShownPageStays() = runBlocking {
        val model = page()
        api.fail = HubError.offline()
        model.load()
        assertTrue(model.page != null && model.error == null && !model.gone)
        val reads = api.pages
        model.load()
        assertEquals("only a read by hand goes out now", reads, api.pages)
        api.fail = null
        model.load(byHand = true)
        assertEquals(reads + 1, api.pages)
    }

    @Test
    fun aReadThatBeganBeforeAnActionDoesNotReplaceItsPage() = runBlocking {
        val model = page()
        val gate = CompletableDeferred<Unit>()
        api.gate = gate
        val slow = async { model.load() }
        while (api.pages < 2) yield()
        api.gate = null
        model.choose(model.action("snooze"))
        assertEquals("snoozed", model.page?.badge?.text)
        gate.complete(Unit)
        slow.await()
        assertEquals("the older answer is dropped", "snoozed", model.page?.badge?.text)
    }

    @Test
    fun theEditFormIsPrefilledAndItsAnswerRefreshesThePage() = runBlocking {
        val model = page()
        model.edit()
        val form = model.openForm!!
        form.load()
        assertEquals("emoji" to "title", form.headerFields?.let { it.first.key to it.second.key })
        assertTrue(form.values["emoji"] == "👧" && form.values["people"] == "alice,bella" && form.values["alert"] == "call")
        val people = form.fields.first { it.key == "people" }
        assertEquals(listOf("alice", "bella", "carlos", "dana"), form.options(people).map { it.id })
        for (id in listOf("dana", "bella", "alice", "alice")) form.toggle(id, people)
        assertEquals("in the options' order", "alice,dana", form.values["people"])
        form.toggle("alice", people)
        form.toggle("dana", people)
        assertTrue("a required people field needs one", form.values["people"] == "" && !form.canSubmit)
        form.toggle("carlos", people)
        assertTrue(form.canSubmit)

        model.finish(form, form.submit())
        assertNull(model.openForm)
        assertEquals(listOf("Carlos"), model.page!!.blocks.first().people.map { it.name })
        assertEquals(listOf("carlos"), list.screen!!.row("today", "t1")!!.people.map { it.id })
        assertEquals("Saved", list.flash)
        assertNotNull(model.page?.edit)
    }
}
