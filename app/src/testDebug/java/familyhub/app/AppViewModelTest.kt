package familyhub.app

import android.os.Looper
import familyhub.app.model.AppTab
import familyhub.app.model.FakeAppEnvironment
import familyhub.app.model.HubProblem
import familyhub.app.model.HubState
import familyhub.fakehub.FakeHub
import familyhub.fakehub.Scenario
import org.junit.Assert.assertEquals
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows.shadowOf
import java.time.Duration

/** What the debug launch's `screen` does to the app's own launch rule, through the view model that starts the app. */
@RunWith(RobolectricTestRunner::class)
class AppViewModelTest {
    private fun idle() = shadowOf(Looper.getMainLooper()).idle()

    private fun idleFor(duration: Duration) = shadowOf(Looper.getMainLooper()).idleFor(duration)

    @Test
    fun withoutAScreenTheAppOpensOnTheLeftmostTab() {
        val vm = AppViewModel(AppLaunch(FakeAppEnvironment(FakeHub(Scenario.Default))))
        idle()

        assertEquals(HubState.Ready, vm.model.active?.state)
        assertEquals(AppTab.Module("school"), vm.model.tab)
    }

    @Test
    fun theScreenTabWinsOverTheLaunchRule() {
        val vm = AppViewModel(AppLaunch(FakeAppEnvironment(FakeHub(Scenario.Default)), AppTab.Family))
        idle()

        assertEquals(HubState.Ready, vm.model.active?.state)
        assertEquals(AppTab.Family, vm.model.tab)
    }

    @Test
    fun theScreenTabIsOpenedOnlyOnceTheHubHasAnswered() {
        val hub = FakeHub(Scenario.Default, latency = Duration.ofSeconds(1))
        val vm = AppViewModel(AppLaunch(FakeAppEnvironment(hub), AppTab.Admin))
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
        )
        idle()

        assertEquals(HubState.Problem(HubProblem.Unreachable), vm.model.active?.state)
        assertEquals(AppTab.Family, vm.model.tab)
    }
}
