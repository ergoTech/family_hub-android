package familyhub.app.ui.family

import android.content.Context
import androidx.annotation.StringRes
import androidx.compose.ui.test.assertIsEnabled
import androidx.compose.ui.test.assertIsNotEnabled
import androidx.compose.ui.test.hasClickAction
import androidx.compose.ui.test.hasScrollAction
import androidx.compose.ui.test.hasSetTextAction
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.junit4.StateRestorationTester
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onFirst
import androidx.compose.ui.test.onLast
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.test.performScrollToNode
import androidx.compose.ui.test.performTextInput
import androidx.compose.ui.test.performTextReplacement
import androidx.test.core.app.ApplicationProvider
import androidx.test.espresso.Espresso
import familyhub.app.R
import familyhub.app.model.AppModel
import familyhub.app.model.FakeAppEnvironment
import familyhub.app.model.SignInCoordinator
import familyhub.app.theme.FamilyHubTheme
import familyhub.app.ui.AppRoot
import familyhub.fakehub.FakeHub
import familyhub.fakehub.Scenario
import familyhub.hubkit.auth.RelyingParty
import familyhub.hubkit.client.HubApi
import familyhub.hubkit.discovery.DiscoveryFetch
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.MainScope
import kotlinx.coroutines.cancel
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config
import java.time.LocalDate
import java.time.ZoneId

/**
 * F8, F11, F12 and F13 through the whole app on a `FakeHub`: signing out of a session, the log with its pages and its
 * entry sheet, «Delete everything» with its named failure and the farewell that «Back» does not close. Android's own
 * cases, as the iPhone app's UI tests have no Family case.
 */
@RunWith(RobolectricTestRunner::class)
@Config(qualifiers = "w360dp-h1400dp-xhdpi")
class LogSessionsAndDeleteTest {
    @get:Rule
    val compose = createComposeRule()

    private val scope = MainScope()
    private val context: Context = ApplicationProvider.getApplicationContext()

    @After
    fun tearDown() = scope.cancel()

    private fun text(@StringRes id: Int, vararg args: Any) = context.getString(id, *args)

    private class Rig(val model: AppModel, val fake: FakeHub, val env: FakeAppEnvironment)

    /** Noon of today: the log's newest entry, 25 minutes older, is today's, unless midnight falls within the test itself. */
    private val noon = LocalDate.now().atTime(12, 0).atZone(ZoneId.systemDefault()).toInstant()

    private fun rig(
        scenario: Scenario = Scenario.Default,
        client: (FakeHub) -> HubApi = { it },
        prepare: (FakeHub) -> Unit = {},
    ): Rig {
        // A fresh step-up: the prompt is not what these cases are about.
        val fake = FakeHub(scenario, FakeHub.Conditions(), now = { noon }, stepUpFresh = true).also(prepare)
        val env = FakeAppEnvironment(
            listOf(fake), language = { "en" }, words = { id, args -> context.getString(id, *args.toTypedArray()) }, client = client,
        )
        return Rig(AppModel(env, scope), fake, env)
    }

    private fun open(rig: Rig): AppModel {
        compose.setContent { FamilyHubTheme(darkTheme = false) { AppRoot(rig.model) } }
        compose.runOnUiThread { rig.model.start() }
        compose.waitForIdle()
        compose.onNodeWithText(text(R.string.tab_account)).performClick()
        compose.waitForIdle()
        return rig.model
    }

    private fun tap(label: String) {
        val node = compose.onNodeWithText(label)
        try {
            node.performScrollTo()
        } catch (_: AssertionError) {
            // A page that does not scroll has no scroll action to reach; the button is on screen already.
        }
        node.performClick()
        compose.waitForIdle()
    }

    /** The clickable with [label]: the delete page's title and its button share the words. */
    private fun button(label: String) = compose.onAllNodes(hasText(label) and hasClickAction()).onFirst()

