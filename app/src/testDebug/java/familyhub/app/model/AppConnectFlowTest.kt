package familyhub.app.model

import android.os.Looper
import familyhub.app.R
import familyhub.app.model.FakeWebSheet.Behavior
import familyhub.fakehub.FakeAppAttester
import familyhub.fakehub.FakeHub
import familyhub.fakehub.Scenario
import familyhub.hubkit.auth.AppConnectToken
import familyhub.hubkit.auth.AppKey
import familyhub.hubkit.auth.AppKeyStore
import familyhub.hubkit.auth.KeyAttestation
import familyhub.hubkit.auth.NewAppKey
import familyhub.hubkit.auth.PasskeyError
import familyhub.hubkit.auth.PasskeyException
import familyhub.hubkit.client.HubApi
import familyhub.hubkit.client.HubError
import familyhub.hubkit.client.HubErrorCode
import familyhub.hubkit.client.HubOrigin
import familyhub.hubkit.models.InviteKind
import familyhub.hubkit.models.SignedIn
import familyhub.hubkit.models.TokenInfo
import familyhub.hubkit.models.WebAuthnOptions
import kotlinx.coroutines.MainScope
import kotlinx.coroutines.awaitCancellation
import kotlinx.coroutines.cancel
import org.junit.After
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows.shadowOf

/**
 * App connect from its entry points: O7's button and a scanned link. `AppConnectTests` of
 * `fh:ios/FamilyHubTests/AppConnectTests.swift` (family-hub `8b0179f`), whose address screen and `familyhub://open` cases are
 * in `OnboardingTest`. The app authenticator is the real one, its keys in memory and its prompts counted.
 */
@RunWith(RobolectricTestRunner::class)
class AppConnectFlowTest {
    private val scope = MainScope()

    /** The hub the page is opened on. */
    private val hub = FakeHub(Scenario.SignedOut, FakeHub.Conditions(appConnect = true), origin = "https://family.example.com")

    /** A second hub, the person's real one, for the tests where the tab is bounced to it. */
    private val real = FakeHub(Scenario.SignedOut, FakeHub.Conditions(appConnect = true), origin = "https://hub.example.org")

    private val origin = HubOrigin.parse(hub.origin)!!

    /** The calls the hub got, in order, and what the next of them fail with. */
    private val calls = mutableListOf<String>()
    private val failures = mutableMapOf<String, HubError>()

    /** What each exchange sent as the app's proof. */
    private val attestations = mutableListOf<KeyAttestation?>()

    private inner class Scripted(private val fake: FakeHub) : HubApi by fake {
        private fun note(call: String) {
            calls += call
            failures[call]?.let { throw it }
        }

        override suspend fun exchangeAppConnect(code: String, verifier: String, attestation: KeyAttestation?): AppConnectToken {
            attestations += attestation
            note("exchange")
            return fake.exchangeAppConnect(code, verifier, attestation)
        }

        override suspend fun tokenInfo(token: String): TokenInfo {
            note("tokenInfo")
            return fake.tokenInfo(token)
        }

        override suspend fun registerBegin(token: String, name: String?, accountName: String?): WebAuthnOptions {
            note("registerBegin")
            return fake.registerBegin(token, name, accountName)
        }

        override suspend fun registerFinish(credential: ByteArray): SignedIn {
            note("registerFinish")
            return fake.registerFinish(credential)
        }
    }

    private val sheet = FakeWebSheet(listOf(hub, real))
    private val attester = FakeAppAttester()
    private val env = FakeAppEnvironment(listOf(hub), webSheet = sheet, attester = attester, client = { Scripted(it) })
    private val model = AppModel(env, scope).also { it.start() }

    @After
    fun tearDown() = scope.cancel()

    private fun idle() = shadowOf(Looper.getMainLooper()).idle()

    /** O1a → O7 for the hub, discovery done. */
    private fun signInStep(): SignInFlow {
        model.rootOnboarding.signIn(origin)
        idle()
        return (model.rootOnboarding.path.last() as OnboardingStep.SignIn).flow
    }

