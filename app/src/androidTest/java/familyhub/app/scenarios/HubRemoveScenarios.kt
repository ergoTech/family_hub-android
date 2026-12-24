package familyhub.app.scenarios

import androidx.compose.ui.test.hasClickAction
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.onAllNodesWithContentDescription
import androidx.compose.ui.test.onLast
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import familyhub.app.DebugLaunch
import familyhub.app.R
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * The hub page's «Remove» of a saved hub: its question stays up over the row, and the row goes only once the hub is
 * removed (`fh:ios/FamilyHubUITests/HubRemoveUITests.swift`, family-hub v1.16.0). Android has a bin on the row where iOS
 * has a swipe.
 */
class HubRemoveScenarios : AppScenario() {
    @Test
    fun theBinAsksFirstAndRemovesOnTheYes() {
        launch(DebugLaunch.EXTRA_SECOND_HUB to "YES")
        tap(tab(text(R.string.tab_account)))
        tap(hasText(hub.origin, substring = true))
        val row = hasText(DebugLaunch.SECOND_ORIGIN, substring = true)
        val question = hasText(text(R.string.ios_hub_remove_confirm, DebugLaunch.SECOND_ORIGIN))
        val saved = { model.hubs.map { it.origin } }
        shown(row, "the second hub's row is drawn")

        // Each row has its own bin; the second hub's is the last. The question names the hub it is about.
        compose.onAllNodesWithContentDescription(text(R.string.ios_hub_remove)).onLast().performScrollTo().performClick()
        shown(question)
        letRun(1_500)
        assertTrue("the question stays up", exists(question))
        // The question names the address too, but only the row takes a tap.
        assertTrue("the row stays while the question is up", exists(row and hasClickAction()))
        assertEquals("the hub stays while the question is up", listOf(hub.origin, DebugLaunch.SECOND_ORIGIN), saved())

        tap(text(R.string.ios_hub_remove))
        waitUntilGone(row, "the removed hub's row goes")
        assertEquals(listOf(hub.origin), saved())
        assertInFront()
    }
}
