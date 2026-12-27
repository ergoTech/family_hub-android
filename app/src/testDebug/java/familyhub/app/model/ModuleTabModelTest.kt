package familyhub.app.model

import familyhub.fakehub.FakeHub
import familyhub.hubkit.client.HubApi
import familyhub.hubkit.client.HubError
import familyhub.hubkit.client.HubErrorCode
import familyhub.hubkit.tabs.TabAction
import familyhub.hubkit.tabs.TabActionRequest
import familyhub.hubkit.tabs.TabActionResult
import familyhub.hubkit.tabs.TabActionStyle
import familyhub.hubkit.tabs.TabDocument
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.async
import kotlinx.coroutines.cancelAndJoin
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.yield
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * A module tab's reads and actions on FakeHub's sample tab (the `school` module): the cases of `ModuleTabModelTests` on
 * the hub
 * (`fh:ios/FamilyHubTests/ModuleTabs/ModuleTabModelTests.swift`, family-hub v1.11.0), and the document's own actions in the
 * header.
 */
class ModuleTabModelTest {
    private var app: FamilyApp? = null

    @After
    fun tearDown() {
        app?.close()
    }

    /** The hub's client of a test: counts what reaches the tab routes and fails them when told to. */
    private class TabApi(private val fake: FakeHub) : HubApi by fake {
        val languages = mutableListOf<String>()
        var reads = 0
        var actions = 0
        var failTab: Throwable? = null
        var failTabAction: Throwable? = null
        var answerWithoutDocument = false

        /** When set, a read answers (with the document it saw) only once this is completed. */
        var gate: CompletableDeferred<Unit>? = null

        override suspend fun tab(moduleId: String, language: String): TabDocument {
            reads++
            languages += language
            failTab?.let { throw it }
            val doc = fake.tab(moduleId, language)
            gate?.await()
            return doc
        }

        override suspend fun tabAction(moduleId: String, language: String, request: TabActionRequest): TabActionResult {
            actions++
            failTabAction?.let { failTabAction = null; throw it }
            val result = fake.tabAction(moduleId, language, request)
            return if (answerWithoutDocument) result.copy(document = null, toast = null) else result
        }
    }

    private class Rig(val model: ModuleTabModel, val api: TabApi, val app: FamilyApp)

    private fun ready(language: String = "uk", now: () -> Long = System::currentTimeMillis): Rig = runBlocking {
        lateinit var api: TabApi
        val made = FamilyApp.make(stepUpFresh = true, client = { fake -> TabApi(fake).also { api = it } }).also { app = it }
        Rig(ModuleTabModel("school", "Diary", made.hub, language, now, afterConfirmation = listOf(1L, 1L)), api, made)
    }

    private fun ModuleTabModel.row(section: String, id: String): TabScreen.Row = screen!!.row(section, id)!!

    @Test
    fun theFirstReadFillsTheScreen() = runBlocking {
        val model = ready().model
        assertTrue(model.document == null && model.screen == null)
        model.load()
        val screen = model.screen!!
        assertEquals("Diary", screen.title)
        assertEquals(listOf("today", "grades", "messages"), screen.sections.map { it.id })
        assertEquals(300, model.refreshAfter)
        assertNull(model.loadError)
    }

    @Test
    fun aReadAsksInTheAppsLanguage() = runBlocking {
        val rig = ready(language = "uk")
        rig.model.load()
        assertEquals(listOf("uk"), rig.api.languages)
    }

    @Test
    fun aRecentReadIsNotRepeatedUnlessForced() = runBlocking {
        val rig = ready()
        rig.model.load()
        rig.model.load()
        assertEquals(1, rig.api.reads)
        rig.model.load(force = true)
        assertEquals(2, rig.api.reads)
    }

    @Test
    fun aReadOlderThanTenSecondsIsRepeated() = runBlocking {
        var clock = 1_000_000L
        val rig = ready(now = { clock })
        rig.model.load()
        clock += 9_999
        rig.model.load()
        assertEquals(1, rig.api.reads)
        clock += 2
        rig.model.load()
        assertEquals(2, rig.api.reads)
    }

    @Test
    fun anActionWithAQuestionWaitsForTheYes() = runBlocking {
        val rig = ready()
        val model = rig.model
        model.load()
        val message = model.row("messages", "m1")
        val delete = message.actions.first { it.id == "delete" }
        model.choose(delete, message)
        // Nothing was sent: the document is as it was, and the question is waiting.
        assertEquals(0, rig.api.actions)
        assertTrue(model.confirming?.action?.id == "delete" && model.confirming?.row?.id == "m1")
        assertEquals("Delete the message?", model.confirming?.action?.confirm)
        assertNotNull(model.screen?.row("messages", "m1"))
        model.confirm(model.confirming!!)
        assertNull(model.confirming)
        assertNull(model.screen?.row("messages", "m1"))
        assertEquals("Deleted", model.flash)
        assertNull(model.error)
    }

