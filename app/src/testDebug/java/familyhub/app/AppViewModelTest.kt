package familyhub.app

import android.content.Intent
import android.os.Bundle
import android.os.Looper
import androidx.lifecycle.SavedStateHandle
import familyhub.app.model.AppTab
import familyhub.app.model.FakeAppEnvironment
import familyhub.app.model.HubProblem
import familyhub.app.model.HubState
import familyhub.app.model.OnboardingStep
import familyhub.app.model.SavedStep
import familyhub.app.model.SavedUi
import familyhub.fakehub.FakeHub
import familyhub.fakehub.Scenario
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotSame
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.Robolectric
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows.shadowOf
import java.time.Duration

/** What the debug launch's `screen` does to the app's own launch rule, through the view model that starts the app. */
@RunWith(RobolectricTestRunner::class)
class AppViewModelTest {
    private fun idle() = shadowOf(Looper.getMainLooper()).idle()

    private fun idleFor(duration: Duration) = shadowOf(Looper.getMainLooper()).idleFor(duration)

    /**
     * Until the hub has answered, or there is none. The debug launch keeps snapshots, and a hub waits for its own: that is
     * read on another thread, which an idle main looper says nothing about.
     */
    private fun settle(activity: MainActivity) {
        val deadline = System.nanoTime() + SETTLE_LIMIT.toNanos()
        idle()
        while (activity.app.model.active?.state.let { it == HubState.Starting || it == HubState.Connecting }) {
            check(System.nanoTime() < deadline) { "the hub is still ${activity.app.model.active?.state}" }
            Thread.sleep(5)
            idle()
        }
    }

    @Test
    fun withoutAScreenTheAppOpensOnTheLeftmostTab() {
        val vm = AppViewModel(AppLaunch(FakeAppEnvironment(FakeHub(Scenario.Default))), SavedStateHandle())
        idle()

        assertEquals(HubState.Ready, vm.model.active?.state)
        assertEquals(AppTab.Module("school"), vm.model.tab)
    }

    @Test
    fun theScreenTabWinsOverTheLaunchRule() {
        val vm = AppViewModel(AppLaunch(FakeAppEnvironment(FakeHub(Scenario.Default)), AppTab.Family), SavedStateHandle())
        idle()

        assertEquals(HubState.Ready, vm.model.active?.state)
        assertEquals(AppTab.Family, vm.model.tab)
    }

    @Test
    fun theScreenTabIsOpenedOnlyOnceTheHubHasAnswered() {
        val hub = FakeHub(Scenario.Default, latency = Duration.ofSeconds(1))
        val vm = AppViewModel(AppLaunch(FakeAppEnvironment(hub), AppTab.Admin), SavedStateHandle())
        idle()

        // The hub has not answered: the app's own default, nothing forced yet.
        assertEquals(HubState.Connecting, vm.model.active?.state)
        assertEquals(AppTab.Services, vm.model.tab)

        idleFor(Duration.ofSeconds(5))

        assertEquals(HubState.Ready, vm.model.active?.state)
        assertEquals(AppTab.Admin, vm.model.tab)
    }

    @Test
    fun aHubThatDoesNotAnswerStillGetsTheScreenTab() {
        val vm = AppViewModel(
            AppLaunch(FakeAppEnvironment(FakeHub(Scenario.Default, FakeHub.Conditions(offline = true))), AppTab.Family),
            SavedStateHandle(),
        )
        idle()

        assertEquals(HubState.Problem(HubProblem.Unreachable), vm.model.active?.state)
        assertEquals(AppTab.Family, vm.model.tab)
    }

    /**
     * The process dies in the background: the activity's saved state is all that is left. A second activity built from
     * it has a new view model (the first one's store is gone with its activity), so only what the handle saved returns.
     */
    private fun afterProcessDeath(hub: String, before: (MainActivity) -> Unit): MainActivity {
        val intent = Intent(Intent.ACTION_MAIN).putExtra(DebugLaunch.EXTRA_HUB, hub)
        val saved = Bundle()
        Robolectric.buildActivity(MainActivity::class.java, Intent(intent)).use { controller ->
            val first = controller.setup().get()
            settle(first)
            before(first)
            controller.pause().stop().saveInstanceState(saved)
        }
        val again = Robolectric.buildActivity(MainActivity::class.java, Intent(intent)).setup(saved).get()
        settle(again)
        return again
    }

    @Test
    fun theTabComesBackAfterTheProcessDied() {
        var firstModel: Any? = null
        val again = afterProcessDeath("default") { first ->
            firstModel = first.app.model
            assertEquals(HubState.Ready, first.app.model.active?.state)
            first.app.model.tab = AppTab.Family
        }

        assertNotSame(firstModel, again.app.model)
        assertEquals(HubState.Ready, again.app.model.active?.state)
        assertEquals(AppTab.Family, again.app.model.tab)
    }

    @Test
    fun theAddressTextComesBackAfterTheProcessDied() {
        val again = afterProcessDeath("signed-out") { first ->
            first.app.model.rootOnboarding.enterAddress()
            (first.app.model.rootOnboarding.path.single() as OnboardingStep.Address).flow.text = "my.hub.example"
        }

        val step = again.app.model.rootOnboarding.path.single()
        assertEquals("my.hub.example", (step as OnboardingStep.Address).flow.text)
    }

    @Test
    fun theSavedUiCrossesABundleWhole() {
        val ui = SavedUi(
            tab = "module:school",
            steps = listOf(SavedStep.Address("hub.example.org"), SavedStep.Address("https://a.example.org", linked = true), SavedStep.SignIn("https://hub.example.org")),
        )
        assertEquals(ui, SavedUiBundle.read(SavedUiBundle.write(ui)))
        assertEquals(SavedUi(), SavedUiBundle.read(Bundle()))
    }

    private companion object {
        val SETTLE_LIMIT: Duration = Duration.ofSeconds(10)
    }
}
