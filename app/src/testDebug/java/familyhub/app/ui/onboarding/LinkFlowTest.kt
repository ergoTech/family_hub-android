package familyhub.app.ui.onboarding

import android.content.Context
import android.provider.Settings
import android.os.Looper
import androidx.annotation.StringRes
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.test.assertIsEnabled
import androidx.compose.ui.test.assertIsNotEnabled
import androidx.compose.ui.test.hasContentDescription
import androidx.compose.ui.test.hasSetTextAction
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performTextReplacement
import androidx.test.core.app.ApplicationProvider
import familyhub.app.R
import familyhub.app.model.AppModel
import familyhub.app.model.AppTab
import familyhub.app.model.FakeAppEnvironment
import familyhub.app.model.FakeUserVerifier
import familyhub.app.model.HubState
import familyhub.app.model.LinkFlow
import familyhub.app.model.OnboardingStep
import familyhub.app.theme.FamilyHubTheme
import familyhub.app.ui.AppRoot
import familyhub.fakehub.FakeHub
import familyhub.fakehub.Scenario
import familyhub.hubkit.auth.AppAuthenticator
import familyhub.hubkit.auth.InMemoryAppKeyStore
import familyhub.hubkit.auth.PasskeyError
import familyhub.hubkit.auth.RelyingParty
import familyhub.hubkit.client.HubOrigin
import familyhub.hubkit.discovery.DiscoveryFetch
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.MainScope
import kotlinx.coroutines.cancel
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows.shadowOf
import java.time.Duration

/**
 * O3–O7 and the problem screens on `FakeHub`: the four kinds of link from the scan to the hub's tabs, a dead link, a
 * `429`, a hub too old, and the sign-in. The app authenticator is the real one, with its keys in memory and a prompt
 * that confirms at once (`FakeUserVerifier`); `FakeHub` takes the credentials without checking their signatures.
 */
@RunWith(RobolectricTestRunner::class)
class LinkFlowTest {
    @get:Rule
    val compose = createComposeRule()

    private val context: Context get() = ApplicationProvider.getApplicationContext()
    private val scope = MainScope()

    private val origin = HubOrigin.parse(FakeHub.DEFAULT_ORIGIN)!!

    @After
    fun tearDown() = scope.cancel()

    // The four kinds of link

    @Test
    fun aMemberInviteAsksForTheNameAndOpensTheServicesOfTheFamily() {
        val hub = FakeHub(Scenario.SignedOut)
        val (model, env) = show(hub)
        open(model, hub.issueMemberInvite("acc_family", "Grandma"))

        // A hub that is not saved here: its address is confirmed first.
        compose.onNodeWithText(text(R.string.ios_link_confirm_text)).assertExists()
        click(R.string.ios_link_confirm_continue)

        compose.onNodeWithText(text(R.string.onboarding_welcome_member_title, "Our Family")).assertExists()
        compose.onNode(hasContentDescription(text(R.string.onboarding_step, 1, 3))).assertExists()
        click(R.string.onboarding_start)

        compose.onNodeWithText(text(R.string.onboarding_name_title)).assertExists()
        compose.onNode(hasSetTextAction()).performTextReplacement("  Granny ")
        click(R.string.common_next)

        compose.onNodeWithText(text(R.string.android_passkey_text_app)).assertExists()
        click(R.string.onboarding_passkey_button)

        compose.onNodeWithText(text(R.string.onboarding_done_title, "Granny")).assertExists()
        compose.onNodeWithText(text(R.string.onboarding_done_member, "Our Family")).assertExists()
        assertEquals(listOf(text(R.string.ios_reason_register, origin.string)), env.verifier.reasons)
        // Saved before «Open services»: the hub's person is the new one, and this device holds their key.
        assertEquals("Granny", hub.viewerName())
        assertEquals(listOf(origin), env.knownHubs())

        click(R.string.onboarding_done_button)

        assertEquals(HubState.Ready, model.active?.state)
        assertEquals("Granny", model.active?.person?.name)
        assertEquals(AppTab.Services, model.tab)
        assertTrue(model.rootOnboarding.path.isEmpty())
    }

