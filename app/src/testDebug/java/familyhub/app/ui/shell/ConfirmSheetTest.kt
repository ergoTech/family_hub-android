package familyhub.app.ui.shell

import android.content.Context
import android.os.Looper
import androidx.activity.ComponentActivity
import androidx.activity.ComponentDialog
import androidx.annotation.StringRes
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.test.SemanticsMatcher
import androidx.compose.ui.test.assertCountEquals
import androidx.compose.ui.test.assertHasClickAction
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertIsNotEnabled
import androidx.compose.ui.test.assertTextEquals
import androidx.compose.ui.test.junit4.v2.createAndroidComposeRule
import androidx.compose.ui.test.onAllNodesWithTag
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performSemanticsAction
import androidx.test.core.app.ApplicationProvider
import familyhub.app.R
import familyhub.app.model.AppModel
import familyhub.app.model.FakeAppEnvironment
import familyhub.app.model.SignInCoordinator
import familyhub.app.theme.FamilyHubTheme
import familyhub.app.ui.AppRoot
import familyhub.app.ui.CONFIRM_BANNER_TAG
import familyhub.app.ui.CONFIRM_CODE_TAG
import familyhub.app.ui.CONFIRM_SHEET_TAG
import familyhub.fakehub.FakeHub
import familyhub.hubkit.auth.RelyingParty
import familyhub.hubkit.client.HubApi
import familyhub.hubkit.client.HubError
import familyhub.hubkit.client.HubErrorCode
import familyhub.hubkit.discovery.DiscoveryFetch
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.MainScope
import kotlinx.coroutines.cancel
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config
import org.robolectric.shadows.ShadowDialog
import java.time.Duration

/**
 * The criteria of the sheet through the whole app on a `FakeHub`: a tap on the banner, then approve, deny, 409, 410 and
 * `device_required`, as the person sees them. The step-up is the real app authenticator's, with a fake prompt.
 */
@RunWith(RobolectricTestRunner::class)
@Config(qualifiers = "w360dp-h1000dp-xhdpi")
class ConfirmSheetTest {
    @get:Rule
    val compose = createAndroidComposeRule<ComponentActivity>()

    private val scope = MainScope()
    private val fake = FakeHub(conditions = FakeHub.Conditions(confirm = true))

    /** Thrown instead of sending the next approval. */
    private var refusal: HubError? = null

    /** A denial waits for it. */
    private var hold: CompletableDeferred<Unit>? = null
    private var tabReads = 0
    private val api = object : HubApi by fake {
        override suspend fun approveConfirm(id: String) {
            refusal?.let { refusal = null; throw it }
            fake.approveConfirm(id)
        }

        override suspend fun denyConfirm(id: String) {
            hold?.await()
            fake.denyConfirm(id)
        }

        override suspend fun tab(moduleId: String, language: String) = fake.tab(moduleId, language).also { tabReads++ }
    }
    private val env = FakeAppEnvironment(listOf(fake), language = { "en" }, client = { api })

    @After
    fun tearDown() = scope.cancel()

    @Test
    fun theSheetShowsTheRequestAsPlainText() {
        open {
            addConfirm(
                "cf_1", "Log in to example.com?", moduleId = "vault", moduleName = "Vault",
                lines = listOf("Site: https://login.example.com", "Asked by Zoë's agent"), code = "4821",
            )
        }

        compose.onNodeWithText(text(R.string.confirm_from, "Vault · vault")).assertExists()
        compose.onNodeWithText("Log in to example.com?").assertExists()
        compose.onNodeWithText("Asked by Zoë's agent").assertExists()
        compose.onNodeWithText("Site: https://login.example.com").assertExists()
        assertTrue("a line is never a link", !hasClick("Site: https://login.example.com"))
        compose.onNodeWithTag(CONFIRM_CODE_TAG).assertTextEquals("4821")
        // Five minutes, less what the test has taken so far.
        val countdown = compose.onNodeWithText("Expires in", substring = true).fetchSemanticsNode()
            .config[SemanticsProperties.Text].single().text
        assertTrue(countdown, Regex("Expires in (5:00|4:\\d\\d)").matches(countdown))
        compose.onNodeWithText(text(R.string.confirm_approve)).assertHasClickAction()
        compose.onNodeWithText(text(R.string.confirm_deny)).assertHasClickAction()
        absent(R.string.android_confirm_on_iphone)
    }

