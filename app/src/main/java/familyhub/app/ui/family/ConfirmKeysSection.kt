package familyhub.app.ui.family

import androidx.annotation.DrawableRes
import androidx.compose.foundation.layout.Column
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
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.unit.dp
import familyhub.app.R
import familyhub.app.model.ConfirmKeysModel
import familyhub.app.model.ConfirmKeysModel.State
import familyhub.app.theme.FamilyHubTheme
import familyhub.app.ui.AppFormat
import familyhub.app.ui.DialogText
import familyhub.hubkit.confirm.ReceiverPin

/**
 * «Notifications and calls» → «Confirmations» (`ConfirmSettingsSection` and `TrustedReceiversView` of
 * `fh:ios/FamilyHub/Confirm/ConfirmViews.swift`, family-hub v1.23.0): turn confirmations on for this phone, then its
 * signing key's fingerprint and «Make New Keys», and under them «Trusted receivers», which iOS has on a page of its own.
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
    if (state is State.On) TrustedReceivers(model)
    if (resetting) {
        DangerDialog(
            title = stringResource(R.string.confirm_settings_reset_confirm),
            text = stringResource(R.string.confirm_settings_reset_text),
            action = stringResource(R.string.confirm_settings_reset),
            onConfirm = {
                resetting = false
                model.enable()
            },
            cancel = { resetting = false },
        )
    }
    model.error?.let { ErrorDialog(it, dismiss = model::dismissError) }
}

/** Each receiver this phone trusts on the hub: its service, its fingerprint and since when, with «Forget». */
@Composable
private fun TrustedReceivers(model: ConfirmKeysModel) {
    var forgetting by remember { mutableStateOf<ReceiverPin?>(null) }
    Section(header = stringResource(R.string.confirm_receivers_title)) {
        if (model.receivers.isEmpty()) Words(stringResource(R.string.confirm_receivers_none))
        model.receivers.forEach { pin ->
            ListItem(
                overlineContent = { Text(model.moduleName(pin.module)) },
                headlineContent = { Text(pin.name) },
                supportingContent = {
                    Column {
                        Text(pin.fingerprint, fontFamily = FontFamily.Monospace)
                        Text(
                            stringResource(
                                R.string.confirm_receivers_since,
                                AppFormat.day(pin.pinnedAt, LocalConfiguration.current.locales[0]),
                            ),
                        )
                    }
                },
                trailingContent = {
                    TextButton(onClick = { forgetting = pin }) {
                        Text(stringResource(R.string.confirm_receivers_forget), color = FamilyHubTheme.colors.dangerText)
                    }
                },
                colors = ListItemDefaults.colors(containerColor = Color.Transparent),
            )
        }
    }
    forgetting?.let { pin ->
        DangerDialog(
            title = stringResource(R.string.confirm_receivers_forget_confirm, pin.name),
            text = stringResource(R.string.confirm_receivers_forget_text),
            action = stringResource(R.string.confirm_receivers_forget),
            onConfirm = {
                forgetting = null
                model.forget(pin)
            },
            cancel = { forgetting = null },
        )
    }
}

@Composable
private fun Words(text: String) {
    Text(text, modifier = Modifier.padding(16.dp), style = MaterialTheme.typography.bodyMedium)
}

@Composable
internal fun ButtonRow(
    title: String,
    busy: Boolean,
    color: Color = MaterialTheme.colorScheme.primary,
    @DrawableRes icon: Int = R.drawable.ic_lock,
    onClick: () -> Unit,
) {
    ListItem(
        headlineContent = { Text(title, color = color) },
        modifier = Modifier.fillMaxWidth().clickableUnless(busy, onClick),
        leadingContent = { Icon(painterResource(icon), contentDescription = null, tint = color) },
        trailingContent = if (busy) ({ CircularProgressIndicator(Modifier.size(24.dp), strokeWidth = 2.dp) }) else null,
        colors = ListItemDefaults.colors(containerColor = Color.Transparent),
    )
}

@Composable
internal fun DangerDialog(title: String, text: String, action: String, onConfirm: () -> Unit, cancel: () -> Unit) {
    AlertDialog(
        onDismissRequest = cancel,
        title = { Text(title) },
        text = { DialogText(text) },
        confirmButton = { TextButton(onClick = onConfirm) { Text(action, color = MaterialTheme.colorScheme.error) } },
        dismissButton = { TextButton(onClick = cancel) { Text(stringResource(R.string.common_cancel)) } },
    )
}
