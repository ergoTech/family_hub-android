package familyhub.app.ui.onboarding

import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import familyhub.app.R
import familyhub.app.model.SignInFlow
import familyhub.app.model.SignInFlow.Footnote
import familyhub.app.model.SignInFlow.Phase
import familyhub.app.theme.FamilyHubTheme

/**
 * O7: sign in to a hub with this device's key, or through the hub's own website when there is none here and the hub
 * offers app connect (`fh:ios/FamilyHub/UI/Onboarding/SignInView.swift`, family-hub `8b0179f`).
 *
 * @param otherHub picks another saved hub, in the active hub's sign-in; null hides «Another hub».
 * @param removeHub asks to remove the active hub from this device; null hides «Remove this hub».
 */
@Composable
fun SignInView(flow: SignInFlow, otherHub: (() -> Unit)? = null, removeHub: (() -> Unit)? = null) {
    when (val phase = flow.phase) {
        Phase.Checking -> Checking(flow.origin.string, text = null)
        is Phase.Problem -> HubProblemView(
            problem = phase.problem,
            origin = flow.origin.string,
            retry = flow::retry,
            otherHub = otherHub,
            removeHub = removeHub,
        )
        Phase.Ready -> Ready(flow, otherHub, removeHub)
    }
}

@Composable
private fun Ready(flow: SignInFlow, otherHub: (() -> Unit)?, removeHub: (() -> Unit)?) {
    val reason = stringResource(R.string.ios_reason_signin, flow.origin.string)
    val footnote = flow.footnote
    OnboardingPage(
        content = {
            HaloIcon(size = 72.dp, icon = R.drawable.ic_hub)
            OnboardingHeading(
                flow.title ?: stringResource(R.string.app_name),
                stringResource(if (flow.usesSite) R.string.ios_login_site_text else R.string.login_subtitle_passkey),
            )
            HubAddressLine(flow.origin.string)
        },
        buttons = {
            // The plain footnote is about this device's key: nothing to say where the website signs in.
            if (!flow.usesSite || footnote != Footnote.Normal) {
                Text(
                    footnoteText(footnote),
                    style = MaterialTheme.typography.bodySmall,
                    color = if (footnote.isError) FamilyHubTheme.colors.dangerText else MaterialTheme.colorScheme.onSurfaceVariant,
                    textAlign = TextAlign.Center,
                )
            }
            if (footnote == Footnote.NoScreenLock) ScreenLockButton()
            if (flow.usesSite) {
                // The person is back from the website already: only the phone's part is tried again.
                val again = footnote == Footnote.AttestFailed
                PrimaryButton(
                    title = stringResource(if (again) R.string.offline_retry else R.string.ios_login_site),
                    onClick = flow::connectThroughSite,
                    icon = if (again) null else R.drawable.ic_globe,
                    enabled = !flow.rateLimit.isBlocked,
                    busy = flow.busy,
                )
            } else {
                PrimaryButton(
                    title = stringResource(if (flow.busy) R.string.login_waiting else R.string.login_button),
                    onClick = { flow.signIn(reason) },
                    icon = R.drawable.ic_lock,
                    enabled = !flow.rateLimit.isBlocked,
                    busy = flow.busy,
                )
            }
            if (otherHub != null) OtherHubButton(otherHub)
            if (removeHub != null) RemoveHubButton(removeHub)
        },
    )
}

/** «Another hub»: the way out of a hub whose tabs do not show, to another saved one. */
@Composable
fun OtherHubButton(onClick: () -> Unit) {
    TextButton(onClick = onClick) { Text(stringResource(R.string.ios_login_other_hub)) }
}

/**
 * «Remove this hub»: the way out of the only saved hub when its tabs do not show (it does not answer, refuses the app,
 * or has no session here and no key signs in), where S1 cannot be reached. Asks first.
 */
@Composable
fun RemoveHubButton(onClick: () -> Unit) {
    TextButton(onClick = onClick) { Text(stringResource(R.string.android_hub_remove_this)) }
}

@Composable
private fun footnoteText(footnote: Footnote): String = when (footnote) {
    Footnote.Normal -> stringResource(R.string.login_footnote)
    Footnote.Cancelled -> stringResource(R.string.login_cancelled)
    Footnote.Failed -> stringResource(R.string.login_failed)
    Footnote.Ended -> stringResource(R.string.login_ended)
    Footnote.NoKey, Footnote.SiteLeft -> stringResource(R.string.ios_login_no_key)
    Footnote.KeyLost -> stringResource(R.string.android_key_lost)
    Footnote.NoScreenLock -> stringResource(R.string.android_no_screen_lock)
    Footnote.NotAsked -> stringResource(R.string.stepup_failed)
    Footnote.StartAgain -> stringResource(R.string.ios_connect_start_again)
    Footnote.CannotAttest -> stringResource(R.string.android_connect_cannot_attest)
    Footnote.AttestFailed -> stringResource(R.string.android_connect_attest_failed)
    Footnote.RateLimited -> stringResource(R.string.error_rate_limited)
    is Footnote.Error -> errorText(footnote.code)
}
