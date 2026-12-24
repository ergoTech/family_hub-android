package familyhub.app.scenarios

import androidx.compose.ui.test.hasClickAction
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.hasTextExactly
import androidx.compose.ui.test.performScrollTo
import familyhub.app.R
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Test

/**
 * «Try the demo» from the welcome screen of an app with no hub: the strip that says so is over every tab, each tab has
 * the sample family's content, and leaving shows the welcome again with no saved hub
 * (`fh:ios/FamilyHubUITests/DemoUITests.swift`, family-hub v1.17.1). The demo's row pages, forms and refusals are not in
 * this app yet, and its second parent is still Sam, whom v1.17.1 calls Bob: the catalogue's own words name Sam.
 */
class DemoScenarios : AppScenario() {
    private val badge get() = hasText(text(R.string.demo_badge_label))
    private val start get() = button(text(R.string.demo_start))

    private fun enterDemo() {
        launch(scenario = "signed-out")
        tap(start)
        shown(badge, "the demo says that it is one")
    }

    private fun openTab(label: String) {
        tap(tab(label))
        shown(badge, "the badge is on the $label tab")
    }

    @Test
    fun everyTabHasTheBadgeAndItsContent() {
        enterDemo()
        shown("Check Bella's homework", "the demo opens on Reminders")

        openTab("Diary")
        shown("Parent meeting")
        openTab(text(R.string.tab_connect))
        listOf("Bank", "Photo Album", "School Diary").forEach { shown(it, "the demo family's services").performScrollTo() }
        openTab(text(R.string.tab_account))
        shown("Sam", "the people of the family")
        openTab(text(R.string.tab_admin))
        shown("Weather", "the hub's modules")
    }

    @Test
    fun chatGPTShowsItsSheetAndClaudeExplainsItself() {
        enterDemo()
        openTab(text(R.string.tab_connect))
        tap("School Diary")
        tap(text(R.string.ios_services_connect_title))

        tap(text(R.string.connect_chatgpt))
        shown(text(R.string.connect_chatgpt_sheet_step1), "the same sheet as on a real hub")
        assertFalse("nothing of the demo leaves the device", exists(button(text(R.string.connect_chatgpt_sheet_share))))
        tap(hasTextExactly(text(R.string.common_done)) and hasClickAction())
        waitUntilGone(hasText(text(R.string.connect_chatgpt_sheet_step1)), "the sheet closed")

        tap(text(R.string.connect_claude))
        shown(text(R.string.demo_cant_claude), "one sentence instead of opening Claude")
        assertInFront()
    }

    @Test
    fun leavingShowsTheWelcomeAgainWithNoHub() {
        enterDemo()
        shown(tab("Reminders"))

        tap(text(R.string.demo_leave))

        shown(start, "back on the welcome screen")
        shown(text(R.string.ios_scan_title), "the real ways in are there")
        assertFalse("no tabs: no hub was added", exists(tab(text(R.string.tab_connect))))
        assertFalse(exists(badge))
        assertNull(model.active)
        assertEquals(emptyList<Any>(), model.env.savedHubs())
    }
}
