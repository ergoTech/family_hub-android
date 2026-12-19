package familyhub.app.ui.family

import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.ListItem
import androidx.compose.material3.ListItemDefaults
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.KeyboardCapitalization
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import familyhub.app.R
import familyhub.app.model.ActiveHub
import familyhub.app.model.FamilyModel
import familyhub.app.model.PasskeysModel
import familyhub.app.model.takeCharacters
import familyhub.app.theme.FamilyHubTheme
import familyhub.app.ui.onboarding.PrimaryButton
import familyhub.hubkit.models.Passkey
import kotlinx.coroutines.launch

/** The longest name a passkey is given (`PasskeySheet` of `PasskeysView.swift`). */
private const val NAME_MAX_LENGTH = 40

/**
 * F6: one passkey, by its [id]: its name, and «Delete» (never the only one) (`PasskeySheet` of
 * `fh:ios/FamilyHub/UI/Family/PasskeysView.swift`, family-hub v1.11.0). The page leaves when the key is no longer in the
 * list: it was removed here, or somewhere else meanwhile.
 */
@Composable
fun PasskeyScreen(hub: ActiveHub, family: FamilyModel, id: String, back: () -> Unit, modifier: Modifier = Modifier) {
    val scope = rememberCoroutineScope()
    val model = remember(hub) { passkeysModel(hub) }
    // Restored after the death of the process, this page is the first to be shown: the list is not read yet.
    LaunchedEffect(model) { if (model.passkeys == null) model.load() }
    val passkey = model.passkeys?.firstOrNull { it.id == id }
    val loaded = model.passkeys != null
    // Gone: removed here (the model drops it as soon as the hub says so) or elsewhere, which the list shows.
    LaunchedEffect(loaded, passkey == null) {
        if (loaded && passkey == null) back()
    }
    PageBack(back)
    if (passkey != null) {
        PasskeyContent(model, family, passkey, only = (model.passkeys?.size ?: 0) <= 1, back, modifier)
    } else {
        // Not read yet (or gone, and the page is leaving): the bar and a quiet list, never an empty screen.
        PageScaffold(title = stringResource(R.string.passkeys_title), back = back, modifier = modifier, sidePadding = 0.dp) {
            if (model.loadError == null) PlaceholderRows() else CompactError(model.loadError!!, retry = { scope.launch { model.load() } })
        }
    }
}

/** F6 drawn from [model]; a test or a preview holds the model in the state it wants. */
@Composable
fun PasskeyContent(
    model: PasskeysModel,
    family: FamilyModel,
    passkey: Passkey,
    only: Boolean,
    back: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val scope = rememberCoroutineScope()
    var name by rememberSaveable(passkey.id) { mutableStateOf(passkey.name) }
    var confirmsRemoval by rememberSaveable { mutableStateOf(false) }
    val trimmed = name.trim()
    val busy = model.busy
    val canSave = trimmed.isNotEmpty() && trimmed != passkey.name && !busy
    val save = {
        if (canSave) {
            scope.launch {
                if (model.submitRename(passkey, trimmed)) {
                    family.invalidate()
                    back()
                }
            }
        }
    }
    PageScaffold(
        title = passkey.name,
        back = back,
        modifier = modifier,
        sidePadding = 0.dp,
        buttons = { PrimaryButton(title = stringResource(R.string.common_save), onClick = { save() }, enabled = canSave, busy = busy) },
    ) {
        OutlinedTextField(
            value = name,
            onValueChange = { name = it.takeCharacters(NAME_MAX_LENGTH) },
            modifier = Modifier.fillMaxWidth().padding(horizontal = 24.dp),
            label = { Text(stringResource(R.string.passkeys_name)) },
            singleLine = true,
            keyboardOptions = KeyboardOptions(capitalization = KeyboardCapitalization.Words, imeAction = ImeAction.Done),
            keyboardActions = KeyboardActions(onDone = { save() }),
        )
        Section(footer = if (only) stringResource(R.string.passkeys_last) else null) {
            ListItem(
                headlineContent = {
                    if (busy) {
                        CircularProgressIndicator(Modifier.padding(4.dp), strokeWidth = 2.dp)
                    } else {
                        Text(
                            stringResource(R.string.common_delete),
                            modifier = Modifier.fillMaxWidth(),
                            color = if (only) MaterialTheme.colorScheme.onSurface.copy(alpha = 0.38f) else FamilyHubTheme.colors.dangerText,
                            textAlign = TextAlign.Center,
                        )
                    }
                },
                modifier = Modifier.fillMaxWidth().clickableUnless(only || busy) { confirmsRemoval = true },
                colors = ListItemDefaults.colors(containerColor = Color.Transparent),
            )
        }
    }
    if (confirmsRemoval) {
        AlertDialog(
            onDismissRequest = { confirmsRemoval = false },
            title = { Text(stringResource(R.string.passkeys_remove_confirm, passkey.name)) },
            text = {
                // The key this app keeps for the hub also goes from this phone.
                Text(stringResource(if (passkey.app != null) R.string.ios_passkey_remove_app else R.string.passkeys_remove_text))
            },
            confirmButton = {
                TextButton(onClick = {
                    confirmsRemoval = false
                    model.submitRemove(passkey)
                }) {
                    Text(stringResource(R.string.common_delete), color = MaterialTheme.colorScheme.error)
                }
            },
            dismissButton = { TextButton(onClick = { confirmsRemoval = false }) { Text(stringResource(R.string.common_cancel)) } },
        )
    }
    model.error?.let { ErrorDialog(it, dismiss = model::clearError) }
}
