package familyhub.app.model

import familyhub.app.R
import familyhub.fakehub.FakeHub
import familyhub.fakehub.Scenario
import familyhub.hubkit.auth.PasskeyError
import familyhub.hubkit.client.HubApi
import familyhub.hubkit.client.HubError
import familyhub.hubkit.client.HubErrorCode
import familyhub.hubkit.models.Account
import familyhub.hubkit.models.AccountConnection
import familyhub.hubkit.models.AccountModule
import familyhub.hubkit.models.LeavingModule
import familyhub.hubkit.models.PersonRef
import familyhub.hubkit.models.ResourceRef
import familyhub.hubkit.models.SetupState
import familyhub.hubkit.tabs.ModuleTab as HubModuleTab
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineStart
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
import java.util.Locale

/**
 * C1 and C2's data on FakeHub's scenarios: the cards, their order, how each looks, the empty states, the switch, the tab
 * pin, revoking a connection and leaving a service. The cases of `ServicesModelTests`
 * (`fh:ios/FamilyHubTests/Services/ServicesModelTests.swift`, family-hub v1.11.0), and the pin of `TabPinTests`.
 */
class ServicesModelTest {
    private var app: FamilyApp? = null

    @After
    fun tearDown() {
        app?.close()
    }

    private fun ready(
        scenario: Scenario = Scenario.Default,
        client: (FakeHub) -> HubApi = { it },
    ): Pair<ServicesModel, FamilyApp> = runBlocking {
        val made = FamilyApp.make(scenario, stepUpFresh = true, client = client).also { app = it }
        val model = ServicesModel(made.hub, quoting = { text, _ -> "“$text”" })
        model.load()
        model to made
    }

    // Pure rules

    @Test
    fun theLookFollowsTheWebsOrder() {
        assertEquals(ServiceLook.Off, ServiceLook.of(enabled = false, configured = true, healthy = true))
        assertEquals(ServiceLook.Setup, ServiceLook.of(enabled = true, configured = false, healthy = false))
        assertEquals(ServiceLook.Down, ServiceLook.of(enabled = true, configured = true, healthy = false))
        assertEquals(ServiceLook.Ok, ServiceLook.of(enabled = true, configured = true, healthy = true))
    }

    @Test
    fun theEmptyWordsDependOnWhoLooks() {
        assertEquals(ServicesEmpty.Admin, ServicesEmpty.of(superadmin = true, owner = true, offered = 0))
        assertEquals(ServicesEmpty.NothingOffered, ServicesEmpty.of(superadmin = false, owner = true, offered = 3))
        assertEquals(ServicesEmpty.NothingOffered, ServicesEmpty.of(superadmin = false, owner = false, offered = 0))
        assertEquals(ServicesEmpty.Member, ServicesEmpty.of(superadmin = false, owner = false, offered = 2))
    }

    @Test
    fun aMemberHearsWhenTheFamilysServiceIsNotSetUp() {
        assertEquals(R.string.connect_not_configured_member, ServicesModel.hint(personal = false, look = ServiceLook.Setup, owner = false))
        assertEquals(R.string.connect_hint, ServicesModel.hint(personal = false, look = ServiceLook.Setup, owner = true))
        assertEquals(R.string.connect_hint, ServicesModel.hint(personal = true, look = ServiceLook.Setup, owner = false))
        assertEquals(R.string.connect_hint, ServicesModel.hint(personal = false, look = ServiceLook.Ok, owner = false))
    }

    @Test
    fun cardsListModulesThenWhatIsLeftToLeave() {
        fun m(id: String, name: String, enabled: Boolean) = AccountModule(
            id, name, description = "", enabled = enabled, configured = true, healthy = true, mcpUrl = "https://hub.example.org/mcp/$id",
        )
        val account = Account(
            id = "acc", name = "Rivera", members = emptyList(), invites = emptyList(),
            modules = listOf(m("zeta", "Zeta", true), m("alpha", "Alpha", false), m("beta", "Beta", true)),
            leaving = listOf(LeavingModule("alpha", "Alpha", hidden = false), LeavingModule("gone", "Gone", hidden = true)),
        )
        val cards = ServiceCard.cards(account)
        assertEquals(listOf("zeta", "alpha", "beta", "gone"), cards.map { it.id })
        assertTrue(cards[1].canOnlyLeave && !cards[1].isBare)
        assertTrue(cards[3].isBare && cards[3].canOnlyLeave && cards[3].isPersonal)
        // The owner sees everything, the enabled first, then by name; a member sees the enabled and the bare cards.
        assertEquals(listOf("beta", "zeta", "alpha", "gone"), ServiceCard.shown(cards, owner = true, locale = Locale.ENGLISH).map { it.id })
        assertEquals(listOf("beta", "zeta", "gone"), ServiceCard.shown(cards, owner = false, locale = Locale.ENGLISH).map { it.id })
    }

