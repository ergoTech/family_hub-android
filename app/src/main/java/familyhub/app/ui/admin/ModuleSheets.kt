package familyhub.app.ui.admin

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.selection.selectableGroup
import androidx.compose.foundation.selection.toggleable
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.Checkbox
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.ListItem
import androidx.compose.material3.ListItemDefaults
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.RadioButton
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.input.KeyboardCapitalization
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.unit.dp
import familyhub.app.R
import familyhub.app.model.ActiveHub
import familyhub.app.model.AdminStore
import familyhub.app.model.ModulePageModel
import familyhub.app.model.quoted
import familyhub.app.theme.FamilyHubTheme
import familyhub.app.ui.family.CompactError
import familyhub.app.ui.family.PlaceholderRows
import familyhub.app.ui.onboarding.PrimaryButton
import familyhub.hubkit.models.AdminModule

// A7 (who can use a module), A8 (its secrets) and A9 (remove it) as sheets over A6
// (`fh:ios/FamilyHub/UI/Admin/AdminModulePage.swift`, family-hub v1.16.0).

/** The tags of the sheets' controls, for tests. */
const val MODULE_SHEET_BUTTON_TAG = "module.sheet.button"
const val SECRET_NAME_TAG = "module.secret.name"
const val SECRET_VALUE_TAG = "module.secret.value"

/** A sheet with its title, a «Close», the content scrolling and the button under it. */
@Composable
private fun SheetFrame(
    model: ModulePageModel,
    title: String,
    button: @Composable () -> Unit,
    content: @Composable ColumnScope.() -> Unit,
) = SheetFrame(title, model.busy, model::dismissSheet, button, content)

/** The same for a sheet of the page with its own state. */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
internal fun SheetFrame(
    title: String,
    busy: Boolean,
    dismiss: () -> Unit,
    button: @Composable () -> Unit,
    content: @Composable ColumnScope.() -> Unit,
) {
    // The sheet keeps the first lambda of its state, so it reads the latest [busy] through this.
    val writing by rememberUpdatedState(busy)
    ModalBottomSheet(
        onDismissRequest = dismiss,
        sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true, confirmValueChange = { !writing }),
    ) {
        Column(Modifier.fillMaxWidth().navigationBarsPadding().imePadding()) {
            Row(Modifier.fillMaxWidth().padding(start = 24.dp, end = 12.dp), verticalAlignment = Alignment.CenterVertically) {
                Text(
                    title,
                    modifier = Modifier.weight(1f).semantics { heading() },
                    style = MaterialTheme.typography.titleLarge,
                )
                IconButton(onClick = dismiss, enabled = !busy) {
                    Icon(painterResource(R.drawable.ic_close), contentDescription = stringResource(R.string.common_close))
                }
            }
            Column(
                Modifier.weight(1f, fill = false).verticalScroll(rememberScrollState()).padding(bottom = 8.dp),
                content = content,
            )
            Column(Modifier.fillMaxWidth().padding(horizontal = 24.dp, vertical = 8.dp)) { button() }
        }
    }
}

@Composable
internal fun SheetText(text: String, modifier: Modifier = Modifier) {
    Text(
        text,
        modifier.fillMaxWidth().padding(horizontal = 24.dp, vertical = 8.dp),
        style = MaterialTheme.typography.bodyMedium,
        color = MaterialTheme.colorScheme.onSurfaceVariant,
    )
}

@Composable
private fun SheetHeader(text: String) {
    Text(
        text,
        Modifier.padding(start = 24.dp, top = 12.dp, bottom = 4.dp).semantics { heading() },
        style = MaterialTheme.typography.titleSmall,
        color = MaterialTheme.colorScheme.primary,
    )
}

// A7

@Composable
fun VisibilitySheet(hub: ActiveHub, store: AdminStore, model: ModulePageModel) {
    LaunchedEffect(store) { if (store.accounts == null) store.refreshAccounts() }
    SheetFrame(
        model,
        title = stringResource(R.string.module_visibility),
        button = {
            PrimaryButton(
                title = stringResource(R.string.common_save),
                onClick = { hub.launch { model.saveVisibility() } },
                modifier = Modifier.testTag(MODULE_SHEET_BUTTON_TAG),
                enabled = model.canSaveVisibility,
                busy = model.busy,
            )
        },
    ) {
        ListItem(
            headlineContent = { Text(stringResource(R.string.module_visibility_all)) },
            modifier = Modifier.toggleable(model.visibleToAll, role = Role.Switch) { model.visibleToAll = it },
            trailingContent = { Switch(checked = model.visibleToAll, onCheckedChange = null) },
            colors = transparentItem(),
        )
        SheetText(stringResource(R.string.module_visibility_footer))
        if (!model.visibleToAll) {
            SheetHeader(stringResource(R.string.module_visibility_families))
            val accounts = store.accounts
            val error = store.accountsError
            when {
                accounts != null -> accounts.forEach { account ->
                    val chosen = account.id in model.chosen
                    ListItem(
                        headlineContent = { Text(account.name) },
                        modifier = Modifier.toggleable(chosen, role = Role.Checkbox) { model.toggle(account.id) },
                        trailingContent = { Checkbox(checked = chosen, onCheckedChange = null) },
                        colors = transparentItem(),
                    )
                }
                error != null -> CompactError(error, retry = { hub.launch { store.refreshAccounts() } })
                else -> PlaceholderRows()
            }
        }
    }
}

// A8

