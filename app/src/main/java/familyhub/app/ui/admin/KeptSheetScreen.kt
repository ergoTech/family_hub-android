package familyhub.app.ui.admin

import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.KeyboardCapitalization
import androidx.compose.ui.unit.dp
import familyhub.app.R
import familyhub.app.model.ActiveHub
import familyhub.app.model.AdminStore
import familyhub.app.model.JobKind
import familyhub.app.model.KeptSheetModel
import familyhub.app.model.quoted
import familyhub.app.ui.HapticOnce
import familyhub.app.ui.family.AppLanguage
import familyhub.app.ui.family.ErrorDialog
import familyhub.app.ui.family.PageBack
import familyhub.app.ui.family.PageScaffold
import familyhub.app.ui.onboarding.PrimaryButton
import familyhub.app.ui.warning

/** The key under which A4's model for [moduleId] survives a rotation ([ActiveHub.kept]). */
fun keptSheetKey(moduleId: String) = "admin-kept:$moduleId"

/**
 * A4: erases the kept data of a module that is not installed, with its id typed, and shows the job (`KeptSheet` of
 * `fh:ios/FamilyHub/UI/Admin/AdminFamilies.swift`, family-hub v1.16.0). Leaving never stops the job.
 *
 * @param install «Install again»: leaves this page for A5.
 */
@Composable
fun KeptSheetScreen(hub: ActiveHub, store: AdminStore, moduleId: String, install: () -> Unit, close: () -> Unit) {
    val model = remember(hub, moduleId) { hub.kept(keptSheetKey(moduleId)) { KeptSheetModel(hub, store, moduleId) } }
    val context = LocalContext.current
    val tags = remember { AppLanguage.tags(context) }
    val name = quoted(moduleId, AppLanguage.resolve(tags, LocalConfiguration.current.locales))
    LaunchedEffect(model.finished) { if (model.finished) close() }
    DisposableEffect(model) { onDispose { model.leave() } }
    PageBack(close)
    val job = model.job
    // The data is gone: the warning of the iOS app's «erased» capsule, once per job.
    if (job != null && model.succeeded) HapticOnce(job.id) { warning() }
    PageScaffold(
        title = stringResource(R.string.admin_kept_wipe_title, name),
        back = close,
        sidePadding = 0.dp,
        buttons = when {
            job == null -> {
                {
                    DestructiveButton(
                        title = stringResource(R.string.admin_kept_wipe_button),
                        onClick = model::wipe,
                        enabled = model.matches,
                        busy = model.busy,
                    )
                    TextButton(onClick = install, enabled = !model.busy, modifier = Modifier.fillMaxWidth().heightIn(min = 48.dp)) {
                        Text(stringResource(R.string.admin_kept_install))
                    }
                }
            }
            model.succeeded -> {
                { PrimaryButton(title = stringResource(R.string.common_done), onClick = close) }
            }
            else -> null
        },
    ) {
        if (job == null) WipeForm(model, name) else JobProgress(hub, job, JobKind.Wipe, name)
    }
    model.error?.let { ErrorDialog(it, dismiss = { model.error = null }) }
}

@Composable
private fun WipeForm(model: KeptSheetModel, name: String) {
    Column(Modifier.fillMaxWidth().padding(horizontal = 24.dp)) {
        Text(stringResource(R.string.admin_kept_wipe_text, name, name), style = MaterialTheme.typography.bodyMedium)
        Text(
            stringResource(R.string.admin_kept_wipe_type, model.moduleId),
            Modifier.padding(top = 24.dp, bottom = 8.dp),
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
        OutlinedTextField(
            value = model.typed,
            onValueChange = { model.typed = it },
            modifier = Modifier.fillMaxWidth(),
            textStyle = MaterialTheme.typography.bodyLarge.copy(fontFamily = FontFamily.Monospace),
            // The field's name for a screen reader, as on iOS; it reads as the hint while the field is empty.
            label = { Text(model.moduleId, fontFamily = FontFamily.Monospace) },
            singleLine = true,
            keyboardOptions = KeyboardOptions(
                capitalization = KeyboardCapitalization.None, autoCorrectEnabled = false, imeAction = ImeAction.Done,
            ),
            keyboardActions = KeyboardActions(onDone = { model.wipe() }),
        )
    }
}