    @Test
    fun connectionsAreRevokedByTheirPersonOrTheOwner() {
        val bella = PersonRef("per_bob", "Bella")
        val grant = AccountConnection("g", ResourceRef("school"), "claude", "Claude", null, bella, null, null)
        val site = AccountConnection("lk_1", ResourceRef("school"), "site", "", "Homework", bella, null, null)
        assertTrue(grant.canRevoke(viewer = "per_bob", owner = false))
        assertFalse(grant.canRevoke(viewer = "per_carlos", owner = false))
        assertTrue(grant.canRevoke(viewer = "per_alice", owner = true))
        assertFalse(site.canRevoke(viewer = "per_bob", owner = false))
        assertTrue(site.canRevoke(viewer = "per_alice", owner = true))
        assertEquals("Claude", grant.displayName("ChatGPT Site"))
        assertEquals("Homework", site.displayName("ChatGPT Site"))
        assertEquals("ChatGPT Site", site.copy(label = null).displayName("ChatGPT Site"))
        assertEquals("Key 7", site.copy(label = "", clientName = "Key 7").displayName("ChatGPT Site"))
    }

    @Test
    fun theConnectSummaryNamesTheAssistantsTheViewerConnected() {
        val me = PersonRef("per_alice", "Alice")
        val other = PersonRef("per_bob", "Bob")
        fun c(id: String, assistant: String, person: PersonRef, client: String = "") =
            AccountConnection(id, ResourceRef("school"), assistant, client, null, person, null, null)
        assertEquals(ConnectSummary.Unknown, ConnectSummary.of(null, "per_alice"))
        assertEquals(ConnectSummary.None, ConnectSummary.of(emptyList(), "per_alice"))
        assertEquals(ConnectSummary.None, ConnectSummary.of(listOf(c("1", "claude", other), c("2", "site", me)), "per_alice"))
        val some = ConnectSummary.of(listOf(c("1", "claude", me), c("2", "chatgpt", me), c("3", "zed", me, "Zed")), "per_alice")
        assertEquals(ConnectSummary.Some(listOf("ChatGPT", "Claude", "Zed")), some)
    }

    // On FakeHub

    @Test
    fun theOwnerSeesTheFamilysServicesWorking() {
        val (model, _) = ready()
        assertEquals(listOf("school", "photos"), model.cards.map { it.id })
        for (card in model.cards) {
            assertEquals(ServiceLook.Ok, model.look(card))
            assertNull(model.detail(card))
        }
        val school = model.card("school")!!
        assertEquals(listOf("grt_alice_school", "grt_bob_school"), model.connections(school)!!.map { it.id }.sorted())
        assertEquals(true, model.setupState(school).configured)
    }

    @Test
    fun aServiceInTroubleSaysWhy() {
        val (model, _) = ready(Scenario.Trouble)
        val school = model.card("school")!!
        val photos = model.card("photos")!!
        assertEquals(ServiceLook.Setup, model.look(school))
        assertTrue(model.setupState(school).warns)
        assertEquals(ServiceLook.Down, model.look(photos))
        assertEquals("The portal does not answer (HTTP 503).", model.detail(photos))
    }

    @Test
    fun aPersonalServiceLooksByTheViewersOwnSetup() {
        val (owner, _) = ready(Scenario.Personal)
        val notes = owner.card("notes")!!
        assertEquals(ServiceLook.Setup, owner.look(notes))
        assertEquals(false, owner.setupState(notes).configured)
        val (member, _) = ready(Scenario.PersonalMember)
        assertEquals(ServiceLook.Ok, member.look(member.card("notes")!!))
    }