    @Test
    fun anOwnerInviteIntoANewAccountAsksForTheFamilysName() {
        val hub = FakeHub(Scenario.SignedOut)
        val (model, _) = show(hub)
        open(model, hub.issueOwnerInvite("acc_nowak", "Anna"))
        click(R.string.ios_link_confirm_continue)

        compose.onNodeWithText(text(R.string.onboarding_welcome_owner_title, "Nowak Family")).assertExists()
        compose.onNode(hasContentDescription(text(R.string.onboarding_step, 1, 4))).assertExists()
        click(R.string.onboarding_start)
        click(R.string.common_next) // the name, prefilled with the invite's

        compose.onNodeWithText(text(R.string.onboarding_family_title)).assertExists()
        compose.onNode(hasSetTextAction()).performTextReplacement("")
        compose.onNodeWithText(text(R.string.common_next)).assertIsNotEnabled()
        compose.onNode(hasSetTextAction()).performTextReplacement("Nowak-Kowalski Family")
        compose.onNodeWithText(text(R.string.onboarding_family_preview, "Nowak-Kowalski Family")).assertExists()
        click(R.string.common_next)
        click(R.string.onboarding_passkey_button)

        compose.onNodeWithText(text(R.string.onboarding_done_owner, "Nowak-Kowalski Family")).assertExists()
        assertEquals("Nowak-Kowalski Family", hub.viewerFamilyName())
    }

    @Test
    fun aDeviceLinkConnectsThisDeviceToItsPerson() {
        val hub = FakeHub(Scenario.SignedOut)
        val (model, _) = show(hub)
        open(model, hub.issueDeviceLink("per_alice"))
        click(R.string.ios_link_confirm_continue)

        compose.onNodeWithText(text(R.string.onboarding_welcome_device_title)).assertExists()
        compose.onNodeWithText(text(R.string.onboarding_welcome_who, "Alice", "Our Family")).assertExists()
        compose.onNode(hasContentDescription(text(R.string.onboarding_step, 1, 2))).assertExists()
        click(R.string.onboarding_start)
        click(R.string.onboarding_passkey_button)

        compose.onNodeWithText(text(R.string.onboarding_done_device, "Our Family")).assertExists()
        click(R.string.onboarding_done_button)
        assertEquals("Alice", model.active?.person?.name)
        assertEquals(HubState.Ready, model.active?.state)
    }

    @Test
    fun aRecoveryLinkSaysWhatHappensAndReplacesThePasskeys() {
        val hub = FakeHub(Scenario.SignedOut)
        val (model, _) = show(hub)
        open(model, hub.issueRecoveryLink("per_bob", issuerId = "per_alice"))
        click(R.string.ios_link_confirm_continue)

        compose.onNodeWithText(text(R.string.onboarding_welcome_recovery_title)).assertExists()
        compose.onNodeWithText(text(R.string.onboarding_welcome_recovery_by, "Alice")).assertExists()
        compose.onNodeWithText(text(R.string.recovery_consequence_wipe, "Bob")).assertExists()
        click(R.string.common_next)

        compose.onNodeWithText(text(R.string.onboarding_passkey_text_recovery)).assertExists()
        click(R.string.onboarding_passkey_button)

        compose.onNodeWithText(text(R.string.onboarding_done_recovery, "Our Family")).assertExists()
        assertEquals(1, hub.passkeyCount("per_bob"))
        click(R.string.onboarding_done_button)
        assertEquals("Bob", model.active?.person?.name)
    }

    @Test
    fun theBackArrowGoesToThePreviousStepAndKeepsTheName() {
        val hub = FakeHub(Scenario.SignedOut)
        val (model, _) = show(hub)
        open(model, hub.issueMemberInvite("acc_family", "Grandma"))
        click(R.string.ios_link_confirm_continue)
        click(R.string.onboarding_start)
        compose.onNode(hasSetTextAction()).performTextReplacement("Granny")
        click(R.string.common_next)

        compose.onNode(hasContentDescription(text(R.string.ios_back))).performClick()
        compose.waitForIdle()

        assertEquals(LinkFlow.Step.Name, flow(model).step)
        assertEquals("Granny", flow(model).name)
    }

    // An app connect hub

    @Test
    fun aHubThatOffersAppConnectIsRedeemedDirectly() {
        val hub = FakeHub(Scenario.SignedOut, FakeHub.Conditions(appConnect = true, appAttest = true))
        val (model, _) = show(hub)
        open(model, hub.issueDeviceLink("per_alice"))
        click(R.string.ios_link_confirm_continue)
        click(R.string.onboarding_start)
        click(R.string.onboarding_passkey_button)

        compose.onNodeWithText(text(R.string.onboarding_done_device, "Our Family")).assertExists()
    }

