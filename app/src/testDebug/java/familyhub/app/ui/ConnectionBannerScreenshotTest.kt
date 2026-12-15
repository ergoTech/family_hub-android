package familyhub.app.ui

import android.os.Looper
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.material3.Surface
import androidx.compose.ui.Modifier
import com.github.takahirom.roborazzi.ExperimentalRoborazziApi
import com.github.takahirom.roborazzi.captureRoboImage
import familyhub.app.model.AppModel
import familyhub.app.model.Badges
import familyhub.app.model.HubProblem
import familyhub.app.model.ModuleTab
import familyhub.app.model.Person
import familyhub.app.model.ScriptedEnvironment
import familyhub.app.model.ScriptedHub
import familyhub.app.theme.FamilyHubTheme
import kotlinx.coroutines.MainScope
import kotlinx.coroutines.cancel
import kotlinx.coroutines.launch
import org.junit.After
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

/** The two connection banners over the tab bar: no network (content dimmed) and a hub that does not answer. */
@OptIn(ExperimentalRoborazziApi::class)
@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(qualifiers = "w360dp-h720dp-xhdpi")
class ConnectionBannerScreenshotTest {
    private val scope = MainScope()

    @After
    fun tearDown() = scope.cancel()

    @Test
    fun deviceOfflineLight() = capture("connection_device_offline_light", darkTheme = false, deviceOffline = true)

    @Test
    fun deviceOfflineDark() = capture("connection_device_offline_dark", darkTheme = true, deviceOffline = true)

    @Test
    fun hubUnreachableLight() = capture("connection_hub_unreachable_light", darkTheme = false, deviceOffline = false)

    private fun capture(name: String, darkTheme: Boolean, deviceOffline: Boolean) {
        val hub = ScriptedHub(
            person = Person(name = "Alice", superadmin = true),
            moduleTabs = listOf(ModuleTab("school", "School")),
            badges = Badges(services = 2, admin = 1),
        )
        val env = ScriptedEnvironment(hub)
        val model = AppModel(env, scope)
        model.start()
        shadowOf(Looper.getMainLooper()).idle()
        // The hub fails its reads from now on: the next read of the shell raises the banner, as on a real hub. (The
        // shell's first one is the launch's, already done.)
        hub.problem = HubProblem.Unreachable
        scope.launch { model.active!!.refresh() }
        shadowOf(Looper.getMainLooper()).idle()
        if (deviceOffline) env.network.set(online = false)
        captureRoboImage("src/testDebug/screenshots/$name.png") {
            FamilyHubTheme(darkTheme = darkTheme) { Surface(Modifier.fillMaxSize()) { AppRoot(model) } }
        }
    }
}