    private fun tapButton(label: String) {
        val node = button(label)
        try {
            node.performScrollTo()
        } catch (_: AssertionError) {
        }
        node.performClick()
        compose.waitForIdle()
    }

    private fun tapLast(label: String) {
        val node = compose.onAllNodesWithText(label).onLast()
        try {
            node.performScrollTo()
        } catch (_: AssertionError) {
        }
        node.performClick()
        compose.waitForIdle()
    }

    private fun assertShown(label: String, substring: Boolean = false) {
        compose.onNodeWithText(label, substring = substring).assertExists()
    }

    private fun assertAbsent(label: String, substring: Boolean = false) {
        compose.onNodeWithText(label, substring = substring).assertDoesNotExist()
    }

    private fun back() {
        compose.onNodeWithContentDescription(text(R.string.ios_back)).performClick()
        compose.waitForIdle()
    }

    // F8

    @Test
    fun sessionsListThisDeviceFirstAndSignsOutAnotherOneAfterAQuestion() {
        val rig = rig()
        open(rig)
        tap(text(R.string.sessions_list_title))

        assertShown(text(R.string.sessions_this), substring = true)
        assertShown(text(R.string.sessions_label, "Chrome", "Mac"))
        assertShown(text(R.string.sessions_list_footer))

        compose.onNodeWithContentDescription(text(R.string.sessions_signout_label, text(R.string.sessions_label, "Chrome", "Mac"))).performClick()
        compose.waitForIdle()
        assertShown(text(R.string.sessions_signout_confirm, text(R.string.sessions_label, "Chrome", "Mac")))
        assertShown(text(R.string.sessions_signout_text))
        // «Cancel» changes nothing.
        tap(text(R.string.common_cancel))
        assertShown(text(R.string.sessions_label, "Chrome", "Mac"))

        compose.onNodeWithContentDescription(text(R.string.sessions_signout_label, text(R.string.sessions_label, "Chrome", "Mac"))).performClick()
        compose.waitForIdle()
        tapLast(text(R.string.sessions_signout))
        assertAbsent(text(R.string.sessions_label, "Chrome", "Mac"))
        assertShown(text(R.string.sessions_signout_done, text(R.string.sessions_label, "Chrome", "Mac")))
        assertEquals(1, runBlocking { rig.fake.sessions().size })
    }

    @Test
    fun signingOutTheOthersIsOneQuestionAndLeavesThisDevice() {
        val rig = rig()
        open(rig)
        tap(text(R.string.sessions_list_title))

        tap(text(R.string.sessions_revoke))
        assertShown(text(R.string.sessions_confirm))
        assertShown(text(R.string.sessions_confirm_text))
        tapLast(text(R.string.sessions_confirm_action))

        assertShown(text(R.string.sessions_done))
        assertAbsent(text(R.string.sessions_revoke))
        assertShown(text(R.string.sessions_this), substring = true)
        assertEquals(1, runBlocking { rig.fake.sessions().size })
    }

    @Test
    fun theFamilyRootCountsTheSessionsAgainWhenBack() {
        val rig = rig()
        open(rig)
        tap(text(R.string.sessions_list_title))
        tap(text(R.string.sessions_revoke))
        tapLast(text(R.string.sessions_confirm_action))
        back()

        // «Where you're signed in»: the count on its row is one now.
        compose.onNodeWithText(text(R.string.sessions_list_title)).assertExists()
        val end = System.currentTimeMillis() + 5_000
        while (System.currentTimeMillis() < end &&
            compose.onAllNodesWithText("1", useUnmergedTree = true).fetchSemanticsNodes().isEmpty()
        ) {
            compose.mainClock.advanceTimeByFrame()
            shadowOf(android.os.Looper.getMainLooper()).idle()
            Thread.sleep(20)
        }
        compose.onAllNodesWithText("1", useUnmergedTree = true).onFirst().assertExists()
    }

    // F11