    @Test
    fun approve() {
        open { addConfirm("cf_1", "Log in?") }

        tap(R.string.confirm_approve)

        settleUntil(text(R.string.confirm_done_approved))
        assertEquals("approved", fake.confirmState("cf_1"))
        assertEquals("one prompt", 1, env.verifier.reasons.size)
        tap(R.string.confirm_close)
        assertClosedWithoutABanner()
    }

    @Test
    fun deny() {
        open { addConfirm("cf_1", "Log in?") }

        tap(R.string.confirm_deny)

        settleUntil(text(R.string.confirm_done_denied))
        assertEquals("denied", fake.confirmState("cf_1"))
        assertEquals("no prompt", 0, env.verifier.reasons.size)
        tap(R.string.confirm_close)
        assertClosedWithoutABanner()
    }

    /** 409: what the other answer was. */
    @Test
    fun decidedElsewhere() {
        open { addConfirm("cf_1", "Log in?") }
        fake.settleConfirm("cf_1", "denied")

        tap(R.string.confirm_approve)

        settleUntil(text(R.string.confirm_decided_denied))
        absent(R.string.confirm_approve)
    }

    /** 410. */
    @Test
    fun expired() {
        open { addConfirm("cf_1", "Log in?") }
        fake.settleConfirm("cf_1", "expired")

        tap(R.string.confirm_deny)

        settleUntil(text(R.string.confirm_expired))
        absent(R.string.confirm_deny)
    }

    /** 403 `device_required`: the sheet names the iPhone and keeps «Deny». */
    @Test
    fun deviceRequired() {
        open { addConfirm("cf_1", "Log in?") }
        refusal = HubError(HubErrorCode.DeviceRequired, 403)

        tap(R.string.confirm_approve)

        settleUntil(text(R.string.android_confirm_on_iphone))
        absent(R.string.confirm_approve)
        assertNull(fake.confirmState("cf_1"))
        tap(R.string.confirm_deny)
        settleUntil(text(R.string.confirm_done_denied))
    }

    @Test
    fun aRequestForTheIphoneOffersOnlyDeny() {
        open {
            addConfirm("cf_1", "Trust this computer?", requires = "device", receiver = "Mac (Paseo)" to "YWKM KTLR HZN7 PWC2")
        }

        compose.onNodeWithText(text(R.string.android_confirm_on_iphone)).assertExists()
        compose.onNodeWithText("Mac (Paseo)", useUnmergedTree = true).assertExists()
        compose.onNodeWithText("YWKM KTLR HZN7 PWC2", useUnmergedTree = true).assertExists()
        absent(R.string.confirm_approve)
        compose.onNodeWithText(text(R.string.confirm_deny)).assertHasClickAction()
    }

    @Test
    fun aHubThatDoesNotAnswerOffersToTryAgain() {
        open { addConfirm("cf_1", "Log in?") }
        refusal = HubError.badAnswer(500, "not JSON")

        tap(R.string.confirm_approve)
        settleUntil(text(R.string.confirm_sendfailed))
        tap(R.string.confirm_retry)

        settleUntil(text(R.string.confirm_approve))
    }

    @Test
    fun closeLeavesTheRequestInTheBanner() {
        open { addConfirm("cf_1", "Log in?") }

        tap(R.string.confirm_close)

        settleUntilGone(CONFIRM_SHEET_TAG)
        compose.onNodeWithTag(CONFIRM_BANNER_TAG).assertExists()
        assertNull(fake.confirmState("cf_1"))
    }

    @Test
    fun nothingClosesTheSheetWhileAnAnswerIsOnItsWay() {
        open { addConfirm("cf_1", "Log in?") }
        frames(60)
        val gate = CompletableDeferred<Unit>().also { hold = it }

        tap(R.string.confirm_deny)
        compose.onNodeWithText(text(R.string.confirm_close)).assertIsNotEnabled()
        // The sheet is a window of its own: Back goes there, not to the activity.
        val dialog = ShadowDialog.getLatestDialog() as ComponentDialog
        compose.runOnUiThread { dialog.onBackPressedDispatcher.onBackPressed() }
        frames(60)
        compose.onNodeWithTag(CONFIRM_SHEET_TAG).assertIsDisplayed()

        gate.complete(Unit)
        settleUntil(text(R.string.confirm_done_denied))
        compose.onNodeWithTag(CONFIRM_SHEET_TAG).assertIsDisplayed()
    }

