package familyhub.app.ui

import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.SemanticsMatcher
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.semantics.Role
import android.content.Context
import android.content.Intent
import android.os.Looper
import androidx.annotation.StringRes
import androidx.compose.ui.test.assertIsNotSelected
import androidx.compose.ui.test.assertIsSelected
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.test.core.app.ApplicationProvider
import familyhub.app.AppLaunch
import familyhub.app.DebugLaunch
import familyhub.app.R
import familyhub.app.model.AppModel
import familyhub.app.model.FakeAppEnvironment
import familyhub.app.model.HubConnection
import familyhub.app.theme.FamilyHubTheme
import familyhub.fakehub.FakeHub
import kotlinx.coroutines.MainScope
import kotlinx.coroutines.cancel
import kotlinx.coroutines.launch
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows.shadowOf
import java.time.Duration

/**
 * G2 and G3 over the tabs, on `FakeHub` through the debug launch's own `fakeBreak` (the card's UI test): the banner
 * appears when the hub or the network goes and disappears when it is back, and without a network the content takes no
 * touches.
 */
@RunWith(RobolectricTestRunner::class)
class ConnectionBannerTest {
    @get:Rule
    val compose = createComposeRule()

    private val scope = MainScope()

    @After
    fun tearDown() = scope.cancel()

    @Test
    fun fakeBreakOfflineRaisesTheBannerAndTheRecoveryTakesItAway() {
        val (model, launch) = show("fakeBreak" to "offline", "fakeBreakAfter" to "1", "fakeHealAfter" to "5")
        compose.onNodeWithText(text(R.string.ios_offline_device_title)).assertDoesNotExist()

        passTime(1)

        compose.onNodeWithText(text(R.string.ios_offline_device_title)).assertExists()
        assertEquals(HubConnection.Problem.DeviceOffline, model.active?.connection?.problem)
        // The device banner has no button: the app reconnects by itself.
        compose.onNodeWithText(text(R.string.offline_retry)).assertDoesNotExist()

        passTime(5)

        compose.onNodeWithText(text(R.string.ios_offline_device_title)).assertDoesNotExist()
        assertNull(model.active?.connection?.problem)
        assertNotNull(launch)
    }

    @Test
    fun withoutNetworkTheContentTakesNoTouches() {
        show("fakeBreak" to "offline", "fakeBreakAfter" to "1")
        // The default scenario opens on the diary's tab.
        compose.onNode(SemanticsMatcher.expectValue(SemanticsProperties.Role, Role.Tab) and hasText("Diary")).assertIsSelected()
        passTime(1)
        compose.onNodeWithText(text(R.string.ios_offline_device_title)).assertExists()

        compose.onNodeWithText(text(R.string.tab_account)).performClick()
        compose.waitForIdle()

        // The tab bar is dimmed and blocked with the content.
        compose.onNodeWithText(text(R.string.tab_account)).assertIsNotSelected()
        compose.onNode(SemanticsMatcher.expectValue(SemanticsProperties.Role, Role.Tab) and hasText("Diary")).assertIsSelected()
    }

    @Test
    fun fakeBreakUnreachableRaisesTheHubBannerWithRetryAndLeavesTheContentAlone() {
        val (model, _) = show("fakeBreak" to "unreachable", "fakeBreakAfter" to "1", "fakeHealAfter" to "30")

        passTime(1)

        compose.onNodeWithText(text(R.string.offline_title)).assertExists()
        compose.onNodeWithText(text(R.string.offline_retry)).assertExists()
        assertEquals(HubConnection.Problem.HubUnreachable, model.active?.connection?.problem)
        // G3 takes no touches away: the tabs still switch.
        compose.onNodeWithText(text(R.string.tab_account)).performClick()
        compose.waitForIdle()
        compose.onNodeWithText(text(R.string.tab_account)).assertIsSelected()

        // The hub is back at second 31; the schedule (2, 5, 10, 30 s) finds it, and the banner goes.
        passTime(60)

        compose.onNodeWithText(text(R.string.offline_title)).assertDoesNotExist()
        assertNull(model.active?.connection?.problem)
    }

    @Test
    fun retryOnTheHubBannerTriesAtOnce() {
        val (model, launch) = show("fakeBreak" to "unreachable", "fakeBreakAfter" to "1")
        passTime(1)
        compose.onNodeWithText(text(R.string.offline_title)).assertExists()
        ((launch.env) as FakeAppEnvironment).hubs.single().setConditions(FakeHub.Conditions())

        compose.onNodeWithText(text(R.string.offline_retry)).performClick()
        compose.waitForIdle()

        compose.onNodeWithText(text(R.string.offline_title)).assertDoesNotExist()
        assertNull(model.active?.connection?.problem)
    }

    /** The app on the debug launch the extras ask for, as `MainActivity` starts it. */
    private fun show(vararg extras: Pair<String, String>): Pair<AppModel, AppLaunch> {
        val launch = DebugLaunch.from(
            Intent().apply {
                putExtra(DebugLaunch.EXTRA_HUB, "default")
                extras.forEach { (key, value) -> putExtra(key, value) }
            },
        )!!
        val model = AppModel(launch.env, scope)
        compose.setContent { FamilyHubTheme(darkTheme = false) { AppRoot(model) } }
        compose.runOnUiThread {
            model.start()
            launch.afterStart?.let { run -> scope.launch { run(model) } }
        }
        compose.waitForIdle()
        return model to launch
    }

    /** [seconds] go by: the break and the heal of `fakeBreak`, the retries. */
    private fun passTime(seconds: Long) {
        shadowOf(Looper.getMainLooper()).idleFor(Duration.ofSeconds(seconds))
        compose.waitForIdle()
    }

    private fun text(@StringRes id: Int) = ApplicationProvider.getApplicationContext<Context>().getString(id)
}
