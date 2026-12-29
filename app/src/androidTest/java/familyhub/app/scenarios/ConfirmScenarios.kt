package familyhub.app.scenarios

import androidx.compose.ui.test.assertIsNotEnabled
import androidx.compose.ui.test.hasTestTag
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.performTextInput
import androidx.compose.ui.test.performTextReplacement
import familyhub.app.DebugLaunch
import familyhub.app.R
import familyhub.app.ui.CONFIRM_BANNER_TAG
import familyhub.app.ui.CONFIRM_CODE_TAG
import familyhub.app.ui.CONFIRM_PAIR_CODE_TAG
import familyhub.app.ui.CONFIRM_SHEET_TAG
import familyhub.fakehub.FakeHub
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Test

/**
 * The confirmation sheet (`fh:ios/FamilyHubUITests/ConfirmSheetUITests.swift`, family-hub v1.23.0). From the banner, on a
 * phone without confirmation keys: approved or denied through the session, or only denied when a device with keys has to
 * approve. From a tapped push, on a phone with them ([familyhub.app.DebugConfirms]): the trust step, the outcomes, a
 * changed receiver, the values of `show`, a sign-up and a pairing. The keys are software ones, so no system prompt is
 * here: `KeystoreDeviceKeysTest` has that.
 */
class ConfirmScenarios : AppScenario() {
    private val banner = hasTestTag(CONFIRM_BANNER_TAG)
    private val approve get() = button(text(R.string.confirm_approve))

    /** The sheet of a push the person tapped. */
    private fun openFromAPush(kind: String) = launch(DebugLaunch.EXTRA_CONFIRM to kind)

    /** How the newest request ended for the module that asked. */
    private fun assertResult(state: String, reason: String = "") {
        val id = hub.sentPushes().last { it.payload.cap != null }.payload.id
        val result = hub.confirmResult(id)!!
        assertEquals(state to reason, result.state to result.reason)
    }

    private fun trustStep(name: String = "Mac (Paseo)") {
        tap(approve)
        shown(text(R.string.confirm_trust_title, name), "the trust step comes before the prompt")
    }

    private fun openFromTheBanner(kind: String, title: String) {
        launch(DebugLaunch.EXTRA_CONFIRM to kind)
        tap(banner)
        shown(hasTestTag(CONFIRM_CODE_TAG), "the sheet is open")
        // The banner behind the sheet names the request in one line with its module.
        shown(title)
    }

    private fun state() = hub.confirmState(DebugLaunch.CONFIRM_ID)

    private fun assertDecided(outcome: Int, state: String) {
        shown(text(outcome))
        assertEquals(state, state())
        tap(text(R.string.confirm_close))
        waitUntilGone(hasText(text(outcome)), "the sheet closes")
        waitUntilGone(banner, "nothing waits any more")
        assertInFront()
    }

    @Test
    fun theBannerOpensWhatWaits() {
        openFromTheBanner("banner", "Send the message?")
        shown("To: Bella's teacher")

        tap(approve)

        assertDecided(R.string.confirm_done_approved, "approved")
    }

    @Test
    fun denyingEndsTheRequest() {
        openFromTheBanner("banner", "Send the message?")

        tap(text(R.string.confirm_deny))

        assertDecided(R.string.confirm_done_denied, "denied")
    }

    @Test
    fun aRequestForADeviceWithKeysCanOnlyBeDenied() {
        openFromTheBanner("nokeys", "Log in to example.com?")
        shown(text(R.string.confirm_nokeys), "the sheet says where it is approved")
        assertFalse("no «Approve»", exists(approve))
        assertNull("still open", state())

        tap(text(R.string.confirm_deny))

        assertDecided(R.string.confirm_done_denied, "denied")
    }

    @Test
    fun approvingForANewReceiverAsksToTrustItFirst() {
        openFromAPush("login")
        shown("Log in to example.com?")
        shown("Mac (Paseo)")
        shown(hasTestTag(CONFIRM_CODE_TAG))
        trustStep()

        tap(text(R.string.confirm_trust_yes))

        shown(text(R.string.confirm_done_approved))
        shown(text(R.string.confirm_done_sent, "Mac (Paseo)"))
        assertResult("approved")
        tap(text(R.string.confirm_close))
        waitUntilGone(hasTestTag(CONFIRM_SHEET_TAG), "the sheet closes")
        assertInFront()
    }

    @Test
    fun aNewReceiverNamedLikeATrustedOneIsWarnedAbout() {
        openFromAPush("twin")
        trustStep()
        shown(text(R.string.confirm_trust_samename_title))

        tap(text(R.string.confirm_trust_no))

        shown(text(R.string.confirm_done_denied))
        assertResult("denied", "untrusted")
    }

    @Test
    fun aSignUpShowsWhatItSavesAndMakesThePasswordHere() {
        openFromAPush("signup")
        shown("Create a login on example.com?")
        shown(text(R.string.confirm_mint_header))
        shown("https://example.com")
        shown("alice@example.com")
        trustStep()

        tap(text(R.string.confirm_trust_yes))

        shown(text(R.string.confirm_done_sent, "Mac (Paseo)"))
        assertResult("approved")
    }

    @Test
    fun aSignUpThisPhoneCannotMakeSaysSo() {
        openFromAPush("signup-rules")
        shown(text(R.string.confirm_done_rules))
        assertFalse("no «Approve»", exists(approve))
        assertResult("failed", "rules")
    }

    @Test
    fun aReceiverWithAChangedKeyIsRefusedAndThePersonWarned() {
        openFromAPush("changed")
        shown(text(R.string.confirm_changed_title))
        assertFalse("no «Approve»", exists(approve))
        assertResult("failed", "receiver_changed")
    }

    @Test
    fun aBundleThisPhoneDidNotSignIsRefusedAndThePersonWarned() {
        openFromAPush("forged")
        shown(text(R.string.confirm_done_forged_title))
        assertFalse("no «Approve»", exists(approve))
        assertResult("failed", "open")
    }

    @Test
    fun showRevealsTheValuesHereAndHidesThem() {
        openFromAPush("show")
        shown("Show the login for example.com?")
        tap(approve)
        shown("correct horse battery staple")

        tap(text(R.string.confirm_show_hide))

        shown(text(R.string.confirm_done_approved))
        assertFalse("the values are gone", exists(hasText("correct horse battery staple")))
        assertResult("approved")
    }

    @Test
    fun aPairingIsApprovedOnlyWithTheReceiversCode() {
        openFromAPush("pair-scan")
        shown(hasTestTag(CONFIRM_PAIR_CODE_TAG), "the code is asked for")
        compose.onNode(approve).assertIsNotEnabled()
        compose.onNode(hasTestTag(CONFIRM_PAIR_CODE_TAG)).performTextInput(FakeHub.STRANGER_CODE)
        shown(text(R.string.confirm_pair_wrong, FakeHub.PAIRING_NAME))
        compose.onNode(approve).assertIsNotEnabled()

        compose.onNode(hasTestTag(CONFIRM_PAIR_CODE_TAG)).performTextReplacement(FakeHub.PAIRING_CODE)
        shown(text(R.string.confirm_pair_match))
        tap(approve)

        shown(text(R.string.confirm_done_paired, FakeHub.PAIRING_NAME))
        assertResult("approved")
    }
}
