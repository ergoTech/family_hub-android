package familyhub.app.ui.tunnel

import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.material3.Surface
import androidx.compose.ui.Modifier
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.test.onRoot
import com.github.takahirom.roborazzi.ExperimentalRoborazziApi
import com.github.takahirom.roborazzi.captureRoboImage
import familyhub.app.theme.FamilyHubTheme
import kotlinx.coroutines.MainScope
import kotlinx.coroutines.cancel
import org.junit.After
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

/** The tunnel's pages: every state in English, and the ones with the most on them dark, at font scale 2.0 and in Arabic. */
@OptIn(ExperimentalRoborazziApi::class)
@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(qualifiers = "w360dp-h1200dp-xhdpi")
class TunnelScreenshotTest {
    @get:Rule
    val compose = createComposeRule()

    private val scope = MainScope()

    @After
    fun tearDown() = scope.cancel()

    @Test
    fun working() = capture(TunnelPageCase.Working, "tunnel_family")

    @Test
    fun workingDark() = capture(TunnelPageCase.Working, "tunnel_family_dark", darkTheme = true)

    @Test
    @Config(qualifiers = "+h2600dp", fontScale = 2f)
    fun workingLargeType() = capture(TunnelPageCase.Working, "tunnel_family_large_type")

    @Test
    @Config(qualifiers = "+ar-ldrtl")
    fun workingArabic() = capture(TunnelPageCase.Working, "tunnel_family_arabic")

    @Test
    @Config(qualifiers = "+h640dp")
    fun empty() = capture(TunnelPageCase.Empty, "tunnel_empty")

    @Test
    @Config(qualifiers = "+h800dp")
    fun refused() = capture(TunnelPageCase.Refused, "tunnel_refused")

    @Test
    @Config(qualifiers = "+h1700dp", fontScale = 2f)
    fun refusedLargeType() = capture(TunnelPageCase.Refused, "tunnel_refused_large_type")

    @Test
    @Config(qualifiers = "+h800dp")
    fun refusedWithNote() = capture(TunnelPageCase.RefusedWithNote, "tunnel_refused_note")

    @Test
    @Config(qualifiers = "+h1700dp", fontScale = 2f)
    fun refusedWithNoteLargeType() = capture(TunnelPageCase.RefusedWithNote, "tunnel_refused_note_large_type")

    @Test
    fun connecting() = capture(TunnelPageCase.Connecting, "tunnel_connecting")

    @Test
    fun downDirect() = capture(TunnelPageCase.DownDirect, "tunnel_down")

    @Test
    fun error() = capture(TunnelPageCase.Error, "tunnel_error")

    @Test
    fun refusedReplacement() = capture(TunnelPageCase.RefusedReplacement, "tunnel_refused_replacement")

    @Test
    @Config(qualifiers = "+h400dp")
    fun unavailable() = capture(TunnelPageCase.Unavailable, "tunnel_unavailable")

    @Test
    @Config(qualifiers = "+h1900dp")
    fun hub() = capture(TunnelPageCase.Hub, "tunnel_hub")

    @Test
    @Config(qualifiers = "+ar-ldrtl-h1900dp")
    fun hubArabic() = capture(TunnelPageCase.Hub, "tunnel_hub_arabic")

    @Test
    @Config(qualifiers = "+h1700dp")
    fun hubDown() = capture(TunnelPageCase.HubDown, "tunnel_hub_down")

    @Test
    @Config(qualifiers = "+h640dp")
    fun module() = capture(TunnelPageCase.Module, "tunnel_module")

    @Test
    @Config(qualifiers = "+h1400dp", fontScale = 2f)
    fun moduleLargeType() = capture(TunnelPageCase.Module, "tunnel_module_large_type")

    @Test
    @Config(qualifiers = "+h900dp")
    fun profile() = capture(TunnelPageCase.Profile, "tunnel_profile")

    @Test
    @Config(qualifiers = "+ar-ldrtl-h900dp")
    fun profileArabic() = capture(TunnelPageCase.Profile, "tunnel_profile_arabic")

    @Test
    @Config(qualifiers = "+h640dp")
    fun events() = capture(TunnelPageCase.Events, "tunnel_events")

    @Test
    @Config(qualifiers = "+h640dp")
    fun scanner() = capture(TunnelPageCase.Scanner, "tunnel_scan")

    /** A phone's height: the words over the picture scroll when they need more. */
    @Test
    @Config(qualifiers = "+h640dp", fontScale = 2f)
    fun scannerLargeType() = capture(TunnelPageCase.Scanner, "tunnel_scan_large_type")

    @Test
    @Config(qualifiers = "+h640dp")
    fun scannerWithoutCamera() = capture(TunnelPageCase.ScannerWithoutCamera, "tunnel_scan_no_camera")

    @Test
    @Config(qualifiers = "+h200dp")
    fun entries() = capture(TunnelPageCase.Entries, "tunnel_entries")

    @Test
    @Config(qualifiers = "+h400dp", fontScale = 2f)
    fun entriesLargeType() = capture(TunnelPageCase.Entries, "tunnel_entries_large_type")

    private fun capture(case: TunnelPageCase, name: String, darkTheme: Boolean = false) {
        val drawn = drawnTunnelPage(case, scope)
        compose.setContent { FamilyHubTheme(darkTheme = darkTheme) { Surface(Modifier.fillMaxSize()) { drawn.content() } } }
        // A title too long for one line wraps only after its first layout.
        compose.waitForIdle()
        assertTrue(drawn.shown, compose.showsText(drawn.shown))
        compose.onRoot().captureRoboImage("src/testDebug/screenshots/$name.png")
    }
}
