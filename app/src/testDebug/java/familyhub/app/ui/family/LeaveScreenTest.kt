package familyhub.app.ui.family

import android.content.Context
import androidx.annotation.StringRes
import androidx.compose.ui.test.assertIsEnabled
import androidx.compose.ui.test.assertIsNotEnabled
import androidx.compose.ui.test.hasClickAction
import androidx.compose.ui.test.hasSetTextAction
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.isHeading
import androidx.compose.ui.test.junit4.StateRestorationTester
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.test.performTextReplacement
import androidx.test.core.app.ApplicationProvider
import androidx.test.espresso.Espresso
import familyhub.app.R
import familyhub.app.model.AppModel
import familyhub.app.model.FakeAppEnvironment
import familyhub.app.theme.FamilyHubTheme
import familyhub.app.ui.AppRoot
import familyhub.fakehub.FakeHub
import familyhub.fakehub.Scenario
import familyhub.hubkit.client.HubApi
import familyhub.hubkit.models.Account
import familyhub.hubkit.models.SelfDelete
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.MainScope
import kotlinx.coroutines.cancel
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

/**
 * «Delete my account» through the whole app on a `FakeHub`: the row, the name to type, the farewell, and the refusals that
 * explain themselves (`fh:ios/FamilyHubUITests/LeaveUITests.swift`, family-hub v1.17.1).
 */
@RunWith(RobolectricTestRunner::class)
@Config(qualifiers = "w360dp-h1600dp-xhdpi")
class LeaveScreenTest {
    @get:Rule
    val compose = createComposeRule()

    private val scope = MainScope()
    private val context: Context = ApplicationProvider.getApplicationContext()

    @After
    fun tearDown() = scope.cancel()

    private fun text(@StringRes id: Int, vararg args: Any) = context.getString(id, *args)

    /** The app on the Family tab of [scenario], a fresh step-up so that no prompt is asked. */
    private fun open(
        scenario: Scenario,
        conditions: FakeHub.Conditions = FakeHub.Conditions(),
        client: (FakeHub) -> HubApi = { it },
    ): AppModel {
        val model = model(FakeHub(scenario, conditions, stepUpFresh = true), client)
        compose.setContent { FamilyHubTheme(darkTheme = false) { AppRoot(model) } }
        start(model)
        return model
    }

    private fun model(fake: FakeHub, client: (FakeHub) -> HubApi = { it }) = AppModel(
        FakeAppEnvironment(
            listOf(fake), language = { "en" }, words = { id, args -> context.getString(id, *args.toTypedArray()) }, client = client,
        ),
        scope,
    )

    private fun start(model: AppModel) {
        compose.runOnUiThread { model.start() }
        compose.waitForIdle()
        compose.onNodeWithText(text(R.string.tab_account)).performClick()
        compose.waitForIdle()
    }

    private fun openPage() {
        compose.onNode(hasText(text(R.string.leave_row)) and hasClickAction()).performScrollTo().performClick()
        compose.waitForIdle()
    }

    private val button get() = compose.onNode(hasText(text(R.string.leave_button)) and hasClickAction())

    /** The field has a name of its own: a screen reader says what to type in it. */
    private fun type(name: String) {
        compose.onNode(hasSetTextAction() and hasText(text(R.string.onboarding_name_label))).performTextReplacement(name)
        compose.waitForIdle()
    }

    @Test
    fun aMemberTypesTheirNameConfirmsAndTheHubIsGone() {
        val model = open(Scenario.LeaveMember)
        compose.onNodeWithText(text(R.string.leave_footer, "Our Family")).assertExists()
        openPage()

        compose.onNodeWithText(text(R.string.leave_headline, "Our Family")).assertExists()
        button.assertIsNotEnabled()
        type("Alice")
        button.assertIsNotEnabled()
        type("bella")
        button.assertIsNotEnabled()
        type("Bella")
        button.assertIsEnabled()
        button.performScrollTo().performClick()
        compose.waitForIdle()

        compose.onNodeWithText(text(R.string.leave_done_title)).assertExists()
        compose.onNodeWithText(text(R.string.leave_done_text)).assertExists()
        assertNull("the tabs are gone", model.active)

        compose.onNodeWithText(text(R.string.common_close)).performClick()
        compose.waitForIdle()
        compose.onNodeWithText(text(R.string.demo_start)).assertExists()
    }