    private fun connect(behavior: Behavior = Behavior.Approve): SignInFlow {
        sheet.behavior = behavior
        return signInStep().also {
            it.connectThroughSite()
            idle()
        }
    }

    /** A scanned link of the hub, its address not confirmed yet when the hub is not saved. */
    private fun openLink(token: String): LinkFlow {
        assertNull(model.paste("${hub.origin}/join#t=$token", expected = null))
        idle()
        return (model.onboarding!!.steps.last() as OnboardingStep.Link).flow
    }

    private fun LinkFlow.confirm() {
        confirmHub()
        idle()
    }

    private fun assertNothingWasExchanged() {
        assertEquals("nothing may reach the exchange, at any hub", emptyList<String>(), calls)
        assertTrue(env.keys.allKeys().isEmpty())
        assertTrue(model.hubs.isEmpty())
    }

    // The flow

    @Test
    fun anApprovalConnectsWithoutAPromptAndCommitsTheKey() {
        val flow = connect()

        val opened = sheet.opened.single()
        assertTrue(opened, Regex("""https://family\.example\.com/connect-app#c=[A-Za-z0-9_-]{43}&s=[A-Za-z0-9_-]{22}""").matches(opened))
        assertEquals(listOf("exchange", "tokenInfo", "registerBegin", "registerFinish"), calls)
        assertEquals("the hub wants no proof", listOf<KeyAttestation?>(null), attestations)
        assertEquals("the app's key is made without a prompt of its own", emptyList<String>(), env.verifier.reasons)
        assertFalse("committed after the finish", env.keys.allKeys().single().isPending)
        assertEquals(listOf(hub.origin), model.hubs.map { it.origin })
        assertEquals(HubState.Ready, model.active?.state)
        assertEquals("Alice", model.active?.person?.name)
        assertTrue(model.rootOnboarding.path.isEmpty())
        assertFalse(flow.busy)
    }

    @Test
    fun aRegistrationTheHubRefusesIsDiscarded() {
        failures["registerFinish"] = HubError(HubErrorCode.Invalid, 400)
        val flow = connect()

        assertTrue(env.keys.allKeys().isEmpty())
        assertTrue(model.hubs.isEmpty())
        assertEquals(SignInFlow.Footnote.Error(HubErrorCode.Invalid), flow.footnote)
    }

    @Test
    fun cancellingOrClosingGoesBackAndNamesTheOtherWay() {
        for (behavior in listOf(Behavior.Cancel, Behavior.Close)) {
            val flow = connect(behavior)

            // Android: not an error, but the words that name the device link.
            assertEquals(SignInFlow.Footnote.SiteLeft, flow.footnote)
            assertFalse(flow.footnote.isError)
            assertEquals(SignInFlow.Phase.Ready, flow.phase)
            assertNull(model.dialog)
            assertNothingWasExchanged()
            model.rootOnboarding.back()
        }
    }

    @Test
    fun aForeignOrMalformedCallbackIsNeverUsed() {
        val code = "A".repeat(43)
        val state = "B".repeat(22)
        val issuer = "https%3A%2F%2Ffamily.example.com"
        for (
        callback in listOf(
            "familyhub://connect?code=$code&state=$state&iss=$issuer", // another attempt's state
            "familyhub://connect?code=short&state=$state&iss=$issuer", // a malformed code
            "familyhub://connect?state=$state&iss=$issuer", // no code
            "https://family.example.com/connect?code=$code&state=$state&iss=$issuer", // not the app's scheme
        )
        ) {
            assertEquals(callback, SignInFlow.Footnote.StartAgain, connect(Behavior.Answer(callback)).footnote)
            assertNothingWasExchanged()
            model.rootOnboarding.back()
        }
    }

    // The issuer

    /**
     * The tab is opened on a hostile hub and bounced to the person's real one, which approves there: the real hub's code
     * arrives with the real hub as the issuer. It never reaches an exchange.
     */
    @Test
    fun aCodeFromAnotherHubIsNeverExchanged() {
        assertEquals(SignInFlow.Footnote.StartAgain, connect(Behavior.Bounce(real.origin)).footnote)
        assertNothingWasExchanged()
    }

