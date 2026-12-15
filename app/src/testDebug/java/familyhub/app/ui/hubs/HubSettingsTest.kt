package familyhub.app.ui.hubs

import android.content.ClipboardManager
import android.content.Context
import android.content.Intent
import androidx.annotation.StringRes
import androidx.compose.runtime.Composable
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.test.SemanticsMatcher
import androidx.compose.ui.test.assertIsNotSelected
import androidx.compose.ui.test.assertIsSelected
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.junit4.StateRestorationTester
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.test.onAllNodesWithContentDescription
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.test.core.app.ApplicationProvider
import androidx.test.espresso.Espresso
import familyhub.app.DebugLaunch
import familyhub.app.R
import familyhub.app.model.AppModel
import familyhub.app.model.AppTab
import familyhub.app.model.FakeAppEnvironment
import familyhub.app.model.HubState
import familyhub.app.theme.FamilyHubTheme
import familyhub.app.ui.AppRoot
import kotlinx.coroutines.MainScope
import kotlinx.coroutines.cancel
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner

/**
 * S1 on the debug launch's two hubs (`fakeHub default`, `fakeSecondHub YES`): the way to it, switching, removing, back
 * (`fh:ios/FamilyHubUITests/HubRemoveUITests.swift`, family-hub v1.11.0, and Android's own cases).
 */
@RunWith(RobolectricTestRunner::class)
class HubSettingsTest {
    @get:Rule
    val compose = createComposeRule()

    private val scope = MainScope()
    private val context: Context = ApplicationProvider.getApplicationContext()

    @After
    fun tearDown() = scope.cancel()

    @Test
    fun theFamilyTabLeadsToTheHubsScreen() {
        openHubScreen(launch())

        compose.onNodeWithText(text(R.string.ios_hub_version)).assertExists()
        compose.onNodeWithText("1.5.0").assertExists()
        row(FIRST).assertIsSelected()
        row(SECOND).performScrollTo().assertIsNotSelected()
    }

    @Test
    fun aTapOnAnotherHubSwitchesToItsLeftmostTab() {
        val model = openHubScreen(launch())

        row(SECOND).performScrollTo().performClick()
        compose.waitForIdle()

        assertEquals(SECOND, model.active?.saved?.origin)
        assertEquals(HubState.Ready, model.active?.state)
        assertEquals(model.leftmostTab, model.tab)
        // The new hub starts from scratch: its Family tab is on its root, and S1 has the tick on it.
        openHubScreen(model)
        row(SECOND).assertIsSelected()
        row(FIRST).performScrollTo().assertIsNotSelected()
    }

    @Test
    fun removingAsksFirstAndCancelKeepsTheHub() {
        val model = openHubScreen(launch())

        removeButton(1).performScrollTo().performClick()
        compose.onNodeWithText(text(R.string.ios_hub_remove_confirm, SECOND)).assertExists()
        compose.onNodeWithText(text(R.string.ios_hub_remove_text)).assertExists()
        compose.onNodeWithText(text(R.string.common_cancel)).performClick()
        compose.waitForIdle()

        compose.onNodeWithText(text(R.string.ios_hub_remove_confirm, SECOND)).assertDoesNotExist()
        assertEquals(2, model.hubs.size)
        row(SECOND).assertExists()
    }

    @Test
    fun removingAnotherHubStaysOnTheScreen() {
        val model = openHubScreen(launch())

        removeButton(1).performScrollTo().performClick()
        confirm()

        row(SECOND).assertDoesNotExist()
        row(FIRST).assertIsSelected()
        assertEquals(listOf(FIRST), model.env.savedHubs().map { it.origin })
        assertNull((model.env as FakeAppEnvironment).hubs[1].viewerId())
    }

    @Test
    fun removingTheActiveHubOpensTheNextAndTheLastOneTheWelcome() {
        val model = openHubScreen(launch())

        removeButton(0).performScrollTo().performClick()
        confirm()
        assertEquals(SECOND, model.active?.saved?.origin)
        assertEquals(model.leftmostTab, model.tab)

        openHubScreen(model)
        removeButton(0).performScrollTo().performClick()
        confirm()
        assertNull(model.active)
        compose.onNodeWithText(text(R.string.ios_welcome_text)).assertExists()
    }

    @Test
    fun backLeavesTheScreenThenTheTab() {
        val model = openHubScreen(launch())

        back()
        compose.onNodeWithText(text(R.string.ios_hub_version)).assertDoesNotExist()
        assertEquals(AppTab.Family, model.tab)

        back()
        assertEquals(model.leftmostTab, model.tab)
    }

    @Test
    fun theArrowLeavesTheScreen() {
        openHubScreen(launch())

        compose.onNodeWithContentDescription(text(R.string.ios_back)).performClick()
        compose.waitForIdle()

        compose.onNodeWithText(text(R.string.ios_hub_version)).assertDoesNotExist()
    }

    /** Android: the activity is made again on a rotation; the screen and the open question stay. */
    @Test
    fun theScreenAndTheQuestionStayAcrossARotation() {
        val restoration = StateRestorationTester(compose)
        openHubScreen(launch(setContent = restoration::setContent))
        removeButton(1).performScrollTo().performClick()
        compose.waitForIdle()

        restoration.emulateSavedInstanceStateRestore()

        compose.onNodeWithText(text(R.string.ios_hub_version)).assertExists()
        compose.onNodeWithText(text(R.string.ios_hub_remove_confirm, SECOND)).assertExists()
    }

    @Test
    fun addAHubOpensTheWelcomeOverTheTabs() {
        val model = openHubScreen(launch())

        compose.onNodeWithText(text(R.string.ios_hub_add)).performScrollTo().performClick()
        compose.waitForIdle()
        compose.onNodeWithText(text(R.string.ios_welcome_text)).assertExists()
        assertNotNull(model.overlay)

        // Back closes it, and S1 is still there.
        back()
        assertNull(model.overlay)
        compose.onNodeWithText(text(R.string.ios_hub_version)).assertExists()
    }

