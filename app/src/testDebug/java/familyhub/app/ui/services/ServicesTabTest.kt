package familyhub.app.ui.services

import android.content.Context
import androidx.annotation.StringRes
import androidx.compose.ui.test.assertIsEnabled
import androidx.compose.ui.test.assertIsNotEnabled
import androidx.compose.ui.test.hasClickAction
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onLast
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.test.onRoot
import androidx.compose.ui.test.printToString
import androidx.test.core.app.ApplicationProvider
import familyhub.app.R
import familyhub.app.model.AppModel
import familyhub.app.model.AppTab
import familyhub.app.model.FakeAppEnvironment
import familyhub.app.theme.FamilyHubTheme
import familyhub.app.ui.AppRoot
import familyhub.fakehub.FakeHub
import familyhub.fakehub.Scenario
import kotlinx.coroutines.MainScope
import kotlinx.coroutines.cancel
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config

/**
 * The Services tab through the whole app on a `FakeHub`: C1's rows by who looks, C2's sections by who looks, the tab pin,
 * the owner's switch and «Who can use it», revoking a connection and leaving a service. The iPhone app's UI tests have no
 * such case: these are Android's own.
 */
@RunWith(RobolectricTestRunner::class)
@Config(qualifiers = "w360dp-h1800dp-xhdpi")
class ServicesTabTest {
    @get:Rule
    val compose = createComposeRule()

    private val scope = MainScope()
    private val context: Context = ApplicationProvider.getApplicationContext()

    @After
    fun tearDown() = scope.cancel()

    private fun text(@StringRes id: Int, vararg args: Any) = context.getString(id, *args)

    /** The list's first line, for a person with the "all in one" connector under it. */
    private val listIntro: String
        get() = text(R.string.ios_bundle_intro, text(R.string.ios_bundle_title).replace(' ', Typography.nbsp))

    /** Opens the app on [scenario], on the Services tab. The step-up is fresh, so a write needs no prompt. */
    private fun open(scenario: Scenario = Scenario.Default, conditions: FakeHub.Conditions = FakeHub.Conditions()): Pair<AppModel, FakeHub> {
        val fake = FakeHub(scenario, conditions, stepUpFresh = true)
        val model = AppModel(FakeAppEnvironment(listOf(fake), language = { "en" }), scope)
        compose.setContent { FamilyHubTheme(darkTheme = false) { AppRoot(model) } }
        compose.runOnUiThread { model.start() }
        compose.waitForIdle()
        // The tab's label is also C1's title: the tab is the one that clicks.
        compose.onNode(hasText(text(R.string.tab_connect)) and hasClickAction()).performClick()
        compose.waitForIdle()
        return model to fake
    }

    /** Frames, with the looper let go, until [label] is shown (at most five seconds): the hub answers off the UI thread. */
    private fun settleUntil(label: String) {
        val end = System.currentTimeMillis() + 5_000
        while (System.currentTimeMillis() < end) {
            compose.mainClock.advanceTimeByFrame()
            shadowOf(android.os.Looper.getMainLooper()).idle()
            if (compose.onAllNodesWithText(label).fetchSemanticsNodes().isNotEmpty()) return
            Thread.sleep(20)
        }
        throw AssertionError("\"$label\" never showed up. On screen:\n" + compose.onRoot().printToString(maxDepth = 12))
    }

    private fun tap(label: String) {
        settleUntil(label)
        val node = compose.onNodeWithText(label)
        // A sheet or a short page has no scroll to reach the row with: it is on screen already.
        try {
            node.performScrollTo()
        } catch (_: AssertionError) {
        }
        node.performClick()
        compose.waitForIdle()
    }

    private fun assertShown(label: String) {
        settleUntil(label)
        compose.onNodeWithText(label).assertExists()
    }

    private fun assertAbsent(label: String) = compose.onNodeWithText(label).assertDoesNotExist()

    private fun tabBarHas(label: String): Boolean =
        compose.onAllNodesWithText(label).fetchSemanticsNodes().isNotEmpty()

    // C1