    // Problems

    @Test
    fun aDeadLinkSaysSoAndClosesBackToTheWelcomeScreen() {
        val hub = FakeHub(Scenario.SignedOut)
        val (model, _) = show(hub)
        open(model, "Zm9vYmFyLXRva2VuXzAxMjM0NTY3ODlBQkNERUZHSEl")
        click(R.string.ios_link_confirm_continue)

        compose.onNodeWithText(text(R.string.onboarding_invalid)).assertExists()
        compose.onNodeWithText(text(R.string.onboarding_invalid_join)).assertExists()
        // Nothing to retry.
        compose.onNodeWithText(text(R.string.offline_retry)).assertDoesNotExist()
        click(R.string.common_close)

        assertTrue(model.rootOnboarding.path.isEmpty())
        compose.onNodeWithText(text(R.string.ios_welcome_text)).assertExists()
    }

    @Test
    fun aDeviceLinkThatWasUsedMeanwhileSaysItIsDeadInTheDeviceWords() {
        val hub = FakeHub(Scenario.SignedOut)
        val (model, _) = show(hub)
        val token = hub.issueDeviceLink("per_alice")
        open(model, token)
        click(R.string.ios_link_confirm_continue)
        click(R.string.onboarding_start)
        // Another device redeems the link first.
        runBlocking {
            val document = (hub.discovery() as DiscoveryFetch.Document).document
            val other = AppAuthenticator(RelyingParty.of(document), InMemoryAppKeyStore(), FakeUserVerifier())
            hub.registerFinish(other.register(hub.registerBegin(token, null, null), "Create").credential)
        }
        click(R.string.onboarding_passkey_button)

        compose.onNodeWithText(text(R.string.onboarding_invalid_device)).assertExists()
    }

    @Test
    fun aRateLimitedLinkKeepsRetryOffForRetryAfter() {
        val hub = FakeHub(Scenario.SignedOut, FakeHub.Conditions(rateLimited = true, retryAfter = 30))
        val (model, _) = show(hub)
        open(model, hub.issueDeviceLink("per_alice"))
        click(R.string.ios_link_confirm_continue)

        compose.onNodeWithText(text(R.string.error_title)).assertExists()
        compose.onNodeWithText(text(R.string.error_rate_limited)).assertExists()
        compose.onNodeWithText(text(R.string.offline_retry)).assertIsNotEnabled()

        hub.update { it.copy(rateLimited = false) }
        wait(Duration.ofSeconds(29))
        compose.onNodeWithText(text(R.string.offline_retry)).assertIsNotEnabled()
        wait(Duration.ofSeconds(1))
        compose.onNodeWithText(text(R.string.offline_retry)).assertIsEnabled().performClick()
        compose.waitForIdle()

        compose.onNodeWithText(text(R.string.onboarding_welcome_device_title)).assertExists()
    }

    @Test
    fun aHubWithoutDiscoveryIsTooOld() {
        val hub = FakeHub(Scenario.SignedOut, FakeHub.Conditions(discovery = FakeHub.DiscoveryMode.Missing))
        val (model, _) = show(hub)
        open(model, hub.issueDeviceLink("per_alice"))

        compose.onNodeWithText(text(R.string.ios_hub_too_old_title)).assertExists()
        compose.onNodeWithText(text(R.string.ios_hub_too_old_text_unknown, origin.string)).assertExists()
        // The operator may update it: «Retry» reads discovery again.
        hub.update { it.copy(discovery = FakeHub.DiscoveryMode.Current) }
        click(R.string.offline_retry)
        compose.onNodeWithText(text(R.string.ios_link_confirm_text)).assertExists()
    }

    @Test
    fun aHubBelowTheAppsLevelIsTooOldAndSaysItsVersion() {
        val hub = FakeHub(Scenario.SignedOut, FakeHub.Conditions(discovery = FakeHub.DiscoveryMode.ApiLevel(0)))
        val (model, _) = show(hub)
        open(model, hub.issueDeviceLink("per_alice"))

        compose.onNodeWithText(text(R.string.ios_hub_too_old_text, origin.string, "1.5.0")).assertExists()
    }

