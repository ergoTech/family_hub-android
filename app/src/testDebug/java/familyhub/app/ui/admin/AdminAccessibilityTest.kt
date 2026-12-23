package familyhub.app.ui.admin

import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.material3.Surface
import androidx.compose.ui.Modifier
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onRoot
import com.github.takahirom.roborazzi.ExperimentalRoborazziApi
import com.github.takahirom.roborazzi.RoborazziATFAccessibilityCheckOptions
import com.github.takahirom.roborazzi.RoborazziATFAccessibilityChecker
import com.github.takahirom.roborazzi.checkRoboAccessibility
import com.google.android.apps.common.testing.accessibility.framework.AccessibilityCheckPreset
import com.google.android.apps.common.testing.accessibility.framework.AccessibilityCheckResultUtils.matchesCheckNames
import familyhub.app.theme.FamilyHubTheme
import kotlinx.coroutines.MainScope
import kotlinx.coroutines.cancel
import org.hamcrest.Matchers.equalTo
import org.junit.After
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.ParameterizedRobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

/**
 * Google's Accessibility Test Framework over the administrator's pages, light and dark: no finding, warnings included.
 *
 * On the filled Telegram form the contrast of words is not checked: the framework estimates it for an outlined field's
 * words from the field's border and its background (2.92 for words that are black on the light theme). Everything else
 * is, and the empty form is checked for contrast too.
 */
@OptIn(ExperimentalRoborazziApi::class)
@RunWith(ParameterizedRobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(qualifiers = "w360dp-h1600dp-xhdpi")
class AdminAccessibilityTest(private val page: String, private val darkTheme: Boolean) {
    @get:Rule
    val compose = createComposeRule()

    private val scope = MainScope()

    @After
    fun tearDown() = scope.cancel()

    @Test
    fun hasNoFinding() {
        val drawn = drawnPage(AdminPage.valueOf(page), scope)
        compose.setContent { FamilyHubTheme(darkTheme = darkTheme) { Surface(Modifier.fillMaxSize()) { drawn.content() } } }
        compose.waitForIdle()
        assertTrue(compose.onAllNodesWithText(drawn.shown).fetchSemanticsNodes().isNotEmpty())
        val preset = AccessibilityCheckPreset.LATEST
        val checker = if (page == AdminPage.TelegramFilled.name) {
            RoborazziATFAccessibilityChecker(preset = preset, suppressions = matchesCheckNames(equalTo("TextContrastCheck")))
        } else {
            RoborazziATFAccessibilityChecker(preset = preset)
        }
        compose.onRoot().checkRoboAccessibility(
            roborazziATFAccessibilityCheckOptions = RoborazziATFAccessibilityCheckOptions(
                checker = checker,
                failureLevel = RoborazziATFAccessibilityChecker.CheckLevel.Warning,
            ),
        )
    }

    companion object {
        @JvmStatic
        @ParameterizedRobolectricTestRunner.Parameters(name = "{0} dark={1}")
        fun pages(): List<Array<Any>> = AdminPage.entries.flatMap { page ->
            listOf(arrayOf<Any>(page.name, false), arrayOf<Any>(page.name, true))
        }
    }
}
