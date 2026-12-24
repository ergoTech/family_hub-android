package familyhub.app.scenarios

import androidx.compose.ui.test.hasTestTag
import androidx.compose.ui.test.hasText
import familyhub.app.DebugLaunch
import familyhub.app.R
import familyhub.app.ui.CONFIRM_BANNER_TAG
import familyhub.app.ui.CONFIRM_CODE_TAG
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Test

/**
 * The confirmation sheet as far as it goes without this device's confirmation keys (docs/PLAN.md, B2): the banner opens
 * what waits, and it is approved or denied through the session; a request only such a device approves can be denied here
 * and nothing else (`fh:ios/FamilyHubUITests/ConfirmSheetUITests.swift`, family-hub v1.16.0).
 */
class ConfirmScenarios : AppScenario() {
    private val banner = hasTestTag(CONFIRM_BANNER_TAG)
    private val approve get() = button(text(R.string.confirm_approve))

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
        openFromTheBanner("login", "Log in to example.com?")
        shown(text(R.string.android_confirm_on_iphone), "the sheet says where it is approved")
        assertFalse("no «Approve»", exists(approve))
        assertNull("still open", state())

        tap(text(R.string.confirm_deny))

        assertDecided(R.string.confirm_done_denied, "denied")
    }
}