    @Test
    fun aHubThatDoesNotAllowTheAppOffersItsWebsite() {
        val hub = FakeHub(Scenario.SignedOut, FakeHub.Conditions(discovery = FakeHub.DiscoveryMode.NativeSessionsOff))
        val (model, _) = show(hub)
        open(model, hub.issueDeviceLink("per_alice"))

        compose.onNodeWithText(text(R.string.ios_hub_not_allowed_title)).assertExists()
        compose.onNodeWithText(text(R.string.ios_hub_open_web)).assertExists()
        compose.onNodeWithText(text(R.string.offline_retry)).assertDoesNotExist()
    }

    @Test
    fun anUnreachableHubIsOfflineAndCanBeRetried() {
        val hub = FakeHub(Scenario.SignedOut, FakeHub.Conditions(unreachable = true))
        val (model, _) = show(hub)
        open(model, hub.issueDeviceLink("per_alice"))

        compose.onNodeWithText(text(R.string.offline_title)).assertExists()
        hub.update { it.copy(unreachable = false) }
        click(R.string.offline_retry)
        compose.onNodeWithText(text(R.string.ios_link_confirm_text)).assertExists()
    }

    @Test
    fun anOfflineScreenRetriesOnItsScheduleAndDoesNotStartOver() {
        val hub = FakeHub(Scenario.SignedOut, FakeHub.Conditions(unreachable = true))
        val (model, _) = show(hub)
        open(model, hub.issueDeviceLink("per_alice"))
        compose.onNodeWithText(text(R.string.offline_title)).assertExists()

        // Two quiet retries fail: after 2 seconds, then 5 more.
        waitOnScreen(Duration.ofSeconds(2))
        waitOnScreen(Duration.ofSeconds(5))
        compose.onNodeWithText(text(R.string.offline_title)).assertExists()
        hub.update { it.copy(unreachable = false) }

        // The third comes 10 seconds after the second, not 2: a failed retry does not restart the schedule.
        waitOnScreen(Duration.ofSeconds(9))
        compose.onNodeWithText(text(R.string.offline_title)).assertExists()
        waitOnScreen(Duration.ofSeconds(1))
        compose.onNodeWithText(text(R.string.ios_link_confirm_text)).assertExists()
    }

    // The passkey step's notes

    @Test
    fun aCancelledPromptSaysSoAndTheButtonStays() {
        val hub = FakeHub(Scenario.SignedOut)
        val (model, env) = show(hub)
        open(model, hub.issueDeviceLink("per_alice"))
        click(R.string.ios_link_confirm_continue)
        click(R.string.onboarding_start)
        env.verifier.failure = PasskeyError.CANCELLED
        click(R.string.onboarding_passkey_button)

        compose.onNodeWithText(text(R.string.onboarding_passkey_cancelled)).assertExists()
        assertNull(hub.viewerId())

        env.verifier.failure = null
        click(R.string.onboarding_passkey_button)
        compose.onNodeWithText(text(R.string.onboarding_done_device, "Our Family")).assertExists()
    }

    /** Android only: without a screen lock the Keystore makes no key; the step says so and offers the settings. */
    @Test
    fun withoutAScreenLockThePasskeyStepSaysSoAndOpensTheSecuritySettings() {
        val hub = FakeHub(Scenario.SignedOut)
        val (model, env) = show(hub)
        open(model, hub.issueDeviceLink("per_alice"))
        click(R.string.ios_link_confirm_continue)
        click(R.string.onboarding_start)
        env.verifier.failure = PasskeyError.USER_VERIFICATION_UNAVAILABLE
        click(R.string.onboarding_passkey_button)

        compose.onNodeWithText(text(R.string.android_no_screen_lock)).assertExists()
        compose.onNodeWithText(text(R.string.onboarding_passkey_failed)).assertDoesNotExist()
        assertNull(hub.viewerId())
        click(R.string.android_set_screen_lock)
        val started = shadowOf(ApplicationProvider.getApplicationContext<android.app.Application>()).nextStartedActivity
        assertEquals(Settings.ACTION_SECURITY_SETTINGS, started.action)
    }

