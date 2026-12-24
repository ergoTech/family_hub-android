package familyhub.app.scenarios

import android.graphics.Rect
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.test.SemanticsMatcher
import androidx.compose.ui.test.assertIsFocused
import androidx.compose.ui.test.hasTestTag
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performTextInput
import androidx.compose.ui.test.performTouchInput
import familyhub.app.DebugLaunch
import familyhub.app.R
import familyhub.fakehub.FakeHub
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import kotlin.math.roundToInt

/**
 * The setup page and a module's form are taller than the screen once the keyboard is up (`fakeLongForms` adds six text
 * fields to each). The field being typed in must stay in view, above the keyboard and above the setup's pinned submit
 * button, which stays above the keyboard too; and nothing jumps once the keyboard has settled
 * (`fh:ios/FamilyHubUITests/KeyboardSafeFormUITests.swift`, family-hub v1.16.0).
 *
 * The keyboard is the system's own, measured in its own window ([keyboard]).
 */
class KeyboardSafeFormScenarios : AppScenario() {
    @Test
    fun theLastFieldOfALongFormIsNotCovered() {
        launch(DebugLaunch.EXTRA_LONG_FORMS to "YES")
        openPortalLogin()

        assertTheFieldStaysClear("field.extra6", list = "form.list", submit = "form.submit")
    }

    /**
     * The short form: its password and the sentence under it must clear the keyboard as well. On the managed device it
     * fits above the keyboard without scrolling; the long forms are the ones that do not.
     */
    @Test
    fun theShortLoginFormIsNotCovered() {
        launch()
        openPortalLogin()

        assertTheFieldStaysClear("field.password", list = "form.list", submit = "form.submit")
        // The app's sentence about the sealed value.
        val hint = place(hasText(text(R.string.setup_sealed_hint)))
        assertTrue("the password's sentence is above the keyboard: $hint, ${keyboard()}", hint.bottom <= keyboard()!!.top)
        assertInside(hint, place(hasTestTag("form.list")))
    }

    @Test
    fun theLastFieldOfALongSetupIsNotCovered() {
        launch(DebugLaunch.EXTRA_LONG_FORMS to "YES", DebugLaunch.EXTRA_TAB_PINS to "empty")
        openService("school")
        tap(text(R.string.connect_setup))

        assertTheFieldStaysClear("field.extra6", list = "setup.list", submit = "setup.submit", submitUnder = true)
    }

    private fun openPortalLogin() {
        tap(tab("Diary"))
        tap(runBlocking { FakeHub().tab("school", "en") }.actions.first { it.id == "portal_login" }.title)
    }

    /**
     * With the keyboard up for the first field, drags the list to [field], taps it, and checks where everything is.
     *
     * @param submitUnder the submit button is pinned under the list, and not in the top bar.
     */
    private fun assertTheFieldStaysClear(field: String, list: String, submit: String, submitUnder: Boolean = false) {
        val input = hasTestTag(field)
        val button = hasTestTag(submit)
        shown(button)
        waitFor("the first field has the focus, so the keyboard is up") { keyboard() != null }
        settle(input)

        var drags = 0
        while (!isInside(place(input), place(hasTestTag(list))) && drags < MAX_DRAGS) {
            dragUp(list)
            drags++
        }
        assertInside(place(input), place(hasTestTag(list)))
        compose.onNode(input).performClick()
        shown(input).assertIsFocused()
        waitFor("the keyboard is up") { keyboard() != null }
        settle(input)

        val keys = keyboard()!!
        val at = place(input)
        val buttonAt = place(button)
        assertInside(at, place(hasTestTag(list)))
        assertTrue("the field is above the keyboard: $at, $keys", at.bottom <= keys.top)
        assertTrue("the submit button is above the keyboard: $buttonAt, $keys", buttonAt.bottom <= keys.top)
        if (submitUnder) assertTrue("the field is above the button: $at, $buttonAt", at.bottom <= buttonAt.top)

        // No jumping: the layout is the same a moment later, and after typing.
        compose.onNode(input).performTextInput("x")
        letRun(1_000)
        assertEquals("the keyboard stays", keys, keyboard())
        assertEquals("the field does not move", at, place(input))
        assertEquals("the button does not move", buttonAt.centerY(), place(button).centerY())
        assertInFront()
    }

    /** Drags the list up by a part of what the keyboard leaves of it, slowly enough not to fling it past the field. */
    private fun dragUp(list: String) {
        compose.onNode(hasTestTag(list)).performTouchInput {
            down(Offset(centerX, height * 0.8f))
            repeat(DRAG_STEPS) { moveBy(Offset(0f, -height * 0.5f / DRAG_STEPS)) }
            // A pause before the finger leaves: no fling.
            advanceEventTime(200)
            move()
            up()
        }
        compose.waitForIdle()
    }

    /** Waits until neither the keyboard nor the field moves any more. */
    private fun settle(field: SemanticsMatcher) {
        var before: Pair<Rect?, Rect>? = null
        waitFor("the layout settles") {
            Thread.sleep(300)
            val now = keyboard() to place(field)
            (now == before).also { before = now }
        }
    }

    /** Where the node is on the screen, whether or not something covers it. */
    private fun place(matcher: SemanticsMatcher): Rect {
        val node = compose.onNode(matcher).fetchSemanticsNode()
        val corner = node.positionOnScreen
        return Rect(
            corner.x.roundToInt(),
            corner.y.roundToInt(),
            (corner.x + node.size.width).roundToInt(),
            (corner.y + node.size.height).roundToInt(),
        )
    }

    private fun isInside(what: Rect, list: Rect) = what.top >= list.top && what.bottom <= list.bottom

    private fun assertInside(what: Rect, list: Rect) =
        assertTrue("it is in the list's visible part: $what in $list", isInside(what, list))

    private companion object {
        const val MAX_DRAGS = 12
        const val DRAG_STEPS = 10
    }
}
