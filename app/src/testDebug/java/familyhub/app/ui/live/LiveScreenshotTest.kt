package familyhub.app.ui.live

import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.material3.Surface
import androidx.compose.ui.Modifier
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.test.onRoot
import com.github.takahirom.roborazzi.ExperimentalRoborazziApi
import com.github.takahirom.roborazzi.RoborazziATFAccessibilityCheckOptions
import com.github.takahirom.roborazzi.RoborazziATFAccessibilityChecker
import com.github.takahirom.roborazzi.captureRoboImage
import com.github.takahirom.roborazzi.checkRoboAccessibility
import com.google.android.apps.common.testing.accessibility.framework.AccessibilityCheckPreset
import familyhub.app.model.DemoLivePainter
import familyhub.app.model.FamilyApp
import familyhub.app.model.LiveRig
import familyhub.app.model.LiveViewerModel
import familyhub.app.model.ManualLine
import familyhub.app.model.decodeLiveFrame
import familyhub.app.model.eventually
import familyhub.app.theme.FamilyHubTheme
import familyhub.fakehub.FakePage
import familyhub.hubkit.live.LiveClose
import familyhub.hubkit.live.LiveMessage
import familyhub.hubkit.live.LiveNotice
import org.junit.After
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

/** The viewer's states, upright and on its side, dark, right to left and in large type; and that a screen reader can use it. */
@OptIn(ExperimentalRoborazziApi::class)
@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(qualifiers = "w360dp-h720dp-xhdpi")
class LiveScreenshotTest {
    @get:Rule
    val compose = createComposeRule()

    private val app = FamilyApp.make(stepUpFresh = true)
    private val page = FakePage(fields = listOf("alice@example.net", "", ""), marked = setOf(0, 2))
    private val words = "Your assistant says: “Solve the captcha on shop.example.net and tap “Done””"

    @After
    fun tearDown() = app.close()

    /** A viewer brought to a state by the lines it got; it stays there once its line is gone. */
    private fun viewer(picture: Boolean = true, say: suspend LiveRig.(ManualLine) -> Unit): LiveViewerModel {
        lateinit var made: LiveViewerModel
        LiveRig.run(::decodeLiveFrame) {
            made = model
            val line = connected()
            if (picture) {
                line.meta("Sklep Przykład — logowanie", FakePage.SHOP)
                line.frame(DemoLivePainter, page)
                eventually("a picture") { model.frame != null }
            }
            say(line)
        }
        return made
    }

    private fun control() = viewer {
        it.say(LiveMessage.Session(words))
        eventually("the words") { model.words != null }
    }

    private fun watch() = viewer {
        it.state("watching")
        eventually("watching") { model.watching }
    }

    private fun ended(code: Int, reason: String = "") = viewer {
        it.end(code, reason)
        eventually("over") { model.isOver }
    }

    private fun capture(name: String, viewer: LiveViewerModel, darkTheme: Boolean = false, checked: Boolean = true) {
        compose.setContent {
            FamilyHubTheme(darkTheme = darkTheme) { Surface(Modifier.fillMaxSize()) { LiveViewer(viewer, app.hub, back = {}, close = {}) } }
        }
        compose.waitForIdle()
        compose.onRoot().captureRoboImage("src/testDebug/screenshots/$name.png")
        if (!checked) return
        compose.onRoot().checkRoboAccessibility(
            roborazziATFAccessibilityCheckOptions = RoborazziATFAccessibilityCheckOptions(
                checker = RoborazziATFAccessibilityChecker(preset = AccessibilityCheckPreset.LATEST),
                failureLevel = RoborazziATFAccessibilityChecker.CheckLevel.Warning,
            ),
        )
    }

    @Test
    fun controlLight() = capture("live_control_light", control())

    @Test
    fun controlDark() = capture("live_control_dark", control(), darkTheme = true)

    @Test
    fun watching() = capture("live_watch_light", watch())

    @Test
    @Config(qualifiers = "+w720dp-h360dp-land")
    fun controlOnItsSide() = capture("live_control_landscape", control())

    @Test
    @Config(qualifiers = "+w720dp-h360dp-land")
    fun watchingOnItsSide() = capture("live_watch_landscape", watch(), darkTheme = true)

    @Test
    @Config(qualifiers = "+ar-ldrtl")
    fun arabic() = capture("live_watch_arabic", watch())

    @Test
    @Config(qualifiers = "+ar-ldrtl")
    fun arabicControl() = capture("live_control_arabic", control())

    @Test
    @Config(fontScale = 2f)
    fun largeType() = capture("live_watch_large_type", watch())

    @Test
    fun handoffAndANotice() = capture(
        "live_handoff_notice",
        viewer {
            it.state("watching")
            it.state("live", "handoff")
            it.say(LiveMessage.Notice(LiveNotice.PastePartial(150, 3000)))
            eventually("the line") { model.notice != null && model.controlLine != null }
        },
    )

    /** Unchecked: «Done» waits, and the framework counts the contrast of a disabled button too, which WCAG 1.4.3 leaves out. */
    @Test
    fun connecting() = capture("live_connecting", viewer(picture = false) {}, checked = false)

    @Test
    fun replaced() = capture("live_replaced", ended(LiveClose.REPLACED))

    @Test
    fun unavailableDark() = capture("live_unavailable_dark", ended(LiveClose.UNAVAILABLE), darkTheme = true)

    @Test
    @Config(qualifiers = "+w720dp-h360dp-land", fontScale = 1.5f)
    fun expiredOnItsSide() = capture("live_expired_landscape", ended(LiveClose.EXPIRED))
}