    @Test
    fun theLogShowsWordsByDayAndAnEntryOpensItsSheet() {
        open(rig())
        tap(text(R.string.audit_account_title))

        assertShown(text(R.string.audit_today))
        assertShown(text(R.string.audit_action_auth_login))
        compose.onAllNodesWithText(text(R.string.audit_action_oauth_grant_create)).onFirst().performClick()
        compose.waitForIdle()

        // The sheet: who, when, the event's name as the hub writes it and the details.
        assertShown(text(R.string.audit_who))
        assertShown("oauth.grant.create")
        assertShown(text(R.string.audit_detail))
        assertShown("assistant")
        assertShown("claude")
        assertShown("203.0.113.9")
    }

    @Test
    fun aMemberSeesTheirOwnLogWithItsIntro() {
        val rig = rig(Scenario.Member)
        open(rig)
        tap(text(R.string.audit_mine_title))

        assertShown(text(R.string.audit_mine_intro))
        assertShown(text(R.string.audit_action_oauth_grant_create))
    }

    @Test
    fun theLogLoadsMoreByFiftyAndHidesTheButtonAtTheEnd() {
        val rig = rig { fake -> runBlocking { repeat(60) { fake.createInvite("Guest $it") } } }
        open(rig)
        tap(text(R.string.audit_account_title))

        compose.onNode(hasScrollAction()).performScrollToNode(hasText(text(R.string.audit_more)))
        assertShown(text(R.string.audit_more))
        compose.onNodeWithText(text(R.string.audit_more)).performClick()
        compose.waitForIdle()
        compose.onNode(hasScrollAction()).performScrollToNode(hasText(text(R.string.audit_action_auth_register)))
        assertAbsent(text(R.string.audit_more))
    }

    // F12 and F13

    @Test
    fun theButtonWaitsForTheNameAndTheFamilyGoesWithAFarewellThatBackDoesNotClose() {
        val rig = rig()
        val model = open(rig)
        tap(text(R.string.account_delete))

        assertShown(text(R.string.delete_title, "Наша семья"))
        button(text(R.string.delete_button)).assertIsNotEnabled()
        compose.onNode(hasSetTextAction()).performTextInput("наша семья")
        compose.waitForIdle()
        button(text(R.string.delete_button)).assertIsNotEnabled()
        compose.onNode(hasSetTextAction()).performTextReplacement("Наша семья")
        compose.waitForIdle()
        button(text(R.string.delete_button)).assertIsEnabled()
        tapButton(text(R.string.delete_button))

        assertShown(text(R.string.delete_done_title))
        assertShown(text(R.string.delete_done_text))
        assertTrue(model.showsFarewell)
        assertNull(model.active)

        // «Back» does not close the farewell; «Close» does, to the welcome.
        Espresso.pressBackUnconditionally()
        compose.waitForIdle()
        assertShown(text(R.string.delete_done_title))
        assertTrue(model.showsFarewell)
        tap(text(R.string.common_close))
        assertFalse(model.showsFarewell)
        assertAbsent(text(R.string.delete_done_title))
        assertShown(text(R.string.ios_welcome_signin))
    }

    /** Neither «Back» nor a tap on the tab leaves the page while the hub deletes the family: the farewell finds the person. */
    @Test
    fun theDeletePageStaysWhileTheHubWorks() {
        val gate = CompletableDeferred<Unit>()
        val rig = rig(
            Scenario.LeaveOwner,
            client = { fake ->
                object : HubApi by fake {
                    override suspend fun deleteAccount(confirm: String) {
                        gate.await()
                        fake.deleteAccount(confirm)
                    }
                }
            },
        )
        val model = open(rig)
        tap(text(R.string.account_delete))
        compose.onNode(hasSetTextAction() and hasText(text(R.string.admin_family_name))).performTextReplacement("Our Family")
        compose.waitForIdle()
        tapButton(text(R.string.delete_button))

        compose.onNodeWithContentDescription(text(R.string.ios_back)).performClick()
        Espresso.pressBackUnconditionally()
        compose.onNodeWithText(text(R.string.tab_account)).performClick()
        compose.waitForIdle()
        assertShown(text(R.string.delete_title, "Our Family"))

        gate.complete(Unit)
        compose.waitForIdle()
        assertShown(text(R.string.delete_done_title))
        assertNull(model.active)
    }

