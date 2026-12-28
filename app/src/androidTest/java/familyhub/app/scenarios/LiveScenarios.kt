package familyhub.app.scenarios

import android.content.pm.ActivityInfo
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.test.click
import androidx.compose.ui.test.hasTestTag
import androidx.compose.ui.test.performTouchInput
import familyhub.app.DebugLaunch
import familyhub.app.R
import familyhub.app.model.LiveEnd
import familyhub.app.model.LivePhase
import familyhub.fakehub.FakeHub
import familyhub.fakehub.FakePage
import familyhub.hubkit.live.LiveInput
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * A module's live screen on a device (`fh:ios/FamilyHubUITests/LiveViewerUITests.swift`, family-hub v1.22.0): opened from
 * the tab, clicked, scrolled, typed into with the system's keyboard up, through a rotation and the background, and ended
 * with «Done». What only a device shows: the keyboard itself, and that the window lets no picture of it be taken.
 */
class LiveScenarios : AppScenario() {
    private val viewer get() = model.live!!

    /** The live screen from the attention card of the module's tab, with a picture. */
    private fun openFromTheTab() {
        launch(DebugLaunch.EXTRA_ELEMENTS to "handoff")
        tap(tab("Browser"))
        tap(hasTestTag("attention.action"))
        waitFor("a picture") { model.live?.let { it.phase == LivePhase.Live && it.frame != null } == true }
    }

    private fun page() = hub.livePage(FakeHub.LIVE_HANDOFF)

    /** Taps the page's point; the picture is whole, as the viewer opens. */
    private fun tapPage(x: Double, y: Double) = shown(hasTestTag("live.frame")).performTouchInput {
        val margin = 8 * density
        val width = width - 2 * margin
        val height = width * viewer.size.height / viewer.size.width
        click(Offset((margin + x * width).toFloat(), ((this.height - height) / 2 + y * height).toFloat()))
    }

    private fun focusTheEmail() {
        val field = FakePage.FIELDS[0].rect!!
        tapPage(field.midX, field.midY)
        waitFor("the system's keyboard") { viewer.keyboard && keyboard() != null }
    }

    @Test
    fun aPersonOpensItFromTheTabTypesScrollsAndIsDone() {
        openFromTheTab()
        focusTheEmail()
        shell("input text alicee")
        shell("input keyevent KEYCODE_DEL")
        waitFor("the text on the page") { page().fields[0] == "alice" }
        tap(hasTestTag("live.keys.tab"))
        waitFor("the next field") { page().focused == 1 }
        tap(hasTestTag("live.keys.hide"))
        waitFor("no keyboard") { keyboard() == null }

        shown(hasTestTag("live.stick")).performTouchInput { down(center); moveBy(Offset(0f, 60 * density)) }
        waitFor("the page scrolls") { page().scroll >= 200 }
        shown(hasTestTag("live.stick")).performTouchInput { up() }

        tap(hasTestTag("live.done"))
        shown(text(R.string.ios_live_done_text), "why it is over")
        assertEquals(LiveEnd.Done, viewer.end)
        assertEquals(LiveInput.Done, hub.liveInputs().last())
        tap(hasTestTag("live.end.action"))
        waitFor("back on the tab") { model.live == null }
        waitUntilGone(hasTestTag("attention.action"), "the assistant's request is answered")
    }

    @Test
    fun theKeyboardComesBackAfterARotationAndTheLineStays() {
        openFromTheTab()
        focusTheEmail()
        rotate(ActivityInfo.SCREEN_ORIENTATION_LANDSCAPE)
        try {
            waitFor("the keyboard on its side") { viewer.keyboard && (keyboard()?.width() ?: 0) > (keyboard()?.height() ?: 0) }
            letRun(1_000)
            assertTrue("it stays", viewer.keyboard && keyboard() != null)
            shell("input text hey")
            waitFor("the text on the page") { page().fields[0] == "hey" }
            assertEquals("the same line", 1, hub.liveOpens())
        } finally {
            rotate(ActivityInfo.SCREEN_ORIENTATION_UNSPECIFIED)
        }
    }

    @Test
    fun theBackgroundClosesTheLineAndNoPictureCanBeTaken() {
        openFromTheTab()
        // A secure window: the system gives no picture of it, or a black one.
        val picture = instrumentation.uiAutomation.takeScreenshot()
        if (picture != null) {
            val soft = picture.copy(android.graphics.Bitmap.Config.ARGB_8888, false)
            val pixels = (1..9).map { soft.getPixel(soft.width * it / 10, soft.height / 2) and 0xFFFFFF }
            assertEquals("a black picture", setOf(0), pixels.toSet())
        }

        shell("input keyevent KEYCODE_HOME")
        waitFor("the line is closed") { viewer.phase == LivePhase.Reconnecting }
        assertNotNull(model.live)
        assertNull(viewer.end)
        assertEquals("nothing opens it while the app is away", 1, hub.liveOpens())
    }
}