    @Test
    fun aCancelledQuestionSendsNothing() = runBlocking {
        val rig = ready()
        rig.model.load()
        val message = rig.model.row("messages", "m1")
        rig.model.choose(message.actions.first { it.id == "delete" }, message)
        rig.model.confirming = null
        assertEquals(0, rig.api.actions)
        assertNull(rig.model.flash)
    }

    @Test
    fun theYesSendsTheActionEvenOnceTheClosingDialogClearedTheQuestion() = runBlocking {
        val rig = ready()
        rig.model.load()
        val message = rig.model.row("messages", "m1")
        rig.model.choose(message.actions.first { it.id == "delete" }, message)
        val pending = rig.model.confirming!!
        // The dialog's dismissal clears the question as it closes, before the yes's coroutine runs.
        rig.model.confirming = null
        rig.model.confirm(pending)
        assertEquals(1, rig.api.actions)
        assertEquals(listOf(TabActionRequest("messages", "m1", "delete")), rig.app.fake.receivedTabActions())
        assertNull(rig.model.screen?.row("messages", "m1"))
    }

    @Test
    fun anActionWithoutAQuestionRunsAtOnceAndTheAnswerReplacesTheDocument() = runBlocking {
        val rig = ready()
        rig.model.load()
        val message = rig.model.row("messages", "m1")
        rig.model.choose(message.actions.first { it.id == "read" }, message)
        val after = rig.model.row("messages", "m1")
        assertTrue(after.badge == null && after.actions.none { it.id == "read" })
        assertEquals("Marked as read", rig.model.flash)
        rig.model.consumeFlash("Marked as read")
        assertNull(rig.model.flash)
    }

    @Test
    fun aRefusalShowsTheModulesSentenceAndReadsTheTabAgain() = runBlocking {
        val rig = ready()
        rig.model.load()
        val message = rig.model.row("messages", "m2")
        rig.model.perform(message.actions.first { it.id == "archive" }, message)
        val error = rig.model.error as HubError
        assertTrue(error.code == HubErrorCode.ActionRefused && error.status == 422)
        assertEquals("This action is not available in the demo.", error.refusal)
        assertNull(rig.model.flash)
        assertEquals(2, rig.api.reads)
        assertNotNull(rig.model.document)
    }

    @Test
    fun anActionOnARowThatIsGoneIsRefusedWithTheModulesWords() = runBlocking {
        val rig = ready()
        rig.model.load()
        val ghost = TabScreen.Row(id = "gone", section = "messages", title = "x")
        rig.model.perform(TabScreen.Action("delete", "Delete", isDestructive = true, confirm = null), ghost)
        assertEquals("It is already gone: refresh the tab.", (rig.model.error as HubError).refusal)
    }

    @Test
    fun aFailedActionKeepsTheDocumentAndSaysSo() = runBlocking {
        val rig = ready()
        rig.model.load()
        rig.api.failTabAction = HubError(HubErrorCode.Upstream, 502, "down")
        val message = rig.model.row("messages", "m1")
        rig.model.perform(message.actions.first { it.id == "read" }, message)
        assertEquals(HubErrorCode.Upstream, (rig.model.error as HubError).code)
        assertNotNull(rig.model.screen?.row("messages", "m1")?.badge)
        assertNull(rig.model.flash)
    }

    @Test
    fun anActionWithoutADocumentInTheAnswerReadsTheTabAgain() = runBlocking {
        val rig = ready()
        rig.model.load()
        rig.api.answerWithoutDocument = true
        val message = rig.model.row("messages", "m1")
        rig.model.perform(message.actions.first { it.id == "read" }, message)
        assertEquals(2, rig.api.reads)
        assertNull(rig.model.error)
        // The read again shows what the module did.
        assertNull(rig.model.row("messages", "m1").badge)
    }

    @Test
    fun aLinkRowShowsItsHostBeforeAnythingOpens() = runBlocking {
        val rig = ready()
        rig.model.load()
        rig.model.tap(rig.model.row("messages", "m2"))
        assertEquals("school.example.org", rig.model.linking?.host)
        assertEquals("https://school.example.org/messages/42", rig.model.linking?.url)
        rig.model.linking = null
        rig.model.tap(rig.model.row("today", "l1"))
        assertNull(rig.model.linking)
    }