    @Test
    fun anOwnerSeesEveryServiceWithItsStatus() {
        open()

        assertShown(listIntro)
        assertShown("Школьный дневник")
        assertShown("Фотоальбом")
        assertEquals(2, compose.onAllNodesWithText(text(R.string.service_ok)).fetchSemanticsNodes().size)
    }

    @Test
    fun aServiceInTroubleShowsItsStatusAndWhy() {
        open(Scenario.Trouble)

        assertShown(text(R.string.service_setup))
        assertShown(text(R.string.service_down))
        assertShown("The portal does not answer (HTTP 503).")
    }

    @Test
    fun aMemberSeesWhatTheOwnerSwitchedOn() {
        open(Scenario.Member)

        assertShown("Школьный дневник")
    }

    @Test
    fun anEmptyHubOffersTheSuperadminTheInstall() {
        val (model, _) = open(Scenario.Fresh)

        assertShown(text(R.string.connect_empty_title))
        assertShown(text(R.string.connect_empty_admin))
        tap(text(R.string.connect_empty_install))
        assertEquals(AppTab.Admin, model.tab)
        // The Admin tab lands on its install screen.
        assertShown(text(R.string.deploy_title))
    }

    // C2

    @Test
    fun aServicesPageHasItsSectionsAndTheOwnersRows() {
        open()

        tap("Школьный дневник")

        assertShown(text(R.string.ios_services_open))
        assertShown(text(R.string.ios_services_pin))
        assertShown(text(R.string.ios_services_connect_title))
        assertShown(text(R.string.connect_enabled))
        assertShown(text(R.string.access_title))
        assertShown(text(R.string.access_all))
        // The family's service, set up: the owner's Setup row says so.
        assertShown(text(R.string.connect_setup))
        assertShown(text(R.string.connect_setup_done))
        // The connect section is closed: its address is not shown.
        assertAbsent(text(R.string.connect_address))
    }

    @Test
    fun aMemberSeesNoOwnersRowsOnAServicesPage() {
        open(Scenario.Member)

        tap("Школьный дневник")

        assertShown(text(R.string.ios_services_connect_title))
        assertAbsent(text(R.string.connect_enabled))
        assertAbsent(text(R.string.access_title))
        assertAbsent(text(R.string.connect_setup))
    }

    @Test
    fun theConnectSectionOpensWithTheAddressAndTheConnections() {
        open()
        tap("Школьный дневник")
        // Alice connected the school diary to ChatGPT.
        assertShown(text(R.string.ios_services_connect_some, "ChatGPT"))

        tap(text(R.string.ios_services_connect_title))

        assertShown(text(R.string.connect_address))
        assertShown(text(R.string.connect_connections))
        assertShown("ChatGPT")
        assertShown("Claude")
    }

    @Test
    fun revokingSomeoneElsesConnectionAsksFirstAndSaysSo() {
        open()
        tap("Школьный дневник")
        tap(text(R.string.ios_services_connect_title))
        val revoke = text(R.string.connect_revoke)

        // The owner sees both people's connections: Bob's is the second revoke button.
        compose.onAllNodesWithText(revoke)[1].performScrollTo().performClick()
        compose.waitForIdle()
        assertShown(text(R.string.connect_revoke_confirm, "Claude", "“Школьный дневник”"))
        assertShown(text(R.string.connect_revoke_other, "Боб"))
        compose.onNodeWithText(text(R.string.common_cancel)).performClick()
        compose.waitForIdle()
        assertEquals(2, compose.onAllNodesWithText(revoke).fetchSemanticsNodes().size)

        compose.onAllNodesWithText(revoke)[1].performScrollTo().performClick()
        compose.waitForIdle()
        compose.onAllNodesWithText(revoke).onLast().performClick()
        compose.waitForIdle()

        assertEquals(1, compose.onAllNodesWithText(revoke).fetchSemanticsNodes().size)
        assertShown(text(R.string.connect_revoked, "Claude"))
    }