    /** Back while the passkey is made stays on the step: the hub's answer moves the flow on to done. */
    @Test
    fun backWhileThePasskeyIsMadeStaysOnTheStep() {
        val hub = FakeHub(Scenario.SignedOut)
        val (model, env) = show(hub)
        open(model, hub.issueDeviceLink("per_alice"))
        click(R.string.ios_link_confirm_continue)
        click(R.string.onboarding_start)
        val hold = CompletableDeferred<Unit>()
        env.verifier.hold = hold
        click(R.string.onboarding_passkey_button)
        val flow = flow(model)
        assertTrue(flow.busy)
        val step = flow.step

        compose.runOnUiThread { assertTrue(flow.goBack()) }
        assertEquals(step, flow.step)

        env.verifier.hold = null
        hold.complete(Unit)
        // The prompt's answer resumes on the main looper, which Robolectric runs only when asked.
        repeat(50) { if (flow.step != LinkFlow.Step.Done) wait(Duration.ofMillis(20)) }
        assertEquals(LinkFlow.Step.Done, flow.step)
    }

    @Test
    fun aDeviceLinkOfThePersonThisDeviceIsConnectedAsSaysSoAndCloses() {
        val hub = FakeHub(Scenario.SignedOut)
        val (model, env) = show(hub)
        registerDevice(hub, env, "per_alice")
        runBlocking { hub.logout() }
        open(model, hub.issueDeviceLink("per_alice"))
        click(R.string.ios_link_confirm_continue)
        click(R.string.onboarding_start)
        click(R.string.onboarding_passkey_button)

        compose.onNodeWithText(text(R.string.ios_link_same_person, "Alice")).assertExists()
        click(R.string.common_ok)
        assertTrue(model.rootOnboarding.path.isEmpty())
    }

    // A hub this device is signed in to

    @Test
    fun anInviteToTheSignedInHubAsksBeforeItSignsThePersonOut() {
        val hub = FakeHub(Scenario.Default)
        val (model, _) = show(hub)
        assertEquals(HubState.Ready, model.active?.state)
        open(model, hub.issueMemberInvite("acc_family", "Grandma"))

        // Saved here: no address check, but the question.
        compose.onNodeWithText(text(R.string.ios_link_replace_title, origin.string, "Alice")).assertExists()
        click(R.string.ios_link_replace_action)

        compose.onNodeWithText(text(R.string.onboarding_welcome_member_title, "Our Family")).assertExists()
        assertNull(hub.viewerId())
    }

    // O7

    @Test
    fun signInWithoutAKeyTellsHowToConnectThisDevice() {
        val hub = FakeHub(Scenario.SignedOut)
        val (model, _) = show(hub)
        compose.runOnUiThread { model.rootOnboarding.signIn(origin) }
        compose.waitForIdle()

        compose.onNodeWithText("Family Hub").assertExists()
        click(R.string.login_button)

        compose.onNodeWithText(text(R.string.ios_login_no_key)).assertExists()
        assertNull(model.active)
    }

    /** Android only: signing in without a screen lock says so instead of «this passkey doesn't open the hub». */
    @Test
    fun signInWithoutAScreenLockSaysSo() {
        val hub = FakeHub(Scenario.SignedOut)
        val (model, env) = show(hub)
        registerDevice(hub, env, "per_alice")
        runBlocking { hub.logout() }
        env.verifier.failure = PasskeyError.USER_VERIFICATION_UNAVAILABLE
        compose.runOnUiThread { model.rootOnboarding.signIn(origin) }
        compose.waitForIdle()
        click(R.string.login_button)

        compose.onNodeWithText(text(R.string.android_no_screen_lock)).assertExists()
        compose.onNodeWithText(text(R.string.android_set_screen_lock)).assertExists()
        assertNull(model.active)
    }

    @Test
    fun signInWithTheKeyOfThisDeviceOpensTheHub() {
        val hub = FakeHub(Scenario.SignedOut)
        val (model, env) = show(hub)
        registerDevice(hub, env, "per_bob")
        runBlocking { hub.logout() }
        compose.runOnUiThread { model.rootOnboarding.signIn(origin) }
        compose.waitForIdle()
        click(R.string.login_button)

        assertEquals(HubState.Ready, model.active?.state)
        assertEquals("Bob", model.active?.person?.name)
        assertEquals(listOf(text(R.string.ios_reason_signin, origin.string)), env.verifier.reasons.drop(1))
    }

