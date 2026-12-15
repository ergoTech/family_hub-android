package familyhub.app.ui.onboarding

import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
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
 * O7: sign in to a hub with this device's key (`fh:ios/FamilyHub/UI/Onboarding/SignInView.swift`, family-hub v1.11.0),
 * without iOS's «Sign in through the hub's website» (app connect, PLAN B3) and «Another hub» (the hub switcher is
 * E2's).
 */
@Composable
fun SignInView(flow: SignInFlow) {
    when (val phase = flow.phase) {
        Phase.Checking -> Checking(flow.origin.string, text = null)
        is Phase.Problem -> HubProblemView(
            problem = phase.problem,
            origin = flow.origin.string,
            retry = flow::retry,
        )
        Phase.Ready -> Ready(flow)
    }
}

@Composable
private fun Ready(flow: SignInFlow) {
    val reason = stringResource(R.string.ios_reason_signin, flow.origin.string)
    val footnote = flow.footnote
    OnboardingPage(
        content = {
            HaloIcon(size = 72.dp, icon = R.drawable.ic_hub)
            OnboardingHeading(flow.title ?: stringResource(R.string.app_name), stringResource(R.string.login_subtitle_passkey))
            HubAddressLine(flow.origin.string)
        },
        buttons = {
            Text(
                footnoteText(footnote),
                style = MaterialTheme.typography.bodySmall,
                color = if (footnote.isError) FamilyHubTheme.colors.dangerText else MaterialTheme.colorScheme.onSurfaceVariant,
                textAlign = TextAlign.Center,
            )
            if (footnote == Footnote.NoScreenLock) ScreenLockButton()
            PrimaryButton(
                title = stringResource(if (flow.busy) R.string.login_waiting else R.string.login_button),
                onClick = { flow.signIn(reason) },
                icon = R.drawable.ic_lock,
                enabled = !flow.rateLimit.isBlocked,
                busy = flow.busy,
            )
        },
    )
}

@Composable
private fun footnoteText(footnote: Footnote): String = when (footnote) {
    Footnote.Normal -> stringResource(R.string.login_footnote)
    Footnote.Cancelled -> stringResource(R.string.login_cancelled)
    Footnote.Failed -> stringResource(R.string.login_failed)
    Footnote.Ended -> stringResource(R.string.login_ended)
    Footnote.NoKey -> stringResource(R.string.ios_login_no_key)
    Footnote.KeyLost -> stringResource(R.string.android_key_lost)
    Footnote.NoScreenLock -> stringResource(R.string.android_no_screen_lock)
    Footnote.RateLimited -> stringResource(R.string.error_rate_limited)
    is Footnote.Error -> errorText(footnote.code)
}
