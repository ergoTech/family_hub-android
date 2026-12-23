package familyhub.app.ui.shell

import android.os.Looper
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.material3.Surface
import androidx.compose.ui.Modifier
import com.github.takahirom.roborazzi.ExperimentalRoborazziApi
import com.github.takahirom.roborazzi.captureRoboImage
import familyhub.app.model.AppModel
import familyhub.app.model.Badges
import familyhub.app.model.ScriptedEnvironment
import familyhub.app.model.ScriptedHub
import familyhub.app.model.ModuleTab
import familyhub.app.model.Person
import familyhub.app.theme.FamilyHubTheme
import familyhub.app.ui.AppRoot
import kotlinx.coroutines.MainScope
import kotlinx.coroutines.cancel
import org.junit.After
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

/** The superadmin's tab bar with a module tab and both badges, in both themes. */
@OptIn(ExperimentalRoborazziApi::class)
@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(qualifiers = "w360dp-h720dp-xhdpi")
class ShellScreenshotTest {
    private val scope = MainScope()

    @After
    fun tearDown() = scope.cancel()

    @Test
    fun light() = capture("shell_light", darkTheme = false)

    @Test
    fun dark() = capture("shell_dark", darkTheme = true)

    @Test
    @Config(qualifiers = "+ar-ldrtl")
    fun arabic() = capture("shell_arabic", darkTheme = false)

    @Test
    @Config(fontScale = 2f)
    fun largeType() = capture("shell_large_type", darkTheme = false)

    /** A tablet or an unfolded phone: the tabs are a rail at the start. */
    @Test
    @Config(qualifiers = "w840dp-h600dp-xhdpi")
    fun wide() = capture("shell_wide", darkTheme = false)

    @Test
    @Config(qualifiers = "ar-ldrtl-w840dp-h600dp-xhdpi")
    fun wideArabic() = capture("shell_wide_arabic", darkTheme = false)

    private fun capture(name: String, darkTheme: Boolean) {
        val hub = ScriptedHub(
            person = Person(name = "Alice", superadmin = true),
            moduleTabs = listOf(ModuleTab("school", "School")),
            badges = Badges(services = 2, admin = 1),
        )
        val model = AppModel(ScriptedEnvironment(hub), scope)
        model.start()
        shadowOf(Looper.getMainLooper()).idle()
        captureRoboImage("src/testDebug/screenshots/$name.png") {
            FamilyHubTheme(darkTheme = darkTheme) { Surface(Modifier.fillMaxSize()) { AppRoot(model) } }
        }
    }
}
