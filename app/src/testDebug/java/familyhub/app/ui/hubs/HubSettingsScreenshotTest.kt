package familyhub.app.ui.hubs

import android.os.Looper
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.material3.Surface
import androidx.compose.ui.Modifier
import com.github.takahirom.roborazzi.ExperimentalRoborazziApi
import com.github.takahirom.roborazzi.captureRoboImage
import familyhub.app.model.AppModel
import familyhub.app.model.FakeAppEnvironment
import familyhub.app.theme.FamilyHubTheme
import familyhub.fakehub.FakeHub
import familyhub.fakehub.Scenario
import kotlinx.coroutines.MainScope
import kotlinx.coroutines.cancel
import org.junit.After
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

/** S1 with two hubs, the second one signed out, in both themes. */
@OptIn(ExperimentalRoborazziApi::class)
@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(qualifiers = "w360dp-h720dp-xhdpi")
class HubSettingsScreenshotTest {
    private val scope = MainScope()

    @After
    fun tearDown() = scope.cancel()

    @Test
    fun light() = capture("hub_settings_light", darkTheme = false)

    @Test
    fun dark() = capture("hub_settings_dark", darkTheme = true)

    private fun capture(name: String, darkTheme: Boolean) {
        val second = FakeHub(Scenario.Member, origin = "https://demo.example.net")
        val model = AppModel(FakeAppEnvironment(listOf(FakeHub(), second), language = { "en" }), scope)
        second.forgetSession()
        model.start()
        shadowOf(Looper.getMainLooper()).idle()
        captureRoboImage("src/testDebug/screenshots/$name.png") {
            FamilyHubTheme(darkTheme = darkTheme) {
                Surface(Modifier.fillMaxSize()) { HubSettingsScreen(model, model.active!!, back = {}) }
            }
        }
    }
}