    @Test
    fun aCallbackWithoutTheRightIssuerIsNeverUsed() {
        for (
        issuer in listOf(
            null, // no issuer at all
            "", // an empty one
            "https%3A%2F%2Ffamily.example.com&iss=https%3A%2F%2Ffamily.example.com", // the right one twice
            "https%3A%2F%2Fhub.example.net", // another hub's
            "https%3A%2F%2Ffamily.example.com%2Fconnect-app", // a path
            "family.example.com", // not an origin
            "http%3A%2F%2Ffamily.example.com", // not https
        )
        ) {
            // The hub keeps at most five approvals of one person waiting.
            sheet.person = if (sheet.person == "per_alice") "per_bob" else "per_alice"
            assertEquals("$issuer", SignInFlow.Footnote.StartAgain, connect(Behavior.ApproveWithIssuer(issuer)).footnote)
            assertNothingWasExchanged()
            model.rootOnboarding.back()
        }
    }

    @Test
    fun theRightIssuerWorksInAnyCaseOfTheOrigin() {
        connect(Behavior.ApproveWithIssuer("HTTPS%3A%2F%2FFamily.Example.COM"))
        assertEquals(HubState.Ready, model.active?.state)
    }

    @Test
    fun aScannedLinkOfAnotherHubIsNeverExchangedEither() {
        val flow = openLink(hub.issueDeviceLink("per_alice"))
        sheet.behavior = Behavior.Bounce(real.origin)
        flow.confirm()

        assertEquals(LinkFlow.Phase.Problem(LinkProblem.StartAgain), flow.phase)
        assertNothingWasExchanged()
    }

    // What the hub answers

    @Test
    fun anExpiredOrUsedCodeSaysStartAgain() {
        failures["exchange"] = HubError(HubErrorCode.NotFound, 404)
        assertEquals(SignInFlow.Footnote.StartAgain, connect().footnote)
        assertEquals(listOf("exchange"), calls)
        assertTrue(env.keys.allKeys().isEmpty())
    }

    /** Discovery was read before the hub began to want an attestation: no retry helps, the text names the links. */
    @Test
    fun aHubThatRefusesTheAppWithoutAnAttestationSaysSo() {
        val flow = signInStep()
        hub.update { it.copy(androidKeyAttestation = true) }
        flow.connectThroughSite()
        idle()

        assertEquals(SignInFlow.Footnote.CannotAttest, flow.footnote)
        assertTrue(env.keys.allKeys().isEmpty())
    }

    // The attestation

    /** A hub that serves the Android app: iPhones attest with Apple's service there, this app with the Keystore. */
    private fun wantAttestation() = hub.update { it.copy(appAttest = true, androidKeyAttestation = true) }

    @Test
    fun aHubThatWantsAnAttestationGetsOneOverItsOwnUrlTheCodeAndTheVerifier() {
        wantAttestation()
        connect()

        assertEquals(HubState.Ready, model.active?.state)
        assertEquals("Alice", model.active?.person?.name)
        assertEquals(1, attester.attested.size)
        assertEquals(2, attestations.single()!!.chain.size)
        assertEquals(emptyList<String>(), env.verifier.reasons)
    }

    /** Said before the person signs in on the page for nothing. */
    @Test
    fun aPhoneThatCannotAttestIsToldBeforeThePageOpens() {
        wantAttestation()
        attester.behavior = FakeAppAttester.Behavior.Unsupported
        assertEquals(SignInFlow.Footnote.CannotAttest, connect().footnote)
        assertTrue(sheet.opened.isEmpty())
        assertNothingWasExchanged()
    }

    /** Such a phone still connects where nobody asks for the proof. */
    @Test
    fun aPhoneThatCannotAttestConnectsToAHubThatWantsNoProof() {
        attester.behavior = FakeAppAttester.Behavior.Unsupported
        connect()
        assertEquals(HubState.Ready, model.active?.state)
    }

