package familyhub.app.ui.services

import android.content.ClipboardManager
import android.content.Context
import androidx.annotation.StringRes
import androidx.compose.runtime.Composable
import androidx.compose.ui.test.SemanticsMatcher
import androidx.compose.ui.test.SemanticsNodeInteraction
import androidx.compose.ui.test.assertIsEnabled
import androidx.compose.ui.test.assertIsNotEnabled
import androidx.compose.ui.test.assertIsOff
import androidx.compose.ui.test.assertIsOn
import androidx.compose.ui.test.hasClickAction
import androidx.compose.ui.test.hasContentDescription
import androidx.compose.ui.test.hasStateDescription
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.isToggleable
import androidx.compose.ui.test.junit4.StateRestorationTester
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.onRoot
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.test.printToString
import androidx.test.core.app.ApplicationProvider
import familyhub.app.R
import familyhub.app.model.AppModel
import familyhub.app.model.FakeAppEnvironment
import familyhub.app.model.ServicesModel
import familyhub.app.theme.FamilyHubTheme
import familyhub.app.ui.AppRoot
import familyhub.fakehub.FakeHub
import familyhub.fakehub.Scenario
import familyhub.hubkit.client.HubApi
import familyhub.hubkit.models.BundleCard
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.MainScope
import kotlinx.coroutines.cancel
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config

/**
 * «All in one» through the whole app on a `FakeHub`: its row at the bottom of the Services list, its page with the
 * switches, the notice about services connected on their own, the connect section, and ChatGPT's sheet with the name. An
 * older hub has no row. The cases of `BundleUITests` (`fh:ios/FamilyHubUITests/BundleUITests.swift`, family-hub v1.17.1);
 * what a switch writes and asks is in `BundleModelTest`.
 */
@RunWith(RobolectricTestRunner::class)
@Config(qualifiers = "w360dp-h2200dp-xhdpi")
class BundleScreenTest {
    @get:Rule
    val compose = createComposeRule()

    private val scope = MainScope()
    private val context: Context = ApplicationProvider.getApplicationContext()

    @After
    fun tearDown() = scope.cancel()

    private fun text(@StringRes id: Int, vararg args: Any) = context.getString(id, *args)

    /** Opens the app on [fake], on the Services tab. The step-up is fresh, so a write needs no prompt. */
    private fun openServices(
        fake: FakeHub,
        setContent: (@Composable () -> Unit) -> Unit = compose::setContent,
        client: (FakeHub) -> HubApi = { it },
    ): AppModel {
        val model = AppModel(FakeAppEnvironment(listOf(fake), language = { "en" }, client = client), scope)
        setContent { FamilyHubTheme(darkTheme = false) { AppRoot(model) } }
        compose.runOnUiThread { model.start() }
        compose.waitForIdle()
        compose.onNode(hasText(text(R.string.tab_connect)) and hasClickAction()).performClick()
        compose.waitForIdle()
        return model
    }

    private fun openPage(
        fake: FakeHub = FakeHub(stepUpFresh = true),
        setContent: (@Composable () -> Unit) -> Unit = compose::setContent,
        client: (FakeHub) -> HubApi = { it },
    ): AppModel {
        val model = openServices(fake, setContent, client)
        tap(text(R.string.ios_bundle_title))
        settleUntil(hasText(text(R.string.ios_bundle_hint)))
        return model
    }

    /** The hub answers a write of the bundle once [gate] is open. */
    private fun slowWrites(gate: CompletableDeferred<Unit>): (FakeHub) -> HubApi = { hub ->
        object : HubApi by hub {
            override suspend fun setBundle(modules: List<String>): BundleCard {
                gate.await()
                return hub.setBundle(modules)
            }
        }
    }

    /** Frames, with the looper let go, until [what] is shown (at most five seconds): the hub answers off the UI thread. */
    private fun settleUntil(what: SemanticsMatcher) {
        val end = System.currentTimeMillis() + 5_000
        while (System.currentTimeMillis() < end) {
            compose.mainClock.advanceTimeByFrame()
            shadowOf(android.os.Looper.getMainLooper()).idle()
            if (compose.onAllNodes(what).fetchSemanticsNodes().isNotEmpty()) return
            Thread.sleep(20)
        }
        throw AssertionError("${what.description} never showed up. On screen:\n" + compose.onRoot().printToString(maxDepth = 14))
    }

