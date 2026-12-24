package familyhub.app.scenarios

import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.longClick
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.test.performTouchInput
import androidx.compose.ui.test.swipeLeft
import familyhub.app.R
import familyhub.fakehub.FakeHub
import familyhub.hubkit.tabs.TabActionRequest
import familyhub.hubkit.tabs.TabActionStyle
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * A module tab's destructive action with a question, on the fake hub's school tab («Diary»), through the swipe and the
 * long press: the question stays up, nothing is sent before the yes, the row stays until the module's new document drops
 * it, and the yes sends exactly one action (`fh:ios/FamilyHubUITests/ModuleTabActionUITests.swift`, family-hub v1.16.0).
 * Here the swipe asks at once, where iOS's shows a button to tap.
 */
class ModuleTabActionScenarios : AppScenario() {
    /** The fake's own words for the message `m1` and its `delete`, which asks first. */
    private class Words(val row: String, val delete: String, val question: String)

    private val words = runBlocking {
        val row = FakeHub().tab("school", "en").sections.first { it.id == "messages" }.rows.first { it.id == "m1" }
        val delete = row.actions.first { it.id == "delete" }
        assertEquals(TabActionStyle.Destructive, delete.style)
        Words(row.title, delete.title, delete.confirm!!)
    }
    private val row = hasText(words.row)
    private val question = hasText(words.question)
    private val sent = listOf(TabActionRequest("messages", "m1", "delete"))

    @Test
    fun aSwipeAsksFirstAndSendsOnlyOnTheYes() {
        openRow()

        compose.onNode(row).performTouchInput { swipeLeft() }
        assertTheQuestionStays()
        tap(text(R.string.common_cancel))
        waitUntilGone(question, "Cancel closes the question")
        letRun(1_000)
        assertTrue("Cancel keeps the row", exists(row))
        assertEquals("Cancel sends nothing", emptyList<TabActionRequest>(), hub.receivedTabActions())

        compose.onNode(row).performTouchInput { swipeLeft() }
        assertTheQuestionStays()
        tap(words.delete)
        assertSentOnce()
    }

    @Test
    fun theLongPressMenuAsksFirstAndSendsOnlyOnTheYes() {
        openRow()

        compose.onNode(row).performTouchInput { longClick() }
        tap(words.delete)
        assertTheQuestionStays()
        assertEquals("the question comes first", emptyList<TabActionRequest>(), hub.receivedTabActions())

        tap(words.delete)
        assertSentOnce()
    }

    private fun openRow() {
        launch()
        tap(tab("Diary"))
        shown(row, "the message's row is drawn").performScrollTo()
    }

    /** The question is up, and still up a moment later, over its row, which is still there. */
    private fun assertTheQuestionStays() {
        shown(question)
        letRun(1_500)
        assertTrue("the question stays up", exists(question))
        assertTrue("the row stays while the question is up", exists(row))
    }

    private fun assertSentOnce() {
        waitFor("the yes sends the action") { hub.receivedTabActions() == sent }
        waitUntilGone(row, "the module's new document drops the row")
        letRun(1_000)
        assertEquals("no second action", sent, hub.receivedTabActions())
        assertInFront()
    }
}