    @Test
    fun aRateLimitedSignInKeepsTheButtonOffForRetryAfter() {
        val hub = FakeHub(Scenario.SignedOut)
        val (model, env) = show(hub)
        registerDevice(hub, env, "per_bob")
        runBlocking { hub.logout() }
        compose.runOnUiThread { model.rootOnboarding.signIn(origin) }
        compose.waitForIdle()
        hub.update { it.copy(rateLimited = true, retryAfter = 20) }
        click(R.string.login_button)

        compose.onNodeWithText(text(R.string.error_rate_limited)).assertExists()
        compose.onNodeWithText(text(R.string.login_button)).assertIsNotEnabled()
        hub.update { it.copy(rateLimited = false) }
        wait(Duration.ofSeconds(20))
        compose.onNodeWithText(text(R.string.login_footnote)).assertExists()
        compose.onNodeWithText(text(R.string.login_button)).assertIsEnabled().performClick()
        compose.waitForIdle()

        assertEquals("Bob", model.active?.person?.name)
    }

    @Test
    fun aSignInWhoseAccessEndedSaysSo() {
        val hub = FakeHub(Scenario.SignedOut)
        val (model, env) = show(hub)
        registerDevice(hub, env, "per_bob")
        runBlocking { hub.logout() }
        hub.update { it.copy(accessEnded = true) }
        compose.runOnUiThread { model.rootOnboarding.signIn(origin) }
        compose.waitForIdle()
        click(R.string.login_button)

        compose.onNodeWithText(text(R.string.login_ended)).assertExists()
    }

    @Test
    fun theActiveHubWhoseSessionEndedShowsItsSignIn() {
        val hub = FakeHub(Scenario.Default)
        val (model, env) = show(hub)
        registerDevice(hub, env, "per_alice")
        hub.endSession()
        compose.runOnUiThread { model.start() }
        compose.waitForIdle()

        assertTrue(model.active?.state is HubState.SignedOut)
        click(R.string.login_button)

        assertEquals(HubState.Ready, model.active?.state)
        assertEquals("Alice", model.active?.person?.name)
    }

    // Helpers

    private fun show(hub: FakeHub): Pair<AppModel, FakeAppEnvironment> {
        val env = FakeAppEnvironment(listOf(hub))
        val model = AppModel(env, scope)
        compose.runOnUiThread { model.start() }
        compose.setContent { FamilyHubTheme(darkTheme = false) { AppRoot(model, NoCamera) } }
        compose.waitForIdle()
        return model to env
    }

    /** A link as the scanner or the paste button hands it over. */
    private fun open(model: AppModel, token: String) {
        compose.runOnUiThread { assertNull(model.paste("${origin.string}/join#t=$token", expected = null)) }
        compose.waitForIdle()
    }

    /** Connects the fake device to [personId] with a device link, as an earlier run of the app did. */
    private fun registerDevice(hub: FakeHub, env: FakeAppEnvironment, personId: String) = runBlocking {
        val document = (hub.discovery() as DiscoveryFetch.Document).document
        val authenticator = env.authenticator(RelyingParty.of(document))
        val registration = authenticator.register(hub.registerBegin(hub.issueDeviceLink(personId), null, null), "Create")
        hub.registerFinish(registration.credential)
        authenticator.commit(registration.key)
    }

    private fun flow(model: AppModel): LinkFlow {
        val step = model.onboarding?.steps?.lastOrNull()
        assertNotNull(step)
        return (step as OnboardingStep.Link).flow
    }

    private fun click(@StringRes id: Int) {
        compose.onNodeWithText(text(id)).performClick()
        compose.waitForIdle()
    }

    /** Lets [duration] pass on Compose's clock, where a screen's own effects wait, then lets the main thread run. */
    private fun waitOnScreen(duration: Duration) {
        compose.mainClock.advanceTimeBy(duration.toMillis())
        shadowOf(Looper.getMainLooper()).idle()
        compose.waitForIdle()
    }

    /** Lets [duration] pass on the main thread's clock: the coroutines' delays end. */
    private fun wait(duration: Duration) {
        shadowOf(Looper.getMainLooper()).idleFor(duration)
        compose.waitForIdle()
    }

    private fun text(@StringRes id: Int) = context.getString(id)

    private fun text(@StringRes id: Int, vararg args: Any) = context.getString(id, *args)

    private object NoCamera : QrCamera {
        override fun isAvailable(context: Context) = false

        @Composable
        override fun Preview(modifier: Modifier, onUnavailable: () -> Unit, onCode: (String) -> Unit) = Unit
    }
}
