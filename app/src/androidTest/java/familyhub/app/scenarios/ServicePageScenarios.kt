package familyhub.app.scenarios

import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.test.SemanticsMatcher
import androidx.compose.ui.test.assertIsEnabled
import androidx.compose.ui.test.assertIsNotEnabled
import androidx.compose.ui.test.assertIsOff
import androidx.compose.ui.test.assertIsOn
import androidx.compose.ui.test.assertIsSelected
import androidx.compose.ui.test.hasClickAction
import androidx.compose.ui.test.hasContentDescription
import androidx.compose.ui.test.hasStateDescription
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.hasTextExactly
import familyhub.app.DebugLaunch
import familyhub.app.R
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * A service's page on a hub with tab pins where nothing is pinned yet: «Open» and «Show in tab bar» above a connect
 * section that is collapsed until it is opened, a pinned tab showing up in the bar, and «Who can use it»
 * (`fh:ios/FamilyHubUITests/ServicePageUITests.swift`, family-hub v1.16.0).
 */
class ServicePageScenarios : AppScenario() {
    private fun open(pins: String = "empty") {
        launch(DebugLaunch.EXTRA_TAB_PINS to pins)
        openService("school")
    }

    private val claude get() = button(text(R.string.connect_claude))
    private val diary = tab("Diary")
    private val pin get() = role(Role.Switch) and hasText(text(R.string.ios_services_pin))

    private fun role(role: Role) = SemanticsMatcher.expectValue(SemanticsProperties.Role, role)

    @Test
    fun theConnectSectionIsCollapsedAndOpensOnTap() {
        open()

        shown(text(R.string.ios_services_connect_some, "ChatGPT"), "the header says who it is connected to")
        assertFalse("collapsed: no assistant button", exists(claude))

        tap(text(R.string.ios_services_connect_title))
        shown(claude, "opened: the assistants' buttons show")

        tap(text(R.string.ios_services_connect_title))
        waitUntilGone(claude, "closed again")
    }

    @Test
    fun pinningAddsTheTabAndOpenPushesTheScreen() {
        open()
        shown(pin).assertIsOff()
        assertFalse("no module tab in the bar", exists(diary))

        tap(pin)
        shown(diary, "the pinned tab joins the bar")
        shown(pin).assertIsOn()

        tap(pin)
        waitUntilGone(diary, "unpinned: the tab leaves the bar")

        tap(text(R.string.ios_services_open))
        // The service's page is headed by the same word, so it is its switch that has to go.
        waitUntilGone(pin, "the module's screen is pushed over the service's page")
        shown(title("Diary"), "the module's screen")
        assertFalse("still not in the bar", exists(diary))
    }

    @Test
    fun anOlderHubHasNoPinSwitchButStillOpens() {
        launch(DebugLaunch.EXTRA_TAB_PINS to "none")
        shown(diary, "every tab is in the bar on such a hub")
        openService("school")

        assertFalse("no pins on an older hub", exists(pin))
        shown(button(text(R.string.ios_services_open)))
    }

    // Who can use it

    private val access get() = button(text(R.string.access_title))
    private val save get() = button(text(R.string.common_save))
    private val selectedPeople get() = button(text(R.string.access_selected))

    /** The sheet's segment: the row under the sheet says «Whole family» too, but is no radio button. */
    private val wholeFamily get() = role(Role.RadioButton) and hasText(text(R.string.access_all))

    @Test
    fun theOwnerPicksSelectedPeopleAndSaves() {
        open()
        val members = runBlocking { hub.account() }.members
        val owner = members.single { it.you }.name
        val bob = members.single { it.id == "per_bob" }.name
        shown(access and hasText(text(R.string.access_all)), "a service open to the family says so")
        tap(access)

        shown(wholeFamily).assertIsSelected()
        shown(save, "nothing to save yet").assertIsNotEnabled()
        assertFalse("no people while the whole family is in", exists(hasText(text(R.string.access_people))))

        tap(selectedPeople)
        shown(text(R.string.access_people))
        shown(hasText(owner) and hasText(text(R.string.access_owner)), "the owner is there, locked").assertIsNotEnabled()
        shown(text(R.string.access_footer))
        shown(save, "nobody but the owner is a change").assertIsEnabled()

        val tick = role(Role.Checkbox) and hasText(bob)
        shown(tick).assertIsOff()
        tap(tick)
        shown(tick).assertIsOn()
        tap(save)

        waitFor("the hub received the change") { hub.receivedAccessChanges() == listOf("school:selected:per_bob") }
        waitUntilGone(selectedPeople, "the sheet closed")
        shown(access and hasText(text(R.string.access_you_and, bob)), "the row names who is in")
    }

