package familyhub.app.ui

import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import familyhub.app.R
import familyhub.app.ui.onboarding.HaloIcon
import familyhub.app.ui.onboarding.OnboardingHeading
import familyhub.app.ui.onboarding.OnboardingPage
import familyhub.app.ui.onboarding.PrimaryButton

/**
 * «Notifications and calls» before the system's question (`fh:ios/FamilyHub/UI/Onboarding/PushPermissionView.swift`,
 * family-hub v1.23.0): over everything, once. «Back» is «Not Now».
 */
@Composable
fun PushPermissionScreen(allow: () -> Unit, notNow: () -> Unit) {
    Dialog(
        onDismissRequest = notNow,
        properties = DialogProperties(usePlatformDefaultWidth = false, decorFitsSystemWindows = false),
    ) {
        Surface(Modifier.fillMaxSize()) {
            OnboardingPage(
                content = {
                    HaloIcon(size = 72.dp, icon = R.drawable.ic_bell)
                    OnboardingHeading(stringResource(R.string.push_title), stringResource(R.string.push_prompt_text))
                    Text(
                        stringResource(R.string.push_prompt_footer),
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        textAlign = TextAlign.Center,
                    )
                },
                buttons = {
                    PrimaryButton(stringResource(R.string.push_prompt_allow), onClick = allow)
                    TextButton(onClick = notNow, modifier = Modifier.fillMaxWidth().heightIn(min = 48.dp)) {
                        Text(stringResource(R.string.push_prompt_notnow))
                    }
                },
            )
        }
    }
}