    /** «Deny» caught the sheet on its way out: it comes back with the outcome. */
    @Test
    fun anAnswerGivenWhileTheSheetSlidesAwayStillShowsHowItEnded() {
        open { addConfirm("cf_1", "Log in?") }
        frames(60)
        val gate = CompletableDeferred<Unit>().also { hold = it }

        compose.mainClock.autoAdvance = false
        val deny = compose.onNodeWithText(text(R.string.confirm_deny)).fetchSemanticsNode().config[SemanticsActions.OnClick].action!!
        compose.onNodeWithTag(CONFIRM_SHEET_TAG).assertIsDisplayed()
        compose.onNode(SemanticsMatcher.keyIsDefined(SemanticsActions.Dismiss)).performSemanticsAction(SemanticsActions.Dismiss)
        frames(3)
        compose.runOnUiThread { deny() }
        frames(60)
        gate.complete(Unit)
        settleUntil(text(R.string.confirm_done_denied))
        frames(60)

        compose.onNodeWithText(text(R.string.confirm_done_denied)).assertIsDisplayed()
    }

    /** The module may have learned the decision: its tab under the sheet is read again. */
    @Test
    fun theTabUnderTheSheetIsReadAgainOnceItCloses() {
        open { addConfirm("cf_1", "Log in?") }
        settle("the first read") { tabReads > 0 }
        val before = tabReads
        tap(R.string.confirm_deny)
        settleUntil(text(R.string.confirm_done_denied))
        assertEquals("not before it closes", before, tabReads)

        tap(R.string.confirm_close)

        settle("a read after the sheet") { tabReads > before }
    }

    /** The app is on the tabs, this device has the viewer's key and no fresh step-up, and the banner was tapped. */
    private fun open(requests: FakeHub.() -> Unit) {
        runBlocking {
            val document = (fake.discovery() as DiscoveryFetch.Document).document
            val authenticator = env.authenticator(RelyingParty.of(document))
            SignInCoordinator.register(fake, authenticator, fake.issueDeviceLink(fake.viewerId()!!), null, null, reason = "Create")
        }
        fake.expireStepUp()
        env.verifier.reasons.clear()
        fake.requests()
        val model = AppModel(env, scope)
        compose.setContent { FamilyHubTheme(darkTheme = false) { AppRoot(model) } }
        compose.runOnUiThread { model.start() }
        settle("the banner") { compose.onAllNodesWithTag(CONFIRM_BANNER_TAG).fetchSemanticsNodes().isNotEmpty() }
        compose.onNodeWithTag(CONFIRM_BANNER_TAG).performClick()
        settle("the sheet") { compose.onAllNodesWithTag(CONFIRM_SHEET_TAG).fetchSemanticsNodes().isNotEmpty() }
    }

    private fun tap(@StringRes id: Int) {
        compose.onNodeWithText(text(id)).performClick()
        compose.waitForIdle()
    }

    private fun absent(@StringRes id: Int) = compose.onAllNodesWithText(text(id)).assertCountEquals(0)

    private fun hasClick(label: String): Boolean =
        SemanticsActions.OnClick in compose.onNodeWithText(label).fetchSemanticsNode().config

    private fun assertClosedWithoutABanner() {
        settleUntilGone(CONFIRM_SHEET_TAG)
        settleUntilGone(CONFIRM_BANNER_TAG)
    }

    private fun settleUntil(label: String) =
        settle("\"$label\"") { compose.onAllNodesWithText(label).fetchSemanticsNodes().isNotEmpty() }

    private fun settleUntilGone(tag: String) =
        settle("$tag gone") { compose.onAllNodesWithTag(tag).fetchSemanticsNodes().isEmpty() }

    /** Frames, with the looper let go, until [done] (at most five seconds): the key's work runs off the UI thread. */
    private fun settle(what: String, done: () -> Boolean) {
        val end = System.currentTimeMillis() + 5_000
        while (System.currentTimeMillis() < end) {
            compose.mainClock.advanceTimeByFrame()
            shadowOf(Looper.getMainLooper()).idleFor(Duration.ofMillis(16))
            if (done()) return
            Thread.sleep(5)
        }
        throw AssertionError("$what never happened")
    }

    private fun frames(count: Int) = repeat(count) {
        compose.mainClock.advanceTimeByFrame()
        shadowOf(Looper.getMainLooper()).idleFor(Duration.ofMillis(16))
    }

    private fun text(@StringRes id: Int, vararg args: Any): String =
        ApplicationProvider.getApplicationContext<Context>().getString(id, *args)
}
