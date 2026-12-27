package familyhub.app.ui.family

import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Icon
import androidx.compose.material3.ListItem
import androidx.compose.material3.ListItemDefaults
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.unit.dp
import familyhub.app.R
import familyhub.app.model.ConfirmKeysModel
import familyhub.app.model.ConfirmKeysModel.State
import familyhub.app.theme.FamilyHubTheme
import familyhub.app.ui.DialogText

/**
 * «Notifications and calls» → «Confirmations» (`ConfirmSettingsSection` of
 * `fh:ios/FamilyHub/Confirm/ConfirmViews.swift`, family-hub v1.22.0): turn confirmations on for this phone, then its
 * signing key's fingerprint and «Make New Keys». «Trusted receivers» joins with T8.4.
 */
@Composable
fun ConfirmKeysSection(model: ConfirmKeysModel) {
    val state = model.state
    if (state == State.Unknown) return
    var resetting by rememberSaveable { mutableStateOf(false) }
    Section(
        header = stringResource(R.string.confirm_settings_header),
        footer = when (state) {
            State.Off, State.Lost -> stringResource(R.string.confirm_settings_footer_off)
            is State.On -> stringResource(R.string.confirm_settings_footer_on)
            else -> null
        },
    ) {
        when (state) {
            State.Unknown -> Unit
            State.Unsupported -> Words(stringResource(R.string.android_confirm_unsupported))
            State.Off -> ButtonRow(stringResource(R.string.confirm_settings_on), model.busy, onClick = { model.enable() })
            State.Lost -> {
                Words(stringResource(R.string.confirm_keysgone))
                ButtonRow(stringResource(R.string.confirm_settings_on), model.busy, onClick = { model.enable() })
            }
            State.NotOnHub -> {
                Words(stringResource(R.string.confirm_settings_notregistered))
                ButtonRow(stringResource(R.string.confirm_retry), model.busy, onClick = { model.sendAgain() })
            }
            is State.On -> {
                ListItem(
                    headlineContent = { Text(stringResource(R.string.confirm_settings_thisphone)) },
                    supportingContent = { Text(state.fingerprint, fontFamily = FontFamily.Monospace) },
                    colors = ListItemDefaults.colors(containerColor = Color.Transparent),
                )
                ButtonRow(
                    stringResource(R.string.confirm_settings_reset),
                    model.busy,
                    color = FamilyHubTheme.colors.dangerText,
                    onClick = { resetting = true },
                )
            }
        }
    }
    if (resetting) {
        ResetDialog(
            reset = {
                resetting = false
                model.enable()
            },
            cancel = { resetting = false },
        )
    }
    model.error?.let { ErrorDialog(it, dismiss = model::dismissError) }
}

@Composable
private fun Words(text: String) {
    Text(text, modifier = Modifier.padding(16.dp), style = MaterialTheme.typography.bodyMedium)
}

@Composable
private fun ButtonRow(title: String, busy: Boolean, color: Color = MaterialTheme.colorScheme.primary, onClick: () -> Unit) {
    ListItem(
        headlineContent = { Text(title, color = color) },
        modifier = Modifier.fillMaxWidth().clickableUnless(busy, onClick),
        leadingContent = { Icon(painterResource(R.drawable.ic_lock), contentDescription = null, tint = color) },
        trailingContent = if (busy) ({ CircularProgressIndicator(Modifier.size(24.dp), strokeWidth = 2.dp) }) else null,
        colors = ListItemDefaults.colors(containerColor = Color.Transparent),
    )
}

@Composable
private fun ResetDialog(reset: () -> Unit, cancel: () -> Unit) {
    AlertDialog(
        onDismissRequest = cancel,
        title = { Text(stringResource(R.string.confirm_settings_reset_confirm)) },
        text = { DialogText(stringResource(R.string.confirm_settings_reset_text)) },
        confirmButton = {
            TextButton(onClick = reset) {
                Text(stringResource(R.string.confirm_settings_reset), color = MaterialTheme.colorScheme.error)
            }
        },
        dismissButton = { TextButton(onClick = cancel) { Text(stringResource(R.string.common_cancel)) } },
    )
}