    /**
     * A hub that says the module has nothing to set up (`has_setup: false`, family-hub v1.24.0): never "Needs setup",
     * whatever its `configured`, and no own setup is read for a personal one; a hub that does not say keeps today's look.
     */
    @Test
    fun aModuleWithNothingToSetUpNeverNeedsSetup() {
        val reads = mutableListOf<String>()
        fun said(hasSetup: Boolean?, scenario: Scenario = Scenario.Default) = ready(scenario) { fake ->
            object : HubApi by fake {
                override suspend fun account(): Account {
                    val a = fake.account()
                    return a.copy(modules = a.modules.map { it.copy(configured = false, hasSetup = hasSetup) })
                }

                override suspend fun setup(moduleId: String): SetupState {
                    reads.add(moduleId)
                    return fake.setup(moduleId)
                }
            }
        }.first

        val none = said(hasSetup = false)
        assertEquals(ServiceLook.Ok, none.look(none.card("school")!!))
        val older = said(hasSetup = null)
        assertEquals(ServiceLook.Setup, older.look(older.card("school")!!))

        reads.clear()
        val personal = said(hasSetup = false, scenario = Scenario.Personal)
        assertEquals(ServiceLook.Ok, personal.look(personal.card("notes")!!))
        assertFalse("no own setup to read", "notes" in reads)
    }

    /** The person left the list before the hub said whether their own service is set up: the next visit asks. */
    @Test
    fun aSetupThatTheScreenCutShortIsReadOnTheNextVisit() = runBlocking {
        val gate = CompletableDeferred<Unit>()
        val made = FamilyApp.make(
            Scenario.PersonalMember,
            client = { fake ->
                object : HubApi by fake {
                    override suspend fun setup(moduleId: String): SetupState {
                        gate.await()
                        return fake.setup(moduleId)
                    }
                }
            },
        ).also { app = it }
        val model = ServicesModel(made.hub)
        val visit = launch(start = CoroutineStart.UNDISPATCHED) { model.load() }
        while (model.connections == null || model.bundle == null) yield()
        assertNull(model.look(model.card("notes")!!))
        visit.cancelAndJoin()

        gate.complete(Unit)
        model.load()

        assertEquals(ServiceLook.Ok, model.look(model.card("notes")!!))
    }

    @Test
    fun aMemberSeesOnlyTheirOwnConnections() {
        val (model, _) = ready(Scenario.Member)
        val list = model.connections(model.card("school")!!)!!
        assertEquals(listOf("grt_bob_school"), list.map { it.id })
        assertTrue(list.all(model::canRevoke))
    }

    @Test
    fun anEmptyHubOffersTheSuperadminAnInstall() {
        val (model, _) = ready(Scenario.Fresh)
        assertTrue(model.cards.isEmpty())
        assertEquals(ServicesEmpty.Admin, model.empty)
    }

    @Test
    fun theSwitchWritesAndTheAccountIsReadAgain() = runBlocking {
        val (model, app) = ready()
        model.setEnabled(model.card("photos")!!, false)
        assertEquals(false, model.card("photos")?.enabled)
        assertEquals(ServiceLook.Off, model.look(model.card("photos")!!))
        assertEquals(false, app.fake.account().modules.first { it.id == "photos" }.enabled)
        assertNull(model.error)
    }

    @Test
    fun aCancelledStepUpFlipsTheSwitchBackSilently() = runBlocking {
        val (model, app) = ready()
        app.fake.expireStepUp()
        app.env.verifier.failure = PasskeyError.CANCELLED
        model.setEnabled(model.card("photos")!!, false)
        assertEquals(true, model.card("photos")?.enabled)
        assertNull(model.error)
        assertEquals(true, app.fake.account().modules.first { it.id == "photos" }.enabled)
    }

    @Test
    fun revokingAConnectionRemovesIt() = runBlocking {
        val (model, app) = ready()
        val school = model.card("school")!!
        val bobs = model.connections(school)!!.first { it.id == "grt_bob_school" }
        assertTrue(model.isOthers(bobs) && model.canRevoke(bobs))
        model.revoke(bobs)
        assertEquals(listOf("grt_alice_school"), model.connections(school)!!.map { it.id })
        assertFalse(app.fake.connections().any { it.id == "grt_bob_school" })
        assertEquals(ServicesModel.Flash.Revoked("Claude"), model.flash)
    }

    @Test
    fun leavingASwitchedOffServiceSignsOutAndTheCardGoes() = runBlocking {
        val (model, app) = ready(Scenario.PersonalOff)
        val notes = model.card("notes")!!
        assertTrue(notes.isBare && notes.canOnlyLeave)
        assertTrue(model.cards.any { it.id == "notes" })
        assertTrue(model.leave(notes))
        assertNull(model.card("notes"))
        assertTrue(app.fake.account().leaving.isEmpty())
        assertNotNull(model.flash)
    }