    @Test
    fun theLastOwnerIsToldWhyAndOfferedDeletingTheFamily() {
        open(Scenario.LeaveLastOwner)
        // The row stands without its footer: the page says why not.
        compose.onNodeWithText(text(R.string.leave_footer, "Hilltop Family")).assertDoesNotExist()
        openPage()

        compose.onNodeWithText(text(R.string.leave_last_owner, "Hilltop Family")).assertExists()
        compose.onNode(hasSetTextAction()).assertDoesNotExist()

        compose.onNode(hasText(text(R.string.delete_button)) and hasClickAction()).performClick()
        compose.waitForIdle()
        compose.onNodeWithText(text(R.string.delete_title, "Hilltop Family")).assertExists()

        // F12 took the page's place: back leads to the root.
        compose.onNodeWithContentDescription(text(R.string.ios_back)).performClick()
        compose.waitForIdle()
        compose.onNode(hasText(text(R.string.leave_row)) and hasClickAction()).assertExists()
    }

    @Test
    fun theSuperadminIsToldWhyNot() {
        open(Scenario.LeaveSuperadmin)
        openPage()

        compose.onNodeWithText(text(R.string.leave_superadmin)).assertExists()
        compose.onNode(hasSetTextAction()).assertDoesNotExist()
        compose.onNode(hasText(text(R.string.delete_button)) and hasClickAction()).assertDoesNotExist()
    }

    @Test
    fun aRefusalInAnswerTurnsThePageIntoItsExplanation() {
        open(Scenario.LeaveMember, FakeHub.Conditions(selfDeleteRefusal = SelfDelete.LastOwner))
        openPage()
        type("Bella")
        button.performScrollTo().performClick()
        compose.waitForIdle()

        compose.onNodeWithText(text(R.string.leave_last_owner, "Our Family")).assertExists()
        compose.onNode(hasSetTextAction()).assertDoesNotExist()
        compose.onNodeWithText(text(R.string.error_title)).assertDoesNotExist()
    }

    /** The activity is made again (a rotation): the typed name stays. */
    @Test
    fun whatWasTypedSurvivesARotation() {
        val model = model(FakeHub(Scenario.LeaveMember, stepUpFresh = true))
        val restoration = StateRestorationTester(compose)
        restoration.setContent { FamilyHubTheme(darkTheme = false) { AppRoot(model) } }
        start(model)
        openPage()
        type("Bella")

        restoration.emulateSavedInstanceStateRestore()
        compose.waitForIdle()

        button.assertIsEnabled()
    }

    /** Neither «Back» nor a tap on the tab leaves the page while the hub deletes the account: the farewell finds the person. */
    @Test
    fun thePageStaysWhileTheHubWorks() {
        val gate = CompletableDeferred<Unit>()
        val model = open(Scenario.LeaveMember) { fake ->
            object : HubApi by fake {
                override suspend fun deleteMe(confirm: String) {
                    gate.await()
                    fake.deleteMe(confirm)
                }
            }
        }
        openPage()
        type("Bella")
        button.performScrollTo().performClick()
        compose.waitForIdle()

        compose.onNodeWithContentDescription(text(R.string.ios_back)).performClick()
        Espresso.pressBackUnconditionally()
        compose.onNodeWithText(text(R.string.tab_account)).performClick()
        compose.waitForIdle()
        compose.onNodeWithText(text(R.string.leave_headline, "Our Family")).assertExists()

        gate.complete(Unit)
        compose.waitForIdle()
        compose.onNodeWithText(text(R.string.leave_done_title)).assertExists()
        assertNull(model.active)
    }

