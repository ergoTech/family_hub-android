package familyhub.app.scenarios

import androidx.compose.ui.test.assertIsEnabled
import androidx.compose.ui.test.assertIsNotEnabled
import androidx.compose.ui.test.hasSetTextAction
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.performTextInput
import familyhub.app.R
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Test

/**
 * «Delete my account»: the person types their own name, and the hub is forgotten on the device; the last owner is told
 * why not (`fh:ios/FamilyHubUITests/LeaveUITests.swift`, family-hub v1.17.1). The other
 * refusals and the prompt's cancelling are Robolectric cases (`LeaveScreenTest`, `LeaveModelTest`).
 */
class LeaveScenarios : AppScenario() {
    private val button get() = button(text(R.string.leave_button))
    private val field = hasSetTextAction()

    private fun openPage(scenario: String) {
        launch(scenario = scenario)
        hub.grantStepUp()
        tap(tab(text(R.string.tab_account)))
        tap(button(text(R.string.leave_row)))
    }

    @Test
    fun aMemberTypesTheirNameConfirmsAndTheHubIsGone() {
        openPage("leave-member")
        shown(text(R.string.leave_headline, "Our Family"))
        shown(button, "disabled until the name is typed").assertIsNotEnabled()

        shown(field).performTextInput("Bella")
        shown(button, "the person's own name enables it").assertIsEnabled()
        tap(button)

        shown(text(R.string.leave_done_title), "the person's farewell")
        assertNull(model.active)
        tap(text(R.string.common_close))
        shown(button(text(R.string.demo_start)), "no hub is left: the welcome")
        assertFalse(exists(tab(text(R.string.tab_account))))
        assertInFront()
    }

    @Test
    fun theLastOwnerIsOfferedDeletingTheWholeFamily() {
        openPage("leave-last-owner")
        shown(text(R.string.leave_last_owner, "Hilltop Family"), "why not")
        assertFalse("no form", exists(field))

        tap(button(text(R.string.delete_button)))

        shown(hasText(text(R.string.delete_title, "Hilltop Family")), "the family's deletion page")
    }
}