    // The tab pin

    private fun pinned(model: ServicesModel) = model.isPinned(model.card("school")!!)

    @Test
    fun aPinIsWrittenAndTheTabBarFollows() = runBlocking {
        val (model, app) = ready()
        assertTrue(pinned(model))
        assertEquals(listOf("school"), app.hub.moduleTabs!!.map { it.id })
        model.setPinned(model.card("school")!!, false)
        assertFalse(pinned(model))
        assertEquals(emptyList<String>(), app.hub.moduleTabs!!.map { it.id })
        // The tab is still reachable from the service's page.
        assertEquals(listOf("school"), app.hub.moduleScreens!!.map { it.id })
        assertEquals(false, app.fake.account().modules.first { it.id == "school" }.tab?.pinned)
        model.setPinned(model.card("school")!!, true)
        assertEquals(listOf("school"), app.hub.moduleTabs!!.map { it.id })
        assertNull(model.error)
    }

    @Test
    fun aPinFlipsAtOnceAndWaitsForTheHub() = runBlocking {
        val gate = CompletableDeferred<Unit>()
        val (model, app) = ready(client = { fake ->
            object : HubApi by fake {
                override suspend fun setTabPin(moduleId: String, pinned: Boolean) {
                    gate.await()
                    fake.setTabPin(moduleId, pinned)
                }
            }
        })
        val card = model.card("school")!!
        val job = launch(start = CoroutineStart.UNDISPATCHED) { model.setPinned(card, false) }
        assertFalse("the switch flips before the hub answers", pinned(model))
        assertEquals(emptyList<String>(), app.hub.moduleTabs!!.map { it.id })
        assertTrue("the switch is busy meanwhile", "school" in model.pinning)
        gate.complete(Unit)
        job.join()
        assertFalse("school" in model.pinning)
        assertFalse(pinned(model))
    }

    @Test
    fun aRefusedPinRollsBackWithTheHubsWords() = runBlocking {
        val (model, app) = ready(client = { fake ->
            object : HubApi by fake {
                override suspend fun setTabPin(moduleId: String, pinned: Boolean) {
                    throw HubError(HubErrorCode.NotFound, 404, "no such module tab")
                }
            }
        })
        model.setPinned(model.card("school")!!, false)
        assertTrue(pinned(model))
        assertEquals(listOf("school"), app.hub.moduleTabs!!.map { it.id })
        assertEquals(HubErrorCode.NotFound, (model.error as? HubError)?.code)
        assertTrue("school" !in model.pinning)
    }

    @Test
    fun aServiceWithoutATabHasNothingToPin() = runBlocking {
        val (model, app) = ready()
        model.setPinned(model.card("photos")!!, false)
        assertNull(model.error)
        assertEquals(listOf("school"), app.hub.moduleTabs!!.map { it.id })
        assertFalse(model.hasScreen(model.card("photos")!!))
        assertTrue(model.hasScreen(model.card("school")!!))
    }

    @Test
    fun aTabSwitchedOffIsGoneFromTheBar() = runBlocking {
        val (model, app) = ready()
        model.setEnabled(model.card("school")!!, false)
        assertEquals(emptyList<String>(), app.hub.moduleTabs!!.map { it.id })
        assertEquals(emptyList<String>(), app.hub.moduleScreens!!.map { it.id })
    }

    @Test
    fun theHubMarkIsKeptWhenAnOlderHubHasNoPins() {
        val tab = HubModuleTab(mapOf("en" to "Diary"), icon = "school", pinned = null)
        val m = AccountModule("school", "School", "", true, true, true, "", tab = tab)
        // Without `tab_pins` every tab is in the bar; with it, a pin the hub did not send is off.
        assertEquals(listOf(true), moduleScreens(listOf(m), "en", pins = false).map { it.pinned })
        assertEquals(listOf(false), moduleScreens(listOf(m), "en", pins = true).map { it.pinned })
        assertEquals(listOf("school"), moduleTabs(listOf(m), "en", pins = false).map { it.id })
        assertEquals(emptyList<String>(), moduleTabs(listOf(m), "en", pins = true).map { it.id })
    }
}