    /** An emulator's software key, an unlocked phone, an app of another signature: the hub refuses the chain. */
    @Test
    fun aProofTheHubRefusesNamesTheLinksAndIsNotSentAgain() {
        wantAttestation()
        attester.behavior = FakeAppAttester.Behavior.AttestsGarbage
        val flow = connect()
        assertEquals(SignInFlow.Footnote.CannotAttest, flow.footnote)
        assertEquals(listOf("exchange"), calls)
        assertTrue(env.keys.allKeys().isEmpty())

        // The next tap is a new attempt, on the page.
        attester.behavior = FakeAppAttester.Behavior.Attests
        flow.connectThroughSite()
        idle()
        assertEquals(2, sheet.opened.size)
        assertEquals(HubState.Ready, model.active?.state)
    }

    /** The phone had no attestation keys (offline since long ago): nothing was exchanged, so the code is still good. */
    @Test
    fun anAttestationThatFailedIsTriedAgainWithTheSameCode() {
        wantAttestation()
        attester.behavior = FakeAppAttester.Behavior.Fails
        val flow = connect()
        assertEquals(SignInFlow.Footnote.AttestFailed, flow.footnote)
        assertTrue(flow.footnote.isError)
        assertEquals(SignInFlow.Phase.Ready, flow.phase)
        assertNothingWasExchanged()

        attester.behavior = FakeAppAttester.Behavior.Attests
        flow.connectThroughSite()
        idle()
        assertEquals("without the page", 1, sheet.opened.size)
        assertEquals(HubState.Ready, model.active?.state)
    }

    /** The code ran out while the phone had no attestation: from there on the button opens the page again. */
    @Test
    fun aCodeThatRanOutBeforeTheAttestationStartsAgain() {
        wantAttestation()
        attester.behavior = FakeAppAttester.Behavior.Fails
        val flow = connect()
        attester.behavior = FakeAppAttester.Behavior.Attests
        failures["exchange"] = HubError(HubErrorCode.NotFound, 404)
        flow.connectThroughSite()
        idle()
        assertEquals(SignInFlow.Footnote.StartAgain, flow.footnote)
        assertEquals(1, sheet.opened.size)

        failures.clear()
        flow.connectThroughSite()
        idle()
        assertEquals(2, sheet.opened.size)
        assertEquals(HubState.Ready, model.active?.state)
    }

    /** The phone looked able to attest, and the Keystore then refused for good: nothing is sent, the links are named. */
    @Test
    fun anAttestationThatNeverComesNamesTheLinks() {
        wantAttestation()
        attester.behavior = FakeAppAttester.Behavior.Refuses
        assertEquals(SignInFlow.Footnote.CannotAttest, connect().footnote)
        assertEquals("the page was opened", 1, sheet.opened.size)
        assertNothingWasExchanged()
    }

    /** A cut connection: the same code again, with a new key. */
    @Test
    fun aRetriedExchangeIsAttestedAnew() {
        wantAttestation()
        failures["exchange"] = HubError.offline()
        val flow = connect()
        failures.clear()
        flow.retry()
        idle()

        assertEquals(1, sheet.opened.size)
        assertEquals(2, attester.attested.size)
        assertArrayEquals("the same hub, code and verifier", attester.attested[0], attester.attested[1])
        assertEquals(HubState.Ready, model.active?.state)
    }

    @Test
    fun aRateLimitedExchangeWaits() {
        failures["exchange"] = HubError(HubErrorCode.RateLimited, 429, retryAfter = 30)
        val flow = connect()
        assertEquals(SignInFlow.Footnote.RateLimited, flow.footnote)
        assertTrue(flow.rateLimit.isBlocked)
        flow.connectThroughSite()
        idle()
        assertEquals("blocked: no second tab", 1, sheet.opened.size)
    }

    @Test
    fun anOfflineExchangeShowsTheOfflineState() {
        failures["exchange"] = HubError.offline()
        val flow = connect()
        assertTrue("${flow.phase}", (flow.phase as? SignInFlow.Phase.Problem)?.problem is LinkProblem.Offline)

        // The approval is kept: the retry exchanges the same code, without the page.
        failures.clear()
        flow.retry()
        idle()
        assertEquals(1, sheet.opened.size)
        assertEquals(HubState.Ready, model.active?.state)
    }