    /** The host before a link opens is ASCII: a look-alike name shows as its punycode, never as the letters it imitates. */
    @Test
    fun aLinksHostShowsInAscii() {
        val model = ready().model
        fun host(url: String): String? {
            model.linking = null
            model.run(TabAction.Kind.Link(url))
            return model.linking?.host
        }
        val lookAlike = host("https://ex${Char(0x430)}mple.com/login")!!
        assertTrue(lookAlike.startsWith("xn--") && lookAlike.all { it.code < 0x80 })
        assertEquals("school.example.org", host("https://School.Example.ORG/"))
    }

    // The document's own actions

    @Test
    fun theHeaderHoldsTheDocumentsOwnActions() = runBlocking {
        val rig = ready()
        rig.model.load()
        assertEquals(listOf("add_note", "portal_login"), rig.model.screen!!.actions.map { it.id })
    }

    @Test
    fun aDocumentActionWithAFormOpensItInsteadOfBeingSent() = runBlocking {
        val rig = ready()
        rig.model.load()
        rig.model.chooseDocument(rig.model.screen!!.actions.first { it.id == "add_note" })
        val form = rig.model.openForm!!
        assertEquals("note", form.formId)
        assertEquals("Add a note", form.title)
        assertEquals(TabActionRequest.document("add_note"), form.opener)
        assertEquals(0, rig.api.actions)
        rig.model.closeForm()
        assertNull(rig.model.openForm)
    }

    @Test
    fun aRowActionWithAFormOpensItWithTheRowsIds() = runBlocking {
        val rig = ready()
        rig.model.load()
        val row = rig.model.row("messages", "m1")
        rig.model.choose(TabScreen.Action("reply", "Reply", isDestructive = false, confirm = null, form = "note"), row)
        assertEquals(TabActionRequest("messages", "m1", "reply"), rig.model.openForm?.opener)
        assertEquals(0, rig.api.actions)
    }

    @Test
    fun aDocumentActionIsSentWithNoSectionAndNoRow() = runBlocking {
        val rig = ready()
        rig.app.fake.setDocActions("school", listOf(TabAction("read_all", "Read all")))
        rig.model.load()
        rig.model.chooseDocument(rig.model.screen!!.actions.single())
        assertEquals(listOf(TabActionRequest("", "", "read_all")), rig.app.fake.receivedTabActions())
        assertEquals("All read", rig.model.flash)
        assertTrue(rig.model.screen!!.sections.flatMap { it.rows }.none { r -> r.actions.any { it.id == "read" } })
    }

    @Test
    fun aDocumentActionWithAQuestionWaitsForTheYes() = runBlocking {
        val rig = ready()
        rig.app.fake.setDocActions(
            "school",
            listOf(TabAction("read_all", "Read all", TabActionStyle.Destructive, confirm = "Mark everything read?")),
        )
        rig.model.load()
        val action = rig.model.screen!!.actions.single()
        rig.model.chooseDocument(action)
        assertEquals(0, rig.api.actions)
        assertEquals(action, rig.model.confirmingDocument)
        // The dialog clears the question as it closes; the yes still sends.
        rig.model.confirmingDocument = null
        rig.model.confirmDocument(action)
        assertEquals(1, rig.api.actions)
        assertNull(rig.model.confirmingDocument)
    }

    @Test
    fun aDocumentActionTheModuleRefusesShowsItsSentence() = runBlocking {
        val rig = ready()
        rig.app.fake.setDocActions("school", listOf(TabAction("nope", "Nope")))
        rig.model.load()
        rig.model.chooseDocument(rig.model.screen!!.actions.single())
        assertEquals("This action is not in the demo.", (rig.model.error as HubError).refusal)
    }

    // Failures

    @Test
    fun aFirstReadThatFailsIsTheErrorState() = runBlocking {
        val rig = ready()
        rig.api.failTab = HubError(HubErrorCode.Upstream, 502, "down", module = "school")
        rig.model.load()
        assertTrue(rig.model.screen == null && (rig.model.loadError as HubError).code == HubErrorCode.Upstream)
        rig.api.failTab = null
        rig.model.load()
        assertTrue(rig.model.screen != null && rig.model.loadError == null)
    }

