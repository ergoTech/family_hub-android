package familyhub.app.model

import familyhub.fakehub.FakeHub
import familyhub.fakehub.Scenario
import familyhub.hubkit.client.HubOrigin
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.cancel
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * What the app keeps across the death of its process (Android only, from the T6.1 audit): the selected tab, O1a's text
 * and O7's hub come back; a link's step and its token never are kept.
 */
class SavedUiTest {
    private val scope = CoroutineScope(Job() + Dispatchers.Unconfined)

    @After
    fun tearDown() = scope.cancel()

    private fun model(scenario: Scenario, restored: SavedUi? = null): AppModel =
        AppModel(FakeAppEnvironment(listOf(FakeHub(scenario)), language = { "en" }), scope, restored = restored).also {
            runBlocking { it.start().join() }
        }

    @Test
    fun theSelectedTabComesBack() {
        val first = model(Scenario.Default)
        first.tab = AppTab.Family
        val saved = first.savedUi()
        assertEquals(SavedUi(tab = "family"), saved)

        // Not the leftmost tab of a fresh launch.
        val again = model(Scenario.Default, restored = saved)
        assertEquals(HubState.Ready, again.active?.state)
        assertEquals(AppTab.Family, again.tab)
    }

    @Test
    fun aModuleTabComesBackWhileItsModuleIsThere() {
        val first = model(Scenario.Default)
        val module = first.active!!.moduleTabs!!.last()
        first.tab = AppTab.Module(module.id)
        assertEquals(AppTab.Module(module.id), model(Scenario.Default, first.savedUi()).tab)

        // A module that went away meanwhile: the leftmost tab.
        val gone = model(Scenario.Default, SavedUi(tab = "module:gone"))
        assertEquals(gone.leftmostTab, gone.tab)
    }

    @Test
    fun theAdminTabOfSomeoneNoLongerSuperadminIsServices() {
        val member = model(Scenario.Member, SavedUi(tab = "admin"))
        assertEquals(AppTab.Services, member.tab)
    }

    @Test
    fun theAddressAndTheSignInComeBack() {
        val first = model(Scenario.SignedOut)
        assertEquals(null, first.active)
        first.rootOnboarding.enterAddress()
        val address = (first.rootOnboarding.path.single() as OnboardingStep.Address).flow
        address.text = "hub.example.org"
        address.goOn()
        val saved = first.savedUi()
        assertEquals(
            SavedUi(steps = listOf(SavedStep.Address("hub.example.org"), SavedStep.SignIn("https://hub.example.org"))),
            saved,
        )

        val again = model(Scenario.SignedOut, saved)
        val path = again.rootOnboarding.path
        assertEquals(2, path.size)
        val flow = (path[0] as OnboardingStep.Address).flow
        assertEquals("hub.example.org", flow.text)
        // Typed, not prefilled by a link: no question to confirm it.
        assertFalse(flow.asksToConfirmLink)
        assertEquals(HubOrigin.parse("https://hub.example.org"), (path[1] as OnboardingStep.SignIn).origin)
    }

    @Test
    fun aLinkedAddressStaysLinked() {
        val first = model(Scenario.SignedOut)
        first.openAppLink("familyhub://open?hub=https://hub.example.org&kind=connect")
        val saved = first.savedUi()
        assertEquals(SavedUi(steps = listOf(SavedStep.Address("https://hub.example.org", linked = true))), saved)
        val flow = (model(Scenario.SignedOut, saved).rootOnboarding.path.single() as OnboardingStep.Address).flow
        assertTrue(flow.asksToConfirmLink)
    }

    @Test
    fun aLinksTokenIsNeverKept() {
        val hub = FakeHub(Scenario.SignedOut)
        val token = hub.issueMemberInvite("acc_family", "Carlos")
        val link = "${hub.origin}/join#t=$token"
        val model = AppModel(FakeAppEnvironment(listOf(hub), language = { "en" }), scope)
        runBlocking { model.start().join() }

        // Typed into O1a: the link's flow opens over it, and the field still holds the link.
        model.rootOnboarding.enterAddress()
        val address = (model.rootOnboarding.path.single() as OnboardingStep.Address).flow
        address.text = link
        address.goOn()
        assertTrue(model.rootOnboarding.path.any { it is OnboardingStep.Link })

        val saved = model.savedUi()
        assertEquals(SavedUi(steps = listOf(SavedStep.Address(""))), saved)
        assertFalse(saved.toString().contains(token))
    }

    @Test
    fun aLinkLikeTextIsNotKept() {
        for (text in listOf("https://hub.example.org/join#t=abc", "https://hub.example.org/setup#x", "hub.example.org#t")) {
            assertFalse(text, AppModel.holdsNoToken(text))
        }
        assertTrue(AppModel.holdsNoToken("hub.example.org"))
        assertTrue(AppModel.holdsNoToken("https://hub.example.org:8443"))
    }
}