    /** Android: the page used the link up, so a cut connection must not cost it. */
    @Test
    fun aLinkWhoseExchangeWasCutOffGoesOnWithTheSameCode() {
        val flow = openLink(hub.issueDeviceLink("per_alice"))
        failures["tokenInfo"] = HubError.unreachable()
        flow.confirm()
        assertTrue((flow.phase as LinkFlow.Phase.Problem).problem is LinkProblem.Offline)

        failures.clear()
        flow.retry()
        idle()

        assertEquals(1, sheet.opened.size)
        assertEquals("the code is exchanged once", 1, calls.count { it == "exchange" })
        assertEquals(HubState.Ready, model.active?.state)
    }

    /** Android: back from `/connect-app` with the link used up: not a silent close, but how to make another link. */
    @Test
    fun leavingThePageAfterTheLinkWasUsedNamesTheWayToAnother() {
        val flow = openLink(hub.issueDeviceLink("per_alice"))
        failures["exchange"] = HubError(HubErrorCode.NotFound, 404)
        flow.confirm()
        sheet.behavior = Behavior.Close
        flow.retry()
        idle()

        assertTrue(sheet.opened.last().startsWith("https://family.example.com/connect-app#c="))
        assertEquals(LinkFlow.Phase.Problem(LinkProblem.Dead(InviteKind.Device)), flow.phase)
    }

    /** A rotation starts the active hub's sign-in again: the approval that waits for the network is not lost. */
    @Test
    fun startingAgainKeepsAnApprovalThatWaitsForTheNetwork() {
        failures["exchange"] = HubError.offline()
        val flow = connect()
        flow.start()
        idle()
        assertTrue("${flow.phase}", flow.phase is SignInFlow.Phase.Problem)

        failures.clear()
        flow.retry()
        idle()
        assertEquals(1, sheet.opened.size)
        assertEquals(HubState.Ready, model.active?.state)
    }

    /** Android: the offline screen retries by itself; the browser opens only after a tap. */
    @Test
    fun theOfflineScreensOwnRetryNeverOpensTheBrowser() {
        connect()
        sheet.opened.clear()
        sheet.person = "per_bob"
        hub.update { it.copy(unreachable = true) }
        val flow = openLink(hub.issueDeviceLink("per_bob"))
        assertTrue((flow.phase as LinkFlow.Phase.Problem).problem is LinkProblem.Offline)

        hub.update { it.copy(unreachable = false) }
        flow.retry()
        idle()
        assertEquals("a saved hub too", LinkFlow.Phase.ConfirmHub, flow.phase)
        assertTrue(sheet.opened.isEmpty())

        flow.confirm()
        assertEquals(1, sheet.opened.size)
        assertEquals("Bob", model.active?.person?.name)
    }

    /** Android only: the hub's page approved, and the Keystore makes no key without a screen lock. */
    @Test
    fun aDeviceWithoutAScreenLockSaysSo() {
        val locked = FakeAppEnvironment(listOf(hub), webSheet = sheet, keys = NoScreenLockKeys(env.keys))
        val model = AppModel(locked, scope)
        model.rootOnboarding.signIn(origin)
        idle()
        val flow = (model.rootOnboarding.path.last() as OnboardingStep.SignIn).flow
        flow.connectThroughSite()
        idle()
        assertEquals(SignInFlow.Footnote.NoScreenLock, flow.footnote)
    }

    // Entry points

    @Test
    fun o7OffersTheSiteOnlyWithAppConnectAndNoKey() {
        assertTrue(signInStep().usesSite)
        assertEquals("typing the address opens nothing: the tab waits for the button", emptyList<String>(), sheet.opened)
        model.rootOnboarding.back()

        for (
        conditions in listOf(
            FakeHub.Conditions(), // an older hub
            FakeHub.Conditions(appConnect = true, appAttest = true), // the default hub: iPhones only
        )
        ) {
            hub.setConditions(conditions)
            assertFalse("$conditions", signInStep().usesSite)
            model.rootOnboarding.back()
        }
        for (appAttest in listOf(true, false)) {
            hub.setConditions(FakeHub.Conditions(appConnect = true, appAttest = appAttest, androidKeyAttestation = true))
            assertTrue("the hub takes Android's attestation, app_attest $appAttest", signInStep().usesSite)
            model.rootOnboarding.back()
        }
    }