    @Test
    fun theHubsErrorReplacesAShownDocumentButANetworkErrorDoesNot() = runBlocking {
        val rig = ready()
        rig.model.load()
        rig.api.failTab = HubError.offline()
        rig.model.load(force = true)
        assertTrue(rig.model.screen != null && rig.model.loadError == null)
        // The offline answer made the hub unreachable for the app: only a read by hand goes out now.
        rig.api.failTab = HubError(HubErrorCode.Upstream, 502, "slow")
        rig.model.load(force = true, byHand = true)
        assertTrue(rig.model.screen == null && rig.model.loadError != null)
    }

    @Test
    fun aReadThatBeganBeforeAnActionDoesNotReplaceItsAnswer() = runBlocking {
        val rig = ready()
        rig.model.load()
        val gate = CompletableDeferred<Unit>()
        rig.api.gate = gate
        // A read is out (the timer, the epoch) and has seen the document as it was.
        val slow = async { rig.model.load(force = true) }
        yield()
        rig.api.gate = null
        val message = rig.model.row("messages", "m1")
        rig.model.perform(TabScreen.Action("delete", "Delete", isDestructive = true, confirm = null), message)
        assertNull(rig.model.screen!!.row("messages", "m1"))

        gate.complete(Unit)
        slow.await()

        assertNull("the older answer is dropped", rig.model.screen!!.row("messages", "m1"))
    }

    @Test
    fun whileTheHubIsUnreachableOnlyAReadByHandGoesOut() = runBlocking {
        val rig = ready()
        rig.model.load()
        rig.api.failTab = HubError.offline()
        rig.model.load(force = true)
        val reads = rig.api.reads
        rig.model.load(force = true)
        rig.model.load()
        assertEquals("the timer and the epoch wait for the hub", reads, rig.api.reads)
        rig.api.failTab = null
        rig.model.load(force = true, byHand = true)
        assertEquals(reads + 1, rig.api.reads)
    }

    @Test
    fun aModuleSwitchedOffDropsItsTabFromTheBar() = runBlocking {
        val rig = ready()
        rig.app.hub.refreshBadges()
        assertTrue(rig.app.hub.moduleTabs!!.any { it.id == "school" })
        rig.app.fake.setModuleEnabled("school", false)
        rig.model.load()
        val code = (rig.model.loadError as HubError).code
        assertTrue(code == HubErrorCode.NotFound || code == HubErrorCode.ModuleOff)
        assertFalse(rig.app.hub.moduleTabs!!.any { it.id == "school" })
        assertNull(rig.model.document)
    }

    // A confirmation's sheet closed

    @Test
    fun aClosedConfirmationReadsTheTabAtOnceAndTwiceMore() = runBlocking {
        val rig = ready()
        rig.model.load()
        rig.model.readAfterConfirmation()
        assertEquals("no sheet was closed", 1, rig.api.reads)

        rig.closeAConfirmation()
        rig.model.readAfterConfirmation()
        assertEquals("a read under ten seconds old does not hold it back", 4, rig.api.reads)

        rig.model.readAfterConfirmation()
        assertEquals("once for each closed sheet", 4, rig.api.reads)
    }

    /** A tab opened for the first time reads anyway; one that was off the screen catches up when it is shown next. */
    @Test
    fun aTabMadeAfterTheSheetClosedHasNothingToCatchUpWith() = runBlocking {
        val rig = ready()
        rig.closeAConfirmation()
        val later = ModuleTabModel("school", "Diary", rig.app.hub, "uk")
        later.readAfterConfirmation()
        assertEquals("its first read is the usual one", 0, rig.api.reads)
        rig.model.readAfterConfirmation()
        assertEquals(3, rig.api.reads)
    }

    /** A rotation in the middle of the reads: the screen that comes back does them again. */
    @Test
    fun readsCutShortAreDoneAgain() = runBlocking {
        lateinit var api: TabApi
        val made = FamilyApp.make(stepUpFresh = true, client = { fake -> TabApi(fake).also { api = it } }).also { app = it }
        val model = ModuleTabModel("school", "Diary", made.hub, "uk", afterConfirmation = listOf(60_000L))
        Rig(model, api, made).closeAConfirmation()

        repeat(2) { turn ->
            val reads = launch { model.readAfterConfirmation() }
            while (api.reads == turn) yield()
            reads.cancelAndJoin()
        }

        assertEquals(2, api.reads)
    }

    private suspend fun Rig.closeAConfirmation() {
        app.fake.update { it.copy(confirm = true) }
        app.fake.addConfirm("cf_1", "Log in?")
        val confirms = app.hub.confirms
        confirms.open(app.fake.pendingConfirms().single())
        confirms.closeSheet()
        assertEquals(1, confirms.closedCount)
    }
}