    @Test
    fun cancelLeavesTheAccessAsItWas() {
        open()
        tap(access)
        tap(selectedPeople)
        shown(text(R.string.access_people))

        tap(text(R.string.common_cancel))

        waitUntilGone(selectedPeople, "the sheet closed")
        shown(access and hasText(text(R.string.access_all)))
        letRun(500)
        assertEquals("nothing reached the hub", emptyList<String>(), hub.receivedAccessChanges())
    }

    // Connect to an assistant (`fh:ios/FamilyHubUITests/ChatGPTSheetUITests.swift`, family-hub v1.17.1)

    @Test
    fun chatGPTsSheetShowsTheStepsAndTheAddressAndOpensNothing() {
        open()
        tap(text(R.string.ios_services_connect_title))
        tap(text(R.string.connect_chatgpt))

        shown(text(R.string.connect_chatgpt_sheet_step1), "the sheet shows")
        shown(text(R.string.connect_chatgpt_sheet_lead))
        shown(text(R.string.connect_chatgpt_sheet_step2))
        shown(text(R.string.connect_chatgpt_sheet_step3))
        shown(hasContentDescription(text(R.string.connect_address)) and hasStateDescription("https://hub.example.org/mcp/school"))
        shown(button(text(R.string.connect_chatgpt_sheet_share)))
        assertInFront()

        // Copy confirms in place.
        tap(button(text(R.string.common_copy)))
        shown(button(text(R.string.common_copied)))

        // The Setup row of the page behind says «Done» too.
        tap(hasTextExactly(text(R.string.common_done)) and hasClickAction())
        waitUntilGone(hasText(text(R.string.connect_chatgpt_sheet_step1)), "the sheet closed")
        assertInFront()
        shown(claude, "back on the connect section")
    }

    // «All in one» (`fh:ios/FamilyHubUITests/BundleUITests.swift`, family-hub v1.17.1)

    @Test
    fun theBundlesSwitchesWriteTheCompleteList() {
        launch(DebugLaunch.EXTRA_TAB_PINS to "empty")
        tap(tab(text(R.string.tab_connect)))
        shown(text(R.string.ios_bundle_caption))
        tap(text(R.string.ios_bundle_title))
        shown(text(R.string.ios_bundle_header, "“Family Hub”"), "its page")

        val photos = role(Role.Switch) and hasText(serviceName("photos"))
        shown(photos).assertIsOn()
        tap(photos)
        waitFor("the hub received the change") { hub.receivedBundleWrites() == listOf("school") }
        shown(photos).assertIsOff()
        tap(photos)
        waitFor("the hub received the other") { hub.receivedBundleWrites() == listOf("school", "photos,school") }
        shown(photos).assertIsOn()
    }

    /**
     * The first half of `testTheBrowserKeyStepComesFirstThenTheSheet`: the step's button opens the hub in the browser,
     * which a fake hub has no page for.
     */
    @Test
    fun aPersonWithOnlyTheAppsKeyIsOfferedAKeyForTheBrowserFirst() {
        open()
        runBlocking { listOf("pk_iphone", "pk_mac").forEach { hub.deletePasskey(it) } }
        tap(text(R.string.ios_services_connect_title))

        tap(text(R.string.connect_chatgpt))
        shown(text(R.string.ios_services_browser_key_title), "the key step comes first")
        shown(button(text(R.string.ios_services_browser_key_action)))

        tap(text(R.string.common_cancel))
        waitUntilGone(hasText(text(R.string.ios_services_browser_key_title)))
        assertInFront()
        assertTrue("still on the service's page", exists(claude))
    }
}
