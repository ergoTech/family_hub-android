package familyhub.app.calls

import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.material3.Surface
import androidx.compose.ui.Modifier
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onRoot
import androidx.compose.ui.test.performClick
import com.github.takahirom.roborazzi.ExperimentalRoborazziApi
import com.github.takahirom.roborazzi.RoborazziATFAccessibilityCheckOptions
import com.github.takahirom.roborazzi.RoborazziATFAccessibilityChecker
import com.github.takahirom.roborazzi.captureRoboImage
import com.github.takahirom.roborazzi.checkRoboAccessibility
import com.google.android.apps.common.testing.accessibility.framework.AccessibilityCheckPreset
import familyhub.app.theme.FamilyHubTheme
import org.junit.Assert.assertEquals
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode
import java.util.UUID

/** The call's own screen: its looks, its buttons and Google's Accessibility Test Framework over it. */
@OptIn(ExperimentalRoborazziApi::class)
@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(qualifiers = "w360dp-h720dp-xhdpi")
class CallScreenTest {
    @get:Rule
    val compose = createComposeRule()

    private val ringing = ShownCall(UUID.randomUUID(), "Pick up Bella", "School diary", ShownCall.Phase.Ringing)
    private val pressed = mutableListOf<String>()

    private fun show(call: ShownCall = ringing, darkTheme: Boolean = false) = compose.setContent {
        FamilyHubTheme(darkTheme = darkTheme) {
            Surface(Modifier.fillMaxSize()) { CallScreen(call, answer = { pressed += "answer" }, hangUp = { pressed += "hang up" }) }
        }
    }

    private fun capture(name: String) = compose.onRoot().captureRoboImage("src/testDebug/screenshots/$name.png")

    @Test
    fun ringingLight() {
        show()
        capture("call_ringing_light")
        checkAccessibility()
    }

    @Test
    fun ringingDark() {
        show(darkTheme = true)
        capture("call_ringing_dark")
        checkAccessibility()
    }

    @Test
    fun answered() {
        show(ringing.copy(phase = ShownCall.Phase.Active))
        capture("call_active_light")
        checkAccessibility()
    }

    /** The longest words scroll; the buttons stay. */
    @Test
    @Config(qualifiers = "+ar-ldrtl-w320dp-h480dp", fontScale = 2f)
    fun largeTypeRightToLeft() {
        show(ringing.copy(caller = "Pick up Bella from the music school on the other side of the river, room 12"))
        capture("call_ringing_large_type_arabic")
        compose.onNodeWithContentDescription("ردّ").assertIsDisplayed()
        compose.onNodeWithContentDescription("رفض").assertIsDisplayed()
    }

    @Test
    fun theButtonsAnswerAndDecline() {
        show()
        compose.onNodeWithContentDescription("Answer").performClick()
        compose.onNodeWithContentDescription("Decline").performClick()
        assertEquals(listOf("answer", "hang up"), pressed)
    }

    private fun checkAccessibility() = compose.onRoot().checkRoboAccessibility(
        roborazziATFAccessibilityCheckOptions = RoborazziATFAccessibilityCheckOptions(
            checker = RoborazziATFAccessibilityChecker(preset = AccessibilityCheckPreset.LATEST),
            failureLevel = com.github.takahirom.roborazzi.RoborazziATFAccessibilityChecker.CheckLevel.Warning,
        ),
    )
}
