package familyhub.app.model

import familyhub.hubkit.client.HubOrigin
import familyhub.hubkit.links.HubLink
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.cancel
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertSame
import org.junit.Assert.assertTrue
import org.junit.Test

/** Where a link goes: the onboarding's steps, over no hub and over a hub. */
class OnboardingModelTest {
    private val scope = CoroutineScope(Job() + Dispatchers.Unconfined)
    private val hub = HubOrigin.parse("https://hub.example.org")!!
    private val token = "A".repeat(43)

    @After
    fun tearDown() = scope.cancel()

    @Test
    fun withoutAHubTheRootOnboardingIsOnScreen() {
        val model = AppModel(ScriptedEnvironment(), scope)

        assertSame(model.rootOnboarding, model.onboarding)
        assertTrue(!model.rootOnboarding.isOverTabs)
    }

    @Test
    fun overAHubALinkOpensAnOverlayWithThatStepAsItsRootAndCloseDropsIt() {
        val model = AppModel(ScriptedEnvironment(ScriptedHub()), scope)
        assertNull(model.onboarding)

        model.openAppLink("familyhub://open?hub=https://other.example.org&kind=invite")

        val overlay = model.onboarding!!
        assertTrue(overlay.isOverTabs)
        assertEquals(OnboardingStep.Paste(HubOrigin.parse("https://other.example.org")!!, HubLink.Kind.INVITE), overlay.root)
        assertTrue(overlay.path.isEmpty())

        model.close(overlay)
        assertNull(model.onboarding)
    }

    @Test
    fun overAHubAScannedJoinLinkOpensTheLinkFlowInAnOverlay() {
        val model = AppModel(ScriptedEnvironment(ScriptedHub()), scope)

        assertEquals(ScanResult.Opened, model.scan("https://other.example.org/join#t=$token"))

        assertTrue(model.onboarding!!.root is OnboardingStep.Link)
    }

    @Test
    fun anAppLinkWithoutAKindSwitchesToASavedHub() {
        val first = ScriptedHub(origin = "https://first.example.org", name = "First")
        val second = ScriptedHub(origin = "https://second.example.org", name = "Second")
        val model = AppModel(ScriptedEnvironment(first, second), scope)
        assertEquals("https://first.example.org", model.active?.saved?.origin)

        model.openAppLink("familyhub://open?hub=https://second.example.org")

        assertEquals("https://second.example.org", model.active?.saved?.origin)
        assertNull(model.overlay)
    }

    @Test
    fun anAppLinkWithoutAKindForTheActiveHubChangesNothing() {
        val model = AppModel(ScriptedEnvironment(ScriptedHub()), scope)
        val active = model.active

        model.openAppLink("familyhub://open?hub=https://hub.example.org")

        assertSame(active, model.active)
        assertNull(model.overlay)
    }

    @Test
    fun anAppLinkWithAKindForASavedHubStillAsksForTheLink() {
        val model = AppModel(ScriptedEnvironment(ScriptedHub()), scope)

        model.openAppLink("familyhub://open?hub=https://hub.example.org&kind=device")

        assertTrue(model.overlay!!.root is OnboardingStep.Paste)
    }

    @Test
    fun aNewLinkReplacesTheOpenLinkStepAndScannerOnTheRoot() {
        val model = AppModel(ScriptedEnvironment(), scope)
        model.rootOnboarding.openScanner()
        model.openAppLink("familyhub://open?hub=https://hub.example.org&kind=invite")
        assertEquals(listOf(OnboardingStep.Paste(hub, HubLink.Kind.INVITE)), model.rootOnboarding.path.toList())

        model.paste("https://hub.example.org/join#t=$token", expected = hub)
        val first = model.rootOnboarding.path.last()
        model.paste("https://hub.example.org/join#t=${"B".repeat(43)}", expected = null)

        assertEquals(2, model.rootOnboarding.path.size)
        assertTrue(model.rootOnboarding.path.last() is OnboardingStep.Link)
        assertTrue(first !== model.rootOnboarding.path.last())
    }

    @Test
    fun aLinkStepDoesNotPrintItsToken() {
        val model = AppModel(ScriptedEnvironment(), scope)
        model.paste("https://hub.example.org/join#t=$token", expected = null)

        val step = model.rootOnboarding.path.single() as OnboardingStep.Link

        assertTrue(!step.link.toString().contains(token))
    }

    @Test
    fun aSecondTapOnTheSameSignInDoesNotStackItTwice() {
        val model = AppModel(ScriptedEnvironment(), scope)

        model.rootOnboarding.signIn(hub)
        model.rootOnboarding.signIn(hub)

        assertEquals(listOf<OnboardingStep>(OnboardingStep.SignIn(hub)), model.rootOnboarding.path.toList())
    }

    @Test
    fun aScannedSetupResultDoesNotPrintItsToken() {
        val model = AppModel(ScriptedEnvironment(), scope)

        val result = model.scan("https://hub.example.org/setup#t=$token")

        assertTrue(result is ScanResult.Setup)
        assertTrue(!result.toString().contains(token))
        assertEquals("https://hub.example.org/setup#t=$token", (result as ScanResult.Setup).url)
    }

    @Test
    fun aTextLongerThanALinkIsNotParsed() {
        val model = AppModel(ScriptedEnvironment(), scope)
        val long = "https://hub.example.org/join#t=$token" + "x".repeat(AppModel.MAX_LINK_LENGTH)

        assertEquals(InputProblem.NotLink, model.paste(long, expected = null))
        assertEquals(ScanResult.NotHub, model.scan(long))
        assertTrue(model.rootOnboarding.path.isEmpty())
    }
}
