package familyhub.app.ui.services

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import familyhub.app.R
import familyhub.app.model.ActiveHub
import familyhub.app.model.AssistantConnector
import familyhub.app.ui.onboarding.HaloIcon
import familyhub.app.ui.onboarding.OnboardingHeading
import familyhub.app.ui.onboarding.PrimaryButton

/**
 * The browser-key step's sheet: one sentence on why, and the button (`BrowserKeySheet` of
 * `fh:ios/FamilyHub/UI/Services/BrowserKeyStep.swift`, family-hub v1.11.0). It shows while the connector has a pending
 * connection; Cancel, a swipe or Back drops it, except while the key is being added.
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun BrowserKeySheet(hub: ActiveHub, connector: AssistantConnector) {
    ModalBottomSheet(
        onDismissRequest = { if (!connector.addingKey) connector.pending = null },
        sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true, confirmValueChange = { !connector.addingKey }),
    ) {
        Column(
            Modifier.navigationBarsPadding().verticalScroll(rememberScrollState()).padding(horizontal = 24.dp, vertical = 8.dp),
            verticalArrangement = Arrangement.spacedBy(16.dp),
            horizontalAlignment = Alignment.CenterHorizontally,
        ) {
            HaloIcon(size = 72.dp, icon = R.drawable.ic_key)
            OnboardingHeading(
                title = stringResource(R.string.ios_services_browser_key_title),
                text = stringResource(R.string.ios_services_browser_key_text),
            )
            PrimaryButton(
                title = stringResource(R.string.ios_services_browser_key_action),
                // The app's scope: the sheet may go while the Custom Tab shows, and the flow still has to finish.
                onClick = { hub.launch { connector.addBrowserKey() } },
                icon = R.drawable.ic_globe,
                busy = connector.addingKey,
            )
            TextButton(onClick = { connector.pending = null }, enabled = !connector.addingKey, modifier = Modifier.fillMaxWidth()) {
                Text(stringResource(R.string.common_cancel))
            }
        }
    }
}
