package familyhub.app.ui.family

import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.material3.Surface
import androidx.compose.ui.Modifier
import com.github.takahirom.roborazzi.ExperimentalRoborazziApi
import com.github.takahirom.roborazzi.captureRoboImage
import familyhub.app.model.FamilyApp
import familyhub.app.model.FamilyModel
import familyhub.app.model.LeaveModel
import familyhub.app.theme.FamilyHubTheme
import familyhub.fakehub.Scenario
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

/** «Delete my account»: the form, the last owner's explanation with the way out, large type and right to left. */
@OptIn(ExperimentalRoborazziApi::class)
@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(qualifiers = "w360dp-h720dp-xhdpi")
class LeaveScreenshotTest {
    private var app: FamilyApp? = null

    @After
    fun tearDown() {
        app?.close()
    }

    @Test
    fun form() = capture("leave_form", Scenario.LeaveMember, typed = "Bella")

    @Test
    fun formDark() = capture("leave_form_dark", Scenario.LeaveMember, darkTheme = true)

    @Test
    fun lastOwner() = capture("leave_last_owner", Scenario.LeaveLastOwner)

    @Test
    @Config(qualifiers = "+ar-ldrtl")
    fun formArabic() = capture("leave_form_arabic", Scenario.LeaveMember)

    @Test
    @Config(qualifiers = "+h1300dp", fontScale = 2f)
    fun formLargeType() = capture("leave_form_large_type", Scenario.LeaveMember)

    private fun capture(name: String, scenario: Scenario, typed: String = "", darkTheme: Boolean = false) {
        val app = FamilyApp.make(scenario).also { app = it }
        val model = LeaveModel(app.hub, FamilyModel(app.hub).also { runBlocking { it.load() } })
        model.typed = typed
        captureRoboImage("src/testDebug/screenshots/$name.png") {
            FamilyHubTheme(darkTheme = darkTheme) {
                Surface(Modifier.fillMaxSize()) { LeaveContent(model, deleteEverything = {}, back = {}) }
            }
        }
    }
}