    @Test
    fun thePinTakesTheTabOutOfTheBarAndBack() {
        open()
        assertTrue("the diary's tab is in the bar", compose.onAllNodesWithText("Diary").fetchSemanticsNodes().isNotEmpty())
        tap("Школьный дневник")

        tap(text(R.string.ios_services_pin))
        assertFalse("the tab left the bar", tabBarHas("Diary"))

        tap(text(R.string.ios_services_pin))
        assertTrue("the tab is back", tabBarHas("Diary"))
    }

    @Test
    fun anOlderHubWithoutPinsShowsNoPinSwitch() {
        open(conditions = FakeHub.Conditions(tabPins = FakeHub.TabPinMode.Unsupported))
        tap("Школьный дневник")

        assertShown(text(R.string.ios_services_open))
        assertAbsent(text(R.string.ios_services_pin))
        assertAbsent(text(R.string.ios_services_pin_footer))
    }

    @Test
    fun theOwnersSwitchTurnsTheServiceOff() {
        val (_, fake) = open()
        tap("Фотоальбом")

        tap(text(R.string.connect_enabled))

        assertShown(text(R.string.connect_enabled_off))
        assertEquals(false, runBlocking { fake.account() }.modules.first { it.id == "photos" }.enabled)
        // Off: no connect section any more.
        assertAbsent(text(R.string.ios_services_connect_title))
    }

    @Test
    fun whoCanUseItSavesTheChosenPeople() {
        val (_, fake) = open()
        tap("Школьный дневник")

        tap(text(R.string.access_title))
        // The sheet: the whole family first; «Selected people» lists the owner, locked, and Bob to tick.
        tap(text(R.string.access_selected))
        assertShown(text(R.string.access_owner))
        compose.onNodeWithText(text(R.string.common_save)).assertIsEnabled()
        tap("Боб")
        tap(text(R.string.common_save))

        assertEquals(listOf("school:selected:per_bob"), fake.receivedAccessChanges())
        assertShown(text(R.string.access_you_and, "Боб"))
    }

    @Test
    fun theSaveOfAnUntouchedSheetIsOff() {
        open()
        tap("Школьный дневник")
        tap(text(R.string.access_title))

        compose.onNodeWithText(text(R.string.common_save)).assertIsNotEnabled()
    }

    @Test
    fun aBareCardsPageSaysWhyItIsThereAndOffersNothingElse() {
        val (_, fake) = open(Scenario.PersonalOff)
        // Bob is signed in to the switched-off notebook: its bare card is in the list, the diary is not.
        assertShown("Блокнот")
        assertShown(text(R.string.connect_leaving_off))
        tap("Блокнот")

        assertShown(text(R.string.connect_leaving_off))
        assertAbsent(text(R.string.ios_services_open))
        assertEquals(1, runBlocking { fake.account() }.leaving.size)
    }

    @Test
    fun leavingASwitchedOffServiceAsksFirstThenGoesBackToTheList() {
        val (_, fake) = open(Scenario.PersonalOff)
        tap("Блокнот")

        tap(text(R.string.setup_signout))
        assertShown(text(R.string.setup_signout_text_off))
        // A snackbar goes by on the idle clock: hold it.
        compose.mainClock.autoAdvance = false
        compose.onAllNodesWithText(text(R.string.setup_signout)).onLast().performClick()
        settleUntil(text(R.string.setup_signout_done, "“Блокнот”"))
        // The page leaves with a transition; the snackbar (four seconds) is still up after it.
        compose.mainClock.advanceTimeBy(1_000)

        // The bare card is gone, and the list says so.
        assertTrue(runBlocking { fake.account() }.leaving.isEmpty())
        assertAbsent("Блокнот")
        // Back on the list, not on a «not found» page.
        assertAbsent(text(R.string.notfound_title))
        assertShown(listIntro)
    }

    @Test
    fun theBackArrowGoesBackToTheList() {
        open()
        tap("Школьный дневник")

        compose.onNodeWithContentDescription(text(R.string.ios_back)).performClick()
        compose.waitForIdle()

        assertShown(listIntro)
    }
}
