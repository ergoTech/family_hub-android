package familyhub.app.ui.onboarding

import androidx.compose.runtime.CompositionLocalProvider
import androidx.activity.ComponentActivity
import androidx.compose.ui.test.junit4.v2.createAndroidComposeRule
import androidx.lifecycle.Lifecycle
import familyhub.app.model.LinkProblem
import familyhub.app.model.NetworkMonitor
import familyhub.app.theme.FamilyHubTheme
import familyhub.app.ui.LocalNetworkMonitor
import familyhub.hubkit.client.HubError
import org.junit.Assert.assertEquals
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner

/**
 * The "hub offline" screen's own retries (`LinkFlowView.swift:255-310`): 2, 5, 10, 30 s, and an immediate try when the
 * network returns or the app comes back to the front.
 */
@RunWith(RobolectricTestRunner::class)
class HubProblemRetryTest {
    @get:Rule
    val compose = createAndroidComposeRule<ComponentActivity>()

    private val network = NetworkMonitor()
    private var retries = 0

    private fun show(problem: LinkProblem) {
        // The screen's `delay`s run on Compose's test clock, which only these calls move.
        compose.mainClock.autoAdvance = false
        compose.setContent {
            CompositionLocalProvider(LocalNetworkMonitor provides network) {
                FamilyHubTheme(darkTheme = false) {
                    HubProblemView(problem, "https://hub.example.org", retry = { retries += 1 })
                }
            }
        }
        compose.waitForIdle()
    }

    private fun passTime(seconds: Long) {
        compose.mainClock.advanceTimeBy(seconds * 1000)
        compose.waitForIdle()
    }

    /** A few frames: effects that restart on a state change run in them. */
    private fun frames() = repeat(3) { compose.mainClock.advanceTimeByFrame() }

    private val offline get() = LinkProblem.Offline(HubError.unreachable())

    @Test
    fun theScheduleRunsAtTwoThenFiveSeconds() {
        show(offline)

        passTime(1)
        assertEquals(0, retries)
        passTime(1)
        assertEquals(1, retries)
        passTime(5)
        assertEquals(2, retries)
    }

    @Test
    fun theNetworksReturnTriesAtOnce() {
        show(offline)
        network.set(online = false)
        compose.waitForIdle()
        frames()
        assertEquals(0, retries)

        network.set(online = true)
        compose.waitForIdle()
        frames()

        assertEquals("at once, not after 2 s", 1, retries)
        // The schedule starts over: the next one waits 2 s again.
        passTime(1)
        assertEquals(1, retries)
        passTime(1)
        assertEquals(2, retries)
    }

    @Test
    fun comingBackToTheFrontTriesAtOnce() {
        show(offline)

        compose.activityRule.scenario.moveToState(Lifecycle.State.CREATED)
        compose.waitForIdle()
        assertEquals(0, retries)
        compose.activityRule.scenario.moveToState(Lifecycle.State.RESUMED)
        compose.waitForIdle()
        frames()

        assertEquals(1, retries)
    }

    @Test
    fun aProblemThatIsNotOfflineDoesNotRetryOnItsOwn() {
        show(LinkProblem.Dead(null))
        network.set(online = false)
        network.set(online = true)

        passTime(60)

        assertEquals(0, retries)
    }
}