    @Test
    fun aKeyOfThisDeviceSignsInUnlessItIsLost() {
        fun usesSite(lost: Set<HubOrigin>): Boolean {
            val model = AppModel(FakeAppEnvironment(listOf(hub), known = listOf(origin), lost = lost), scope)
            model.rootOnboarding.signIn(origin)
            idle()
            return (model.rootOnboarding.path.last() as OnboardingStep.SignIn).flow.usesSite
        }
        assertFalse("«Sign in» with the key", usesSite(lost = emptySet()))
        assertTrue("a lost key signs nobody in", usesSite(lost = setOf(origin)))
    }

    @Test
    fun theSignedOutActiveHubUsesTheSameRule() {
        connect()
        hub.endSession()
        // The key went with the app's data of another day: only the saved hub is left.
        env.keys.allKeys().forEach(env.keys::delete)
        model.start()
        idle()
        val flow = model.signInFlow(model.active!!).also { it.start() }
        idle()
        assertTrue(flow.usesSite)

        flow.connectThroughSite()
        idle()
        assertEquals(HubState.Ready, model.active?.state)
    }

    @Test
    fun aScannedLinkOpensThePageOnJoinAfterTheAddressIsConfirmed() {
        val token = hub.issueMemberInvite("acc_family", "Grandma")
        val flow = openLink(token)
        assertEquals("a hub not saved here: its address is confirmed first", LinkFlow.Phase.ConfirmHub, flow.phase)
        assertTrue(sheet.opened.isEmpty())

        flow.confirm()

        val opened = sheet.opened.single()
        assertTrue(opened.startsWith("https://family.example.com/join#t=$token&c="))
        assertEquals(emptyList<String>(), env.verifier.reasons)
        assertEquals(HubState.Ready, model.active?.state)
        assertTrue(model.rootOnboarding.path.isEmpty())
    }

    @Test
    fun aScannedLinkClosedOnThePageGoesBack() {
        val flow = openLink(hub.issueDeviceLink("per_alice"))
        sheet.behavior = Behavior.Close
        flow.confirm()

        assertTrue("back to O1", model.rootOnboarding.path.isEmpty())
        assertNothingWasExchanged()
    }

    @Test
    fun aRetryAfterARefusedCallbackOpensTheLinkAgainWithoutAsking() {
        val flow = openLink(hub.issueDeviceLink("per_alice"))
        sheet.behavior = Behavior.ApproveWithIssuer(null)
        flow.confirm()
        assertEquals(LinkFlow.Phase.Problem(LinkProblem.StartAgain), flow.phase)

        sheet.behavior = Behavior.Approve
        flow.retry()
        idle()

        assertEquals(2, sheet.opened.size)
        assertTrue(sheet.opened.all { "/join#t=" in it })
        assertEquals(HubState.Ready, model.active?.state)
    }

    /** Android: the page used the link up before the exchange failed, so the retry signs in instead of opening a dead link. */
    @Test
    fun aRetryAfterThePageTookTheLinkOpensConnectApp() {
        val flow = openLink(hub.issueDeviceLink("per_alice"))
        failures["exchange"] = HubError(HubErrorCode.NotFound, 404)
        flow.confirm()
        assertEquals(LinkFlow.Phase.Problem(LinkProblem.StartAgain), flow.phase)

        failures.clear()
        flow.retry()
        idle()

        assertTrue(sheet.opened.last().startsWith("https://family.example.com/connect-app#c="))
        assertEquals(HubState.Ready, model.active?.state)
    }

    @Test
    fun aLinkOfASavedHubSkipsTheAddressCheck() {
        connect()
        // Another person of the family: this device holds Alice's key.
        sheet.person = "per_bob"
        assertNull(model.paste("${hub.origin}/join#t=${hub.issueDeviceLink("per_bob")}", expected = null))
        idle()

        assertTrue(sheet.opened.last().startsWith("https://family.example.com/join#t="))
        assertEquals("Bob", model.active?.person?.name)
        assertEquals("one record for the hub", listOf("per_bob"), model.hubs.map { it.personId })
    }

