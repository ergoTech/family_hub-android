package familyhub.app.model

import familyhub.fakehub.FakeHub
import familyhub.fakehub.FakeHub.ElementsSample
import familyhub.hubkit.client.HubApi
import familyhub.hubkit.client.HubErrorCode
import familyhub.hubkit.client.HubError
import familyhub.hubkit.tabs.TabAction
import familyhub.hubkit.tabs.TabActionRequest
import familyhub.hubkit.tabs.TabActionResult
import familyhub.hubkit.tabs.TabLead
import familyhub.hubkit.tabs.TabSearch
import familyhub.hubkit.tabs.TabTint
import familyhub.hubkit.tabs.TabTone
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * The tab elements of family-hub v1.18.0 on FakeHub's browser sample: the cases of
 * `fh:ios/FamilyHubTests/ModuleTabs/TabElementsAppTests.swift` (family-hub v1.22.0) that have code here. A live screen has
 * no viewer yet (T10.5): the app offers the hub's web page of it.
 */
class TabElementsModelTest {
    private var app: FamilyApp? = null

    @After
    fun tearDown() {
        app?.close()
    }

    private fun ready(
        sample: ElementsSample,
        live: Boolean = true,
        client: (FakeHub) -> HubApi = { it },
    ): Pair<ModuleTabModel, FakeHub> = runBlocking {
        val made = FamilyApp.make(stepUpFresh = true, conditions = FakeHub.Conditions(live = live), client = client).also { app = it }
        made.fake.offerTabElements(sample)
        ModuleTabModel("school", "Browser", made.hub, "en", afterConfirmation = emptyList()).also { it.load() } to made.fake
    }

    private fun ModuleTabModel.row(section: String, id: String): TabScreen.Row = screen!!.row(section, id)!!

    private fun TabScreen.Row.action(id: String) = actions.first { it.id == id }

    private val live = "l-0123456789abcdef"

    @Test
    fun theScreenMapsTheNewElements() {
        val screen = ready(ElementsSample.Handoff).first.screen!!
        val attention = screen.attention!!
        assertEquals(TabTone.Warning to "Your assistant's request · since 12:18", attention.tone to attention.subtitle)
        assertEquals(TabAction.Kind.Live(live), attention.action.kind)
        val files = screen.sections.first { it.id == "files" }
        assertEquals(TabSearch("Search files"), files.search)
        val shared = files.rows.first()
        assertEquals(TabLead.Drawable.Tinted("file-pdf", TabTint(0xFF3B30, 0xFF453A)), shared.lead)
        assertEquals("download and copy", 2, shared.actions.count { it.kind != null })
        assertFalse(shared.isStatusLine)
        assertTrue("a warning badge", files.rows.first { it.id == "f5" }.isStatusLine)
        assertTrue("a status lead", screen.row("profile", "trimmed")!!.isStatusLine)
        val reset = screen.row("reset", "reset")!!
        assertTrue(reset.isDangerAction && !reset.isCallToAction && !reset.showsMore)
    }

    @Test
    fun aFreshTabWaitsForNothingAndTakesThePhonesFooter() = runBlocking {
        val (model, _) = ready(ElementsSample.Empty)
        assertNull(model.screen!!.attention)
        assertNull("nothing to reset", model.screen!!.row("reset", "reset"))
        val connect = model.row("vault", "pair")
        assertTrue(connect.isCallToAction)
        model.choose(connect.tap!!, connect)
        val vault = model.screen!!.sections.first { it.id == "vault" }
        assertEquals("Open the code, copy it and paste it in Vault: “New connection”.", vault.footer)
    }

    @Test
    fun aCopyIsHandedToTheClipboardAndNothingIsPosted() = runBlocking {
        val (model, fake) = ready(ElementsSample.Running)
        val row = model.row("files", "f1")
        model.choose(row.action("copy-link"), row)
        val copy = ModuleTabModel.Handover.Copy("${fake.origin}/api/school/public/f/T0k3n/tickets-krakow.pdf")
        assertEquals(copy, model.handover)
        assertTrue(model.consumeHandover(copy))
        assertFalse("taken once", model.consumeHandover(copy))
        assertNull(model.handover)
        assertTrue(fake.receivedTabActions().isEmpty())
    }

