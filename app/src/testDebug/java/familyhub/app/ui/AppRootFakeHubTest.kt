package familyhub.app.ui

import androidx.compose.ui.test.SemanticsMatcher
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.semantics.Role
import android.content.Context
import androidx.annotation.StringRes
import androidx.compose.ui.test.assertCountEquals
import androidx.compose.ui.test.hasClickAction
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.test.core.app.ApplicationProvider
import familyhub.app.R
import familyhub.app.model.AppModel
import familyhub.app.model.FakeAppEnvironment
import familyhub.app.model.HubProblem
import familyhub.app.model.HubState
import familyhub.app.theme.FamilyHubTheme
import familyhub.fakehub.FakeHub
import familyhub.fakehub.Scenario
import kotlinx.coroutines.MainScope
import kotlinx.coroutines.cancel
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner

/** The root on `FakeHub`'s scenarios: what the debug launch's `fakeHub` and `fakeState` show. */
@RunWith(RobolectricTestRunner::class)
class AppRootFakeHubTest {
    @get:Rule
    val compose = createComposeRule()

    private val scope = MainScope()

    @After
    fun tearDown() = scope.cancel()

    @Test
    fun defaultOpensTheShellOfTheSuperadmin() {
        val model = show(Scenario.Default)

        assertEquals(HubState.Ready, model.active?.state)
        assertEquals("Alice", model.active?.person?.name)
        // The diary's tab (the leftmost, so the one that is open), Services, Family, Admin.
        compose.onNode(SemanticsMatcher.expectValue(SemanticsProperties.Role, Role.Tab) and hasText("Diary")).assertExists()
        compose.onNode(hasText(text(R.string.tab_connect)) and hasClickAction()).assertExists()
        compose.onNodeWithText(text(R.string.tab_account)).assertExists()
        compose.onNodeWithText(text(R.string.tab_admin)).assertExists()
    }

    @Test
    fun memberOpensTheShellWithoutAdmin() {
        val model = show(Scenario.Member)

        assertEquals("Bob", model.active?.person?.name)
        compose.onNodeWithText(text(R.string.tab_account)).assertExists()
        compose.onNodeWithText(text(R.string.tab_admin)).assertDoesNotExist()
    }

    @Test
    fun signedOutOpensTheOnboardingNotAHub() {
        val model = show(Scenario.SignedOut)

        // No hub is saved: O1.
        assertNull(model.active)
        compose.onNodeWithText(text(R.string.ios_welcome_text)).assertExists()
        compose.onAllNodesWithText(text(R.string.tab_connect)).assertCountEquals(0)
    }

    @Test
    fun offlineShowsTheHubOfflineProblem() {
        val model = show(Scenario.Default, FakeHub.Conditions(offline = true))

        assertEquals(HubState.Problem(HubProblem.Unreachable), model.active?.state)
        compose.onNodeWithText(text(R.string.offline_title)).assertExists()
        compose.onNodeWithText(text(R.string.offline_retry)).assertExists()
    }

    @Test
    fun retryReachesTheHubOnceItAnswers() {
        val hub = FakeHub(Scenario.Default, FakeHub.Conditions(unreachable = true))
        val model = show(hub)
        assertEquals(HubState.Problem(HubProblem.Unreachable), model.active?.state)

        hub.setConditions(FakeHub.Conditions())
        compose.onNodeWithText(text(R.string.offline_retry)).performClick()
        compose.waitForIdle()

        assertEquals(HubState.Ready, model.active?.state)
    }

    private fun show(scenario: Scenario, conditions: FakeHub.Conditions = FakeHub.Conditions()) =
        show(FakeHub(scenario, conditions))

    private fun show(hub: FakeHub): AppModel {
        val model = AppModel(FakeAppEnvironment(listOf(hub), language = { "en" }), scope)
        compose.setContent { FamilyHubTheme(darkTheme = false) { AppRoot(model) } }
        compose.runOnUiThread { model.start() }
        compose.waitForIdle()
        return model
    }

    private fun text(@StringRes id: Int) = ApplicationProvider.getApplicationContext<Context>().getString(id)
}