    @Test
    fun theAddressIsCopied() {
        openHubScreen(launch())

        compose.onNodeWithContentDescription(text(R.string.common_copy)).performClick()

        val clip = context.getSystemService(ClipboardManager::class.java).primaryClip
        assertEquals(FIRST, clip?.getItemAt(0)?.text.toString())
    }

    @Test
    fun aHubWithoutASessionSaysSoAndItsSignInOffersTheOthers() {
        val model = openHubScreen(launch(DebugLaunch.EXTRA_SAVED to "signed-out-second"))
        compose.onNodeWithText(text(R.string.ios_hub_signed_out), useUnmergedTree = true).assertExists()

        row(SECOND).performScrollTo().performClick()
        compose.waitForIdle()
        assertEquals(HubState.SignedOut(expired = false), model.active?.state)

        // No tabs here: «Another hub» is the way back.
        compose.onNodeWithText(text(R.string.ios_login_other_hub)).performClick()
        compose.waitForIdle()
        compose.onNodeWithText("hub.example.org", substring = true).performClick()
        compose.waitForIdle()
        assertEquals(FIRST, model.active?.saved?.origin)
        assertEquals(HubState.Ready, model.active?.state)
    }

    @Test
    fun aLoneHubThatDoesNotAnswerCanBeRemoved() {
        val model = launch(DebugLaunch.EXTRA_STATE to "unreachable", second = false)
        compose.onNodeWithText(text(R.string.ios_login_other_hub)).assertDoesNotExist()

        compose.onNodeWithText(text(R.string.android_hub_remove_this)).performClick()
        compose.onNodeWithText(text(R.string.ios_hub_remove_confirm, FIRST)).assertExists()
        confirm()

        assertNull(model.active)
        assertEquals(emptyList<String>(), model.env.savedHubs().map { it.origin })
        compose.onNodeWithText(text(R.string.ios_welcome_text)).assertExists()
        // The hub did not answer the sign-out: the alert says the session stays open there.
        compose.onNodeWithText(text(R.string.android_hub_remove_failed_title)).assertExists()
    }

    @Test
    fun aLoneHubWithoutASessionCanBeRemovedFromItsSignIn() {
        val model = launch(DebugLaunch.EXTRA_SAVED to "signed-out", second = false)
        assertEquals(HubState.SignedOut(expired = false), model.active?.state)
        compose.onNodeWithText(text(R.string.ios_login_other_hub)).assertDoesNotExist()

        compose.onNodeWithText(text(R.string.android_hub_remove_this)).performClick()
        compose.onNodeWithText(text(R.string.common_cancel)).performClick()
        compose.waitForIdle()
        assertEquals(FIRST, model.active?.saved?.origin)

        compose.onNodeWithText(text(R.string.android_hub_remove_this)).performClick()
        confirm()
        assertNull(model.active)
        compose.onNodeWithText(text(R.string.ios_welcome_text)).assertExists()
        compose.onNodeWithText(text(R.string.android_hub_remove_failed_title)).assertDoesNotExist()
    }

    @Test
    fun aHubThatDoesNotAnswerOffersTheOthers() {
        val model = launch(DebugLaunch.EXTRA_STATE to "unreachable")
        // Another hub is saved: the way out is to it, and S1 removes.
        compose.onNodeWithText(text(R.string.android_hub_remove_this)).assertDoesNotExist()

        compose.onNodeWithText(text(R.string.ios_login_other_hub)).performClick()
        compose.waitForIdle()
        compose.onNodeWithText("demo.example.net", substring = true).performClick()
        compose.waitForIdle()

        assertEquals(SECOND, model.active?.saved?.origin)
        assertEquals(HubState.Ready, model.active?.state)
    }

    private fun launch(
        vararg extras: Pair<String, String>,
        second: Boolean = true,
        setContent: (@Composable () -> Unit) -> Unit = compose::setContent,
    ): AppModel {
        val intent = Intent().putExtra(DebugLaunch.EXTRA_HUB, "default")
        if (second) intent.putExtra(DebugLaunch.EXTRA_SECOND_HUB, "YES")
        extras.forEach { (key, value) -> intent.putExtra(key, value) }
        val model = AppModel(DebugLaunch.from(intent)!!.env, scope)
        setContent { FamilyHubTheme(darkTheme = false) { AppRoot(model) } }
        compose.runOnUiThread { model.start() }
        compose.waitForIdle()
        return model
    }

    /** Family, then the hub's row. */
    private fun openHubScreen(model: AppModel): AppModel {
        compose.onNodeWithText(text(R.string.tab_account)).performClick()
        compose.waitForIdle()
        compose.onNodeWithText(model.active!!.saved.origin, substring = true).performClick()
        compose.waitForIdle()
        return model
    }

    private fun row(origin: String) = compose.onNode(
        SemanticsMatcher.expectValue(SemanticsProperties.Role, Role.RadioButton) and hasText(origin, substring = true),
    )

    private fun removeButton(index: Int) =
        compose.onAllNodesWithContentDescription(text(R.string.ios_hub_remove))[index]

    private fun confirm() {
        compose.onNodeWithText(text(R.string.ios_hub_remove)).performClick()
        compose.waitForIdle()
    }

    private fun back() {
        Espresso.pressBackUnconditionally()
        compose.waitForIdle()
    }

    private fun text(@StringRes id: Int, vararg args: Any) = context.getString(id, *args)

    private companion object {
        const val FIRST = "https://hub.example.org"
        const val SECOND = "https://demo.example.net"
    }
}