    private fun tap(label: String) {
        settleUntil(hasText(label))
        compose.onNodeWithText(label).performScrollTo().performClick()
        compose.waitForIdle()
    }

    private fun assertGone(label: String) = assertEquals(label, 0, compose.onAllNodesWithText(label).fetchSemanticsNodes().size)

    /** The switch of a service of [fake]. */
    private fun switch(fake: FakeHub, id: String): SemanticsNodeInteraction {
        // The diary has a tab: the page names it by the tab, not by the name the bundle sends.
        val name = if (id == "school") "Diary" else runBlocking { fake.bundle() }.modules.first { it.id == id }.name
        return compose.onNode(hasText(name) and isToggleable())
    }

    private fun clipboard(): String? =
        context.getSystemService(ClipboardManager::class.java).primaryClip?.getItemAt(0)?.text?.toString()

    @Test
    fun theRowSitsUnderItsCaptionAndOpensThePage() {
        val fake = FakeHub(stepUpFresh = true)
        openServices(fake)

        settleUntil(hasText(text(R.string.ios_bundle_caption)))
        compose.onNodeWithText(text(R.string.ios_bundle_subtitle)).assertExists()
        // The intro names it, on one line whatever the width.
        compose.onNodeWithText("and ${"All in one".replace(' ', Typography.nbsp)} is one for all.", substring = true).assertExists()

        tap(text(R.string.ios_bundle_title))
        settleUntil(hasText("What's in “Family Hub”"))
        compose.onNodeWithText(text(R.string.ios_bundle_hint)).assertExists()
        switch(fake, "school").assertIsOn()
        switch(fake, "photos").assertIsOn()
    }

    @Test
    fun aSwitchWritesTheCompleteListAndFollowsTheHub() {
        val fake = FakeHub(stepUpFresh = true)
        openPage(fake)
        switch(fake, "photos").performClick()
        compose.waitForIdle()
        switch(fake, "photos").assertIsOff()
        switch(fake, "photos").performClick()
        compose.waitForIdle()
        switch(fake, "photos").assertIsOn()
        assertEquals(listOf("school", "photos,school"), fake.receivedBundleWrites())
    }

    @Test
    fun aRowThatWaitsForTheHubSaysSoAndTakesNoTap() {
        val fake = FakeHub(stepUpFresh = true)
        val gate = CompletableDeferred<Unit>()
        openPage(fake, client = slowWrites(gate))
        switch(fake, "photos").performClick()
        settleUntil(hasStateDescription(text(R.string.ios_bundle_pending)))
        switch(fake, "photos").assertIsNotEnabled().assertIsOn()
        switch(fake, "school").assertIsEnabled()

        gate.complete(Unit)
        compose.waitForIdle()
        switch(fake, "photos").assertIsEnabled().assertIsOff()
    }

    /** The activity is made again (a rotation) while the hub works: the page, its card and the waiting row are still there. */
    @Test
    fun aRotationKeepsThePageAndTheRowThatWaits() {
        val fake = FakeHub(stepUpFresh = true)
        val gate = CompletableDeferred<Unit>()
        val restoration = StateRestorationTester(compose)
        openPage(fake, restoration::setContent, slowWrites(gate))
        switch(fake, "photos").performClick()
        settleUntil(hasStateDescription(text(R.string.ios_bundle_pending)))

        restoration.emulateSavedInstanceStateRestore()

        compose.onNodeWithText(text(R.string.ios_bundle_hint)).assertExists()
        switch(fake, "photos").assertIsNotEnabled().assertIsOn()

        gate.complete(Unit)
        compose.waitForIdle()
        switch(fake, "photos").assertIsEnabled().assertIsOff()
    }