@Composable
fun SecretsSheet(hub: ActiveHub, model: ModulePageModel, module: AdminModule) {
    SheetFrame(
        model,
        title = stringResource(R.string.secrets_title),
        button = {
            PrimaryButton(
                title = stringResource(R.string.common_save),
                onClick = { hub.launch { model.saveSecrets() } },
                modifier = Modifier.testTag(MODULE_SHEET_BUTTON_TAG),
                busy = model.busy,
            )
        },
    ) {
        SheetText(stringResource(R.string.secrets_text, quoted(module.displayName(hub.language()), hub.locale)))
        val fields = Modifier.fillMaxWidth().padding(horizontal = 24.dp, vertical = 4.dp)
        if (module.secrets.isNotEmpty()) {
            module.secrets.forEach { name ->
                SecretValueField(
                    value = model.secretValues[name].orEmpty(),
                    change = { model.secretValues = model.secretValues + (name to it) },
                    label = name,
                    modifier = fields,
                    hint = stringResource(R.string.secrets_keep),
                )
            }
        } else {
            SheetText(stringResource(R.string.secrets_none))
            model.secretRows.forEachIndexed { i, row ->
                OutlinedTextField(
                    value = row.name,
                    onValueChange = { model.editSecretRow(i, row.copy(name = it)) },
                    modifier = fields.testTag(SECRET_NAME_TAG),
                    label = { Text(stringResource(R.string.secrets_name)) },
                    placeholder = { Text("API_TOKEN", fontFamily = FontFamily.Monospace) },
                    textStyle = MaterialTheme.typography.bodyLarge.copy(fontFamily = FontFamily.Monospace),
                    singleLine = true,
                    keyboardOptions = KeyboardOptions(
                        capitalization = KeyboardCapitalization.Characters,
                        autoCorrectEnabled = false,
                        keyboardType = KeyboardType.Ascii,
                    ),
                )
                SecretValueField(
                    value = row.value,
                    change = { model.editSecretRow(i, row.copy(value = it)) },
                    label = stringResource(R.string.secrets_value),
                    modifier = fields.testTag(SECRET_VALUE_TAG).padding(bottom = 8.dp),
                )
            }
            TextButton(onClick = model::addSecretRow, modifier = Modifier.padding(horizontal = 16.dp)) {
                Icon(painterResource(R.drawable.ic_add), contentDescription = null)
                Text(stringResource(R.string.secrets_add), Modifier.padding(start = 8.dp))
            }
        }
        if (model.secretNameInvalid) {
            Text(
                stringResource(R.string.secrets_name_invalid),
                Modifier.padding(horizontal = 24.dp, vertical = 8.dp).semantics { liveRegion = LiveRegionMode.Polite },
                style = MaterialTheme.typography.bodySmall,
                color = FamilyHubTheme.colors.dangerText,
            )
        }
    }
}

@Composable
private fun SecretValueField(
    value: String,
    change: (String) -> Unit,
    label: String,
    modifier: Modifier = Modifier,
    hint: String? = null,
) {
    OutlinedTextField(
        value = value,
        onValueChange = change,
        modifier = modifier,
        label = { Text(label, fontFamily = FontFamily.Monospace) },
        supportingText = hint?.let { { Text(it) } },
        singleLine = true,
        visualTransformation = PasswordVisualTransformation(),
        keyboardOptions = KeyboardOptions(
            capitalization = KeyboardCapitalization.None,
            autoCorrectEnabled = false,
            keyboardType = KeyboardType.Password,
        ),
    )
}

// A9

@Composable
fun RemoveSheet(hub: ActiveHub, model: ModulePageModel, module: AdminModule) {
    val wipe = model.wipe
    SheetFrame(
        model,
        title = stringResource(R.string.module_remove, module.displayName(hub.language())),
        button = {
            Button(
                onClick = { hub.launch { model.remove() } },
                enabled = wipe != null && !model.busy,
                modifier = Modifier.fillMaxWidth().heightIn(min = 52.dp).testTag(MODULE_SHEET_BUTTON_TAG),
                colors = ButtonDefaults.buttonColors(
                    containerColor = MaterialTheme.colorScheme.error,
                    contentColor = MaterialTheme.colorScheme.onError,
                ),
            ) {
                Text(
                    stringResource(if (wipe == true) R.string.module_remove_button_wipe else R.string.module_remove_button),
                    style = MaterialTheme.typography.titleMedium,
                )
            }
        },
    ) {
        SheetText(stringResource(R.string.module_remove_text, quoted(module.displayName(hub.language()), hub.locale)))
        SheetHeader(stringResource(R.string.module_remove_data))
        Column(Modifier.selectableGroup()) {
            Choice(model, false, R.string.module_remove_keep, R.string.module_remove_keep_text)
            Choice(model, true, R.string.module_remove_wipe, R.string.module_remove_wipe_text)
        }
    }
}

@Composable
private fun Choice(model: ModulePageModel, value: Boolean, title: Int, text: Int) {
    val selected = model.wipe == value
    ListItem(
        headlineContent = { Text(stringResource(title)) },
        supportingContent = { Text(stringResource(text)) },
        modifier = Modifier.selectable(selected = selected, role = Role.RadioButton) { model.wipe = value },
        leadingContent = { RadioButton(selected = selected, onClick = null) },
        colors = transparentItem(),
    )
}

/** A row on the sheet's own background. */
@Composable
private fun transparentItem() = ListItemDefaults.colors(containerColor = Color.Transparent)
