package familyhub.app.scenarios

import androidx.compose.ui.test.hasAnyAncestor
import androidx.compose.ui.test.hasTestTag
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.isDialog
import familyhub.app.DebugLaunch
import familyhub.hubkit.tabs.TabActionRequest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Test

/**
 * A row's page on the fake hub's people-and-pages sample («Diary» with `fakePeople YES`): from the list to the page, an
 * action that changes it, a destructive one that asks first and takes the row and the page away, and the edit form
 * (`fh:ios/FamilyHubUITests/PeoplePagesUITests.swift`, family-hub v1.17.1).
 */
class RowPageScenarios : AppScenario() {
    private val row = hasTestTag("row.today.t1")
    private val title = hasTestTag("page.title")

    private fun openPage() {
        launch(DebugLaunch.EXTRA_PEOPLE to "YES")
        tap(tab("Diary"))
        tap(row)
        shown(title, "the page opens")
    }

    @Test
    fun anActionChangesThePageAndADeletedRowTakesItAway() {
        openPage()
        assertEquals("looking sends nothing", emptyList<TabActionRequest>(), hub.receivedTabActions())

        tap(hasTestTag("pageAction.snooze"))
        shown("Snoozed", "the module's words")
        shown("snoozed", "the page is read again with its new badge")
        // They stand over the end of the page for a while, where the next button is.
        waitUntilGone(hasText("Snoozed"), "the module's words leave")

        tap(hasTestTag("pageAction.delete"))
        shown("Delete this task?")
        assertEquals("nothing before the yes", listOf(TabActionRequest("today", "t1", "snooze")), hub.receivedTabActions())
        tap(hasText("Delete task") and hasAnyAncestor(isDialog()))

        waitUntilGone(title, "the page goes with its row")
        shown(hasTestTag("row.today.t2"), "back on the list")
        assertFalse(exists(row))
        assertInFront()
    }

    @Test
    fun editSendsTheValuesAndThePageShowsThem() {
        openPage()
        tap(hasTestTag("page.edit"))
        tap(hasTestTag("people.people.carlos"))
        tap(hasTestTag("form.submit"))

        waitFor("the form is sent") { hub.receivedForms().size == 1 }
        val sent = hub.receivedForms().single().request
        assertEquals(TabActionRequest("today", "t1", "edit"), sent.opener)
        assertEquals("alice,bella,carlos", sent.values["people"])
        waitUntilGone(hasTestTag("form.submit"), "the form closes")
        shown("Carlos", "the page shows the new person")
    }
}
