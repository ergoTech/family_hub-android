package familyhub.app.ui.family

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LocalContentColor
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Text
import androidx.compose.material3.TopAppBar
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.input.KeyboardCapitalization
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import familyhub.app.R
import familyhub.app.model.ActiveHub
import familyhub.app.model.DeleteFailure
import familyhub.app.model.DeleteModel
import familyhub.app.model.FamilyModel
import familyhub.app.theme.FamilyHubTheme
import familyhub.app.ui.BarTitle
import familyhub.hubkit.icons.TilePalette

/** The key under which the page's model survives a rotation: what was typed, and a module's failure. */
const val DELETE_PAGE_KEY = "delete"

/**
 * F12 «Delete everything»: what goes, the name to type, and the destructive button (`DeleteView` of
 * `fh:ios/FamilyHub/UI/Family/DeleteView.swift`, family-hub v1.11.0). Only an owner has it; anyone else sees the
 * refusal.
 *
 * @param onDeleted the family of these people (their ids) is gone: the app forgets the hub and shows the farewell (F13).
 */
@Composable
fun DeleteScreen(
    hub: ActiveHub,
    family: FamilyModel,
    onDeleted: suspend (people: List<String>) -> Unit,
    back: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val model = remember(hub, family) { hub.kept(DELETE_PAGE_KEY) { DeleteModel(hub, family) }.also { it.family = family } }
    model.onDeleted = onDeleted
    // The family's name is the account's: read it when the people were not read yet (the page opened from a saved state).
    LaunchedEffect(model, model.busy) { if (family.account == null && !model.busy) family.load() }
    // The page stays while the hub deletes the family: its answer has to find the person here.
    DeleteContent(hub, model, back = { if (!model.busy) back() }, modifier)
}

/** F12 drawn from [model]; a test or a preview holds the model in the state it wants. */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun DeleteContent(hub: ActiveHub, model: DeleteModel, back: () -> Unit, modifier: Modifier = Modifier) {
    PageBack(back)
    Scaffold(
        modifier = modifier,
        topBar = {
            TopAppBar(
                title = { BarTitle(stringResource(R.string.account_delete)) },
                navigationIcon = {
                    IconButton(onClick = back) {
                        Icon(painterResource(R.drawable.ic_back), contentDescription = stringResource(R.string.ios_back))
                    }
                },
            )
        },
    ) { padding ->
        if (!hub.isOwner) {
            Column(
                Modifier.padding(padding).fillMaxSize().padding(24.dp),
                verticalArrangement = Arrangement.spacedBy(16.dp, Alignment.CenterVertically),
                horizontalAlignment = Alignment.CenterHorizontally,
            ) {
                Icon(
                    painterResource(R.drawable.ic_lock),
                    contentDescription = null,
                    modifier = Modifier.size(48.dp),
                    tint = MaterialTheme.colorScheme.onSurfaceVariant,
                )
                Text(stringResource(R.string.error_forbidden), textAlign = TextAlign.Center)
            }
        } else {
            DeleteForm(hub, model, Modifier.padding(padding))
        }
    }
    model.error?.let { ErrorDialog(it, dismiss = { model.error = null }) }
}

@Composable
private fun DeleteForm(hub: ActiveHub, model: DeleteModel, modifier: Modifier) {
    val name = model.familyName
    Column(modifier.fillMaxSize().imePadding().verticalScroll(rememberScrollState()).padding(bottom = 16.dp)) {
        Section {
            Row(Modifier.padding(16.dp), horizontalArrangement = Arrangement.spacedBy(12.dp), verticalAlignment = Alignment.Top) {
                Icon(
                    painterResource(R.drawable.ic_warning),
                    contentDescription = null,
                    modifier = Modifier.size(28.dp),
                    tint = MaterialTheme.colorScheme.error,
                )
                Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                    Text(stringResource(R.string.delete_title, name), style = MaterialTheme.typography.titleMedium)
                    Text(
                        stringResource(R.string.delete_text),
                        style = MaterialTheme.typography.bodyMedium,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                    if (hub.isSuperadmin) {
                        Text(
                            stringResource(R.string.delete_superadmin),
                            style = MaterialTheme.typography.bodyMedium,
                            color = FamilyHubTheme.colors.warningText,
                        )
                    }
                }
            }
        }
        val modules = model.modules
        if (modules.isNotEmpty()) {
            Section(header = stringResource(R.string.delete_modules)) {
                modules.forEach { module ->
                    TwoLineRow(
                        title = module.displayName(hub.language()),
                        subtitle = stringResource(R.string.delete_module_data),
                        leading = { IconTile(R.drawable.ic_tab_module, TilePalette.color(module.id).color()) },
                    )
                }
            }
        }
        Section(header = stringResource(R.string.delete_type, name)) {
            OutlinedTextField(
                value = model.typed,
                onValueChange = { model.typed = it },
                modifier = Modifier.fillMaxWidth().padding(12.dp),
                label = { Text(stringResource(R.string.admin_family_name)) },
                placeholder = { Text(name) },
                singleLine = true,
                keyboardOptions = KeyboardOptions(capitalization = KeyboardCapitalization.None, autoCorrectEnabled = false),
            )
        }
        model.failure?.let { failure ->
            Section {
                Text(deleteFailureText(failure, hub.language()), modifier = Modifier.padding(16.dp), style = MaterialTheme.typography.bodyMedium)
            }
        }
        Column(Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 16.dp), horizontalAlignment = Alignment.CenterHorizontally) {
            Button(
                onClick = { model.submit() },
                enabled = model.matches && !model.busy,
                modifier = Modifier.fillMaxWidth().heightIn(min = 52.dp),
                colors = ButtonDefaults.buttonColors(
                    containerColor = MaterialTheme.colorScheme.error,
                    contentColor = MaterialTheme.colorScheme.onError,
                ),
            ) {
                if (model.busy) {
                    CircularProgressIndicator(Modifier.size(20.dp), color = LocalContentColor.current, strokeWidth = 2.dp)
                    Spacer(Modifier.size(8.dp))
                }
                Text(
                    stringResource(if (model.isRetry) R.string.offline_retry else R.string.delete_button),
                    style = MaterialTheme.typography.titleMedium,
                )
            }
            Text(
                stringResource(R.string.delete_footnote),
                modifier = Modifier.padding(top = 8.dp),
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                textAlign = TextAlign.Center,
            )
        }
    }
}

/** What a module's failure says: it did not answer, or it is not installed and may hold the family's data. */
@Composable
fun deleteFailureText(failure: DeleteFailure, language: String): String = when (failure) {
    is DeleteFailure.Upstream -> stringResource(R.string.delete_upstream, failure.name(language))
    is DeleteFailure.NotDeployed -> stringResource(R.string.delete_not_deployed, failure.name(language))
}