    /** What waited for the person's return from an assistant ends with the page. */
    @Test
    fun thePagesConnectorIsForgottenWithThePage() {
        val model = openPage()
        val key = assistantsKey(BundleCard.RESOURCE_ID)
        assertNotNull(model.active!!.keptOrNull(key))
        compose.onNodeWithContentDescription(text(R.string.ios_back)).performClick()
        settleUntil(hasText(text(R.string.ios_bundle_caption)))
        assertNull(model.active!!.keptOrNull(key))
    }

    @Test
    fun aNewServiceAndOneThatNeedsItsSetupSaySo() {
        val fake = FakeHub(Scenario.Demo)
        openPage(fake)
        compose.onNode(hasText("Weather") and hasText(text(R.string.ios_bundle_new)) and isToggleable()).assertIsOff()
        compose.onNode(hasText(text(R.string.service_setup)) and isToggleable()).assertIsOn()
    }

    @Test
    fun nothingTickedDimsTheConnectButtonsAndSaysWhy() {
        val fake = FakeHub(stepUpFresh = true).also { it.saveBundle(ticked = emptyList()) }
        openPage(fake)
        tap(text(R.string.ios_services_connect_title))
        settleUntil(hasText(text(R.string.ios_bundle_none)))
        assertGone(text(R.string.connect_hint))
        compose.onNodeWithText(text(R.string.connect_chatgpt)).assertIsNotEnabled()
        compose.onNodeWithText(text(R.string.connect_claude)).assertIsNotEnabled()

        switch(fake, "school").performScrollTo().performClick()
        settleUntil(hasText(text(R.string.connect_hint)))
        compose.onNodeWithText(text(R.string.connect_chatgpt)).assertIsEnabled()
    }

    @Test
    fun theNoticeNamesTheServicesThatAreAlsoConnectedOnTheirOwn() {
        openPage(FakeHub(Scenario.Demo))
        settleUntil(hasText("Already connected separately: ", substring = true))
        compose.onNodeWithText("turn on both them and “All in one” in one chat", substring = true).assertExists()
    }

    @Test
    fun chatGPTsSheetGivesTheNameToo() {
        openPage()
        tap(text(R.string.ios_services_connect_title))
        compose.onNodeWithText("In Claude and ChatGPT it is called “Family Hub”.").assertExists()
        tap(text(R.string.connect_chatgpt))

        settleUntil(hasText("Enter the name “Family Hub” and paste the address as the server URL:", substring = true))
        compose.onNode(hasContentDescription(text(R.string.connect_address)) and hasStateDescription("https://hub.example.org/mcp/all"))
            .assertExists()
        compose.onNode(hasContentDescription("Copy, Name")).performClick()
        compose.waitForIdle()
        assertEquals("Family Hub", clipboard())
        settleUntil(hasContentDescription(text(R.string.common_copied)))
        compose.onNode(hasText(text(R.string.common_copy)) and hasClickAction()).performClick()
        compose.waitForIdle()
        assertEquals("https://hub.example.org/mcp/all", clipboard())
    }

    @Test
    fun anOlderHubHasNoRow() {
        openServices(FakeHub(conditions = FakeHub.Conditions(bundle = false)))
        settleUntil(hasText(text(R.string.connect_intro)))
        assertGone(text(R.string.ios_bundle_caption))
        assertGone(text(R.string.ios_bundle_title))
    }

    /** The page comes back from a saved state on a hub that was set back to an older version. */
    @Test
    fun thePageOnAnOlderHubSaysItIsNotThere() {
        val model = AppModel(FakeAppEnvironment(listOf(FakeHub(conditions = FakeHub.Conditions(bundle = false))), language = { "en" }), scope)
        compose.runOnUiThread { model.start() }
        compose.waitForIdle()
        var left = 0
        compose.setContent {
            FamilyHubTheme(darkTheme = false) { BundleScreen(model.active!!, ServicesModel(model.active!!), back = { left++ }) }
        }
        settleUntil(hasText(text(R.string.notfound_title)))
        compose.onNodeWithText(text(R.string.common_home)).performClick()
        assertEquals(1, left)
    }
}