    /** The page tells the app whose family it was: Bella's key goes with it, and the neighbour's stays. */
    @Test
    fun theKeysOfTheFamilysPeopleGoWithIt() {
        val rig = rig(Scenario.LeaveOwner)
        val relyingParty = runBlocking { RelyingParty.of((rig.fake.discovery() as DiscoveryFetch.Document).document) }
        runBlocking {
            for (person in listOf("per_bella", "per_morgan")) {
                SignInCoordinator.register(
                    rig.fake, rig.env.authenticator(relyingParty), rig.fake.issueDeviceLink(person), null, null, reason = "Create",
                )
            }
            rig.fake.signInAs("per_sam")
            rig.fake.grantStepUp()
        }
        open(rig)
        tap(text(R.string.account_delete))
        compose.onNode(hasSetTextAction()).performTextReplacement("Our Family")
        compose.waitForIdle()
        tapButton(text(R.string.delete_button))
        assertShown(text(R.string.delete_done_title))

        fun has(person: String) = rig.env.keys.keys(relyingParty.id).any { it.hasUserHandle(person.encodeToByteArray()) }
        assertFalse(has("per_bella"))
        assertTrue(has("per_morgan"))
    }

    /** The activity is made again (a rotation): the typed name stays, and is forgotten once the page was left. */
    @Test
    fun whatWasTypedSurvivesARotationButNotLeavingThePage() {
        val rig = rig()
        val restoration = StateRestorationTester(compose)
        restoration.setContent { FamilyHubTheme(darkTheme = false) { AppRoot(rig.model) } }
        compose.runOnUiThread { rig.model.start() }
        compose.waitForIdle()
        tap(text(R.string.tab_account))
        tap(text(R.string.account_delete))
        compose.onNode(hasSetTextAction()).performTextReplacement(rig.model.active!!.me!!.account.name)
        compose.waitForIdle()

        restoration.emulateSavedInstanceStateRestore()
        compose.waitForIdle()
        button(text(R.string.delete_button)).assertIsEnabled()

        compose.onNodeWithContentDescription(text(R.string.ios_back)).performClick()
        compose.waitForIdle()
        tap(text(R.string.account_delete))
        button(text(R.string.delete_button)).assertIsNotEnabled()
    }

    @Test
    fun aModuleThatFailsIsNamedAndTheButtonSaysRetry() {
        val rig = rig(Scenario.DeleteFails)
        val model = open(rig)
        tap(text(R.string.account_delete))
        compose.onNode(hasSetTextAction()).performTextReplacement("Наша семья")
        compose.waitForIdle()
        tapButton(text(R.string.delete_button))

        assertShown(text(R.string.delete_upstream, "Школьный дневник"))
        assertFalse(model.showsFarewell)
        button(text(R.string.offline_retry)).assertExists()
        tapButton(text(R.string.offline_retry))
        assertTrue(model.showsFarewell)
    }

    @Test
    fun aModuleThatIsNotInstalledSaysSo() {
        val rig = rig(Scenario.DeleteKept)
        open(rig)
        tap(text(R.string.account_delete))
        compose.onNode(hasSetTextAction()).performTextReplacement("Наша семья")
        compose.waitForIdle()
        tapButton(text(R.string.delete_button))

        assertShown(text(R.string.delete_not_deployed, "weather"))
    }

    @Test
    fun aMemberHasNoDeletePageAndTheRowIsNotThere() {
        open(rig(Scenario.Member))
        assertAbsent(text(R.string.account_delete))
    }
}