    @Test
    fun thePersonThisDeviceIsConnectedAsIsNamed() {
        connect()
        val flow = openLink(hub.issueDeviceLink("per_alice"))
        assertEquals("Alice", flow.samePerson)
        assertEquals("no second key", 1, env.keys.allKeys().size)

        flow.dismissSamePerson()
        assertNull(model.overlay)
        assertEquals(HubState.Ready, model.active?.state)
    }

    /** The page would use the link up, and a phone whose proof the hub refuses has no other way in. */
    @Test
    fun aLinkOfAHubThatWantsAnAttestationKeepsTheAppsOwnSteps() {
        wantAttestation()
        attester.behavior = FakeAppAttester.Behavior.Unsupported
        val flow = openLink(hub.issueDeviceLink("per_alice"))
        flow.confirm()
        assertEquals(LinkFlow.Phase.Redeem, flow.phase)
        assertTrue(sheet.opened.isEmpty())
    }

    // The callback's way through the app

    /** The real sheet: the callback comes as a link of the app's scheme, and reaches the attempt that waits for it. */
    @Test
    fun theCallbackReachesTheWaitingAttemptThroughTheAppsScheme() {
        var page: String? = null
        val tab = object : InAppBrowser {
            override suspend fun open(url: String, sensitive: Boolean) {
                page = url
                awaitCancellation()
            }
        }
        val model = AppModel(FakeAppEnvironment(listOf(hub), webSheet = CustomTabSheet { tab }), scope)
        model.rootOnboarding.signIn(origin)
        idle()
        (model.rootOnboarding.path.last() as OnboardingStep.SignIn).flow.connectThroughSite()
        idle()
        val fragment = page!!.substringAfter("#c=")
        val code = hub.issueAppConnectGrant(fragment.substringBefore("&s="), "per_alice")

        model.openAppLink(hub.appConnectCallback(APP_SCHEME, fragment.substringAfter("&s="), code))
        idle()

        assertEquals(HubState.Ready, model.active?.state)
        assertEquals("Alice", model.active?.person?.name)
    }

    // A callback nobody waits for

    private val stray = "familyhub://connect?code=${"A".repeat(43)}&state=${"B".repeat(22)}&iss=https%3A%2F%2Ffamily.example.com"

    /** A link's flow is not restored: the person finds themselves on O1, and is told. */
    @Test
    fun anApprovalThatFindsNeitherAnAttemptNorO7IsAnAlert() {
        model.openAppLink("familyhub://connect?error=cancelled&state=${"B".repeat(22)}&iss=https%3A%2F%2Ffamily.example.com")
        model.openAppLink("familyhub://connect?code=x")
        assertNull("a cancel and a malformed text say nothing", model.dialog)

        model.openAppLink(stray)
        assertEquals(R.string.ios_connect_start_again, (model.dialog as AppDialog.Alert).message)
        assertNothingWasExchanged()
    }

    @Test
    fun anApprovalThatFindsTheActiveHubSignedOutIsItsSignInsNote() {
        connect()
        hub.endSession()
        model.start()
        idle()
        calls.clear()

        model.openAppLink(stray)

        assertNull(model.dialog)
        assertEquals(SignInFlow.Footnote.StartAgain, model.signInFlow(model.active!!).footnote)
        assertEquals(emptyList<String>(), calls)
    }

    /** The system ended the process while the tab was open: the restored O7 says to start again. */
    @Test
    fun aCallbackThatFindsNoAttemptIsDroppedAndO7SaysStartAgain() {
        val flow = signInStep()
        model.openAppLink(stray)
        idle()

        assertEquals(SignInFlow.Footnote.StartAgain, flow.footnote)
        assertNothingWasExchanged()
    }

    private class NoScreenLockKeys(private val keys: AppKeyStore) : AppKeyStore by keys {
        override fun create(record: (ByteArray) -> AppKey): NewAppKey =
            throw PasskeyException(PasskeyError.NO_SCREEN_LOCK)
    }
}