    @Test
    fun theModulesPublicLinkOpensAtOnceAndAnotherShowsItsHost() = runBlocking {
        val (model, fake) = ready(ElementsSample.Running)
        val row = model.row("files", "f2")
        model.choose(row.action("download"), row)
        assertEquals(ModuleTabModel.Handover.Open("${fake.origin}/api/school/public/f/T0k3n/invoice-12-2026.pdf"), model.handover)
        assertNull("no question", model.linking)
        model.consumeHandover(model.handover!!)

        model.run(TabAction.Kind.Link("https://elsewhere.example.net/file"))
        assertEquals(ModuleTabModel.PendingLink("elsewhere.example.net", "https://elsewhere.example.net/file"), model.linking)
        // The hub's own address, but not this module's public part.
        model.run(TabAction.Kind.Link("${fake.origin}/api/bank/public/f/x"))
        assertEquals("hub.example.org", model.linking?.host)
        assertNull("nothing opens before the yes", model.handover)
        assertTrue(fake.receivedTabActions().isEmpty())
    }

    @Test
    fun aLiveScreenIsNeverPostedAndIsOfferedOnTheHubsWebsite() = runBlocking {
        val (model, fake) = ready(ElementsSample.Handoff)
        model.chooseDocument(model.screen!!.attention!!.action)
        assertEquals(ModuleTabModel.LiveOffer("hub.example.org", "${fake.origin}/live/school/$live"), model.liveOffer)
        assertNull("the person decides", model.handover)
        assertTrue("nothing reaches the module", fake.receivedTabActions().isEmpty())
    }

    @Test
    fun aHubWithoutLiveScreensIsOfferedByTheTabsOwnPage() = runBlocking {
        val (model, fake) = ready(ElementsSample.Handoff, live = false)
        model.chooseDocument(model.screen!!.attention!!.action)
        assertEquals("${fake.origin}/tab/school", model.liveOffer?.url)
    }

    @Test
    fun anAnswerThatNamesALiveScreenOffersItInsteadOfTheToast() = runBlocking {
        val (model, fake) = ready(ElementsSample.Running) { hub ->
            object : HubApi by hub {
                // The real module keeps a toast for the apps that do not know `live`.
                override suspend fun tabAction(moduleId: String, language: String, request: TabActionRequest): TabActionResult =
                    hub.tabAction(moduleId, language, request).copy(toast = "Update the app to open the browser screen.")
            }
        }
        val row = model.row("session", "state")
        model.choose(row.action("open"), row)
        assertEquals(listOf(TabActionRequest("session", "state", "open")), fake.receivedTabActions())
        assertEquals("${fake.origin}/live/school/$live", model.liveOffer?.url)
        assertNull(model.flash)
    }

    @Test
    fun aPagesActionsAreRunByTheTabAndItsAnswersLiveScreenIsOffered() = runBlocking {
        val (model, fake) = ready(ElementsSample.Running) { hub ->
            object : HubApi by hub {
                override suspend fun tabAction(moduleId: String, language: String, request: TabActionRequest) =
                    TabActionResult(toast = "Update the app", live = live).also { hub.tab(moduleId, language) }
            }
        }
        val page = RowPageModel("vault", "paired", model).also { it.load() }
        page.choose(TabScreen.Action(TabAction("copy", "Copy", copy = "text")))
        assertEquals(ModuleTabModel.Handover.Copy("text"), model.handover)
        page.choose(TabScreen.Action(TabAction("site", "Site", url = "https://shop.example.net/a")))
        assertEquals("shop.example.net", model.linking?.host)
        assertTrue(fake.receivedTabActions().isEmpty() && page.running == null)

        page.choose(TabScreen.Action(TabAction("open", "Open")))
        assertEquals("${fake.origin}/live/school/$live", model.liveOffer?.url)
        assertNull(model.flash)
    }

    @Test
    fun theModuleRefusesAnActionTheAppShouldHaveRun() = runBlocking {
        // What an older app does: the fake module answers it as the real one.
        val (model, _) = ready(ElementsSample.Running)
        model.perform(TabActionRequest("files", "f1", "download"))
        assertEquals(HubErrorCode.ActionRefused, (model.error as HubError).code)
    }
}