    private fun comeBack(model: AppModel) {
        compose.runOnUiThread { runBlocking { model.active!!.sceneBecameActive() } }
        compose.waitForIdle()
    }

    /** Another owner joined while the app was away: the page asks the hub again instead of keeping its refusal. */
    @Test
    fun aRefusalIsAskedAgainWhenTheAppComesBack() {
        val model = open(Scenario.LeaveMember, FakeHub.Conditions(selfDeleteRefusal = SelfDelete.LastOwner))
        openPage()
        type("Bella")
        button.performScrollTo().performClick()
        compose.waitForIdle()
        compose.onNodeWithText(text(R.string.leave_last_owner, "Our Family")).assertExists()

        comeBack(model)

        compose.onNodeWithText(text(R.string.leave_headline, "Our Family")).assertExists()
        button.assertIsEnabled()
    }

    /** The hub may have deleted the person's session already: a read would end in its sign-in, over the farewell to come. */
    @Test
    fun nothingIsReadWhileTheHubWorks() {
        val gate = CompletableDeferred<Unit>()
        var reads = 0
        val model = open(Scenario.LeaveMember) { fake ->
            object : HubApi by fake {
                override suspend fun account(): Account {
                    reads++
                    return fake.account()
                }

                override suspend fun deleteMe(confirm: String) {
                    gate.await()
                    fake.deleteMe(confirm)
                }
            }
        }
        openPage()
        type("Bella")
        button.performScrollTo().performClick()
        compose.waitForIdle()
        val before = reads

        comeBack(model)
        assertEquals(before, reads)

        gate.complete(Unit)
        compose.waitForIdle()
        compose.onNodeWithText(text(R.string.leave_done_title)).assertExists()
    }

    /** The refusal comes after the app was left and opened again: it is this visit's answer, and stays. */
    @Test
    fun aRefusalThatComesAfterTheAppIsBackStays() {
        val gate = CompletableDeferred<Unit>()
        val model = open(Scenario.LeaveMember, FakeHub.Conditions(selfDeleteRefusal = SelfDelete.LastOwner)) { fake ->
            object : HubApi by fake {
                override suspend fun deleteMe(confirm: String) {
                    gate.await()
                    fake.deleteMe(confirm)
                }
            }
        }
        openPage()
        type("Bella")
        button.performScrollTo().performClick()
        compose.waitForIdle()
        comeBack(model)

        gate.complete(Unit)
        compose.waitForIdle()

        compose.onNodeWithText(text(R.string.leave_last_owner, "Our Family")).assertExists()
        compose.onNode(hasSetTextAction()).assertDoesNotExist()
    }

    /** The hub stopped offering it while the page was open: back to the root, where the row is gone too. */
    @Test
    fun thePageClosesWhenTheHubOffersItNoLonger() {
        lateinit var hub: FakeHub
        val model = open(Scenario.LeaveMember) { fake -> fake.also { hub = it } }
        openPage()
        hub.setConditions(FakeHub.Conditions(selfDelete = false))

        comeBack(model)

        compose.onNodeWithText(text(R.string.account_logout)).assertExists()
        compose.onNodeWithText(text(R.string.leave_row)).assertDoesNotExist()
    }

    @Test
    fun whatWasTypedIsForgottenWithThePage() {
        open(Scenario.LeaveMember)
        openPage()
        type("Bella")
        compose.onNodeWithContentDescription(text(R.string.ios_back)).performClick()
        compose.waitForIdle()

        openPage()

        compose.onNode(hasText(text(R.string.leave_row)) and isHeading()).assertExists()
        button.assertIsNotEnabled()
    }

    @Test
    fun anOlderHubHasNoRow() {
        open(Scenario.LeaveMember, FakeHub.Conditions(selfDelete = false))
        compose.onNodeWithText(text(R.string.account_logout)).assertExists()
        compose.onNodeWithText(text(R.string.leave_row)).assertDoesNotExist()
    }
}
