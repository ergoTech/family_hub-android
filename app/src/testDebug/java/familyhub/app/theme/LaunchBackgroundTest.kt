package familyhub.app.theme

import androidx.compose.ui.graphics.toArgb
import familyhub.app.R
import org.junit.Assert.assertEquals
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config

/** The launch window is drawn from XML, before Compose: it must not drift from the token. */
@RunWith(RobolectricTestRunner::class)
class LaunchBackgroundTest {
    @Test
    @Config(qualifiers = "notnight")
    fun lightResourceMatchesTheToken() = assertMatches(LightColors)

    @Test
    @Config(qualifiers = "night")
    fun darkResourceMatchesTheToken() = assertMatches(DarkColors)

    private fun assertMatches(colors: FamilyHubColors) {
        val resource = RuntimeEnvironment.getApplication().getColor(R.color.launch_background)
        assertEquals(colors.launchBackground.toArgb(), resource)
    }
}
