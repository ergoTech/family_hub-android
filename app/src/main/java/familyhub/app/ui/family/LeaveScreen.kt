package familyhub.app.ui.family

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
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
import familyhub.app.model.FamilyModel
import familyhub.app.model.LeaveModel
import familyhub.app.ui.BarTitle
import familyhub.hubkit.models.SelfDelete

/** The key under which the page's model survives a rotation: what was typed, and a refusal the hub answered. */
const val LEAVE_PAGE_KEY = "leave"

/**
 * «Delete my account», behind F1's row: the form while the hub allows it, else why not (`LeaveSheet` of
 * `fh:ios/FamilyHub/UI/Family/LeaveView.swift`, family-hub v1.17.1). A page, as F12 «Delete everything» is one here.
 *
 * @param onLeft the person is gone: the app forgets the hub and shows the farewell (F13).
 * @param deleteEverything the last owner's way out: F12 in this page's place.
 */
@Composable
fun LeaveScreen(
    hub: ActiveHub,
    family: FamilyModel,
    onLeft: suspend () -> Unit,
    deleteEverything: () -> Unit,
    back: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val model = remember(hub, family) { hub.kept(LEAVE_PAGE_KEY) { LeaveModel(hub, family) }.also { it.family = family } }
    model.onLeft = onLeft
    LaunchedEffect(model, hub.refreshEpoch, model.busy) { model.read(hub.refreshEpoch) }
    // The hub offers it no longer: the row is gone on the root too.
    LaunchedEffect(model, model.isOffered) { if (!model.isOffered) back() }
    // The page stays while the hub deletes the account: its answer has to find the person here.
    LeaveContent(model, deleteEverything, back = { if (!model.busy) back() }, modifier)
}

/** The page drawn from [model]; a test or a preview holds the model in the state it wants. */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun LeaveContent(model: LeaveModel, deleteEverything: () -> Unit, back: () -> Unit, modifier: Modifier = Modifier) {
    PageBack(back)
    Scaffold(
        modifier = modifier,
        topBar = {
            TopAppBar(
                title = { BarTitle(stringResource(R.string.leave_row)) },
                navigationIcon = {
                    IconButton(onClick = back) {
                        Icon(painterResource(R.drawable.ic_back), contentDescription = stringResource(R.string.ios_back))
                    }
                },
            )
        },
    ) { padding ->
        Column(
            Modifier.padding(padding).fillMaxSize().imePadding().verticalScroll(rememberScrollState()).padding(bottom = 16.dp),
        ) {
            when (model.state) {
                SelfDelete.Allowed -> LeaveForm(model)
                SelfDelete.LastOwner -> Refusal(stringResource(R.string.leave_last_owner, model.familyName)) {
                    if (model.offersDeleteAll) DestructiveButton(stringResource(R.string.delete_button), onClick = deleteEverything)
                }
                SelfDelete.Superadmin -> Refusal(stringResource(R.string.leave_superadmin))
                null -> PlaceholderRows()
            }
        }
    }
    model.error?.let { ErrorDialog(it, dismiss = { model.error = null }) }
}

@Composable
private fun LeaveForm(model: LeaveModel) {
    Section {
        Row(Modifier.padding(16.dp), horizontalArrangement = Arrangement.spacedBy(12.dp), verticalAlignment = Alignment.Top) {
            Icon(
                painterResource(R.drawable.ic_warning),
                contentDescription = null,
                modifier = Modifier.size(28.dp),
                tint = MaterialTheme.colorScheme.error,
            )
            Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                Text(stringResource(R.string.leave_headline, model.familyName), style = MaterialTheme.typography.titleMedium)
                Text(
                    stringResource(R.string.leave_text),
                    style = MaterialTheme.typography.bodyMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
        }
    }
    Section(header = stringResource(R.string.leave_type, model.name)) {
        OutlinedTextField(
            value = model.typed,
            onValueChange = { model.typed = it },
            modifier = Modifier.fillMaxWidth().padding(12.dp),
            label = { Text(stringResource(R.string.onboarding_name_label)) },
            placeholder = { Text(model.name) },
            singleLine = true,
            keyboardOptions = KeyboardOptions(capitalization = KeyboardCapitalization.None, autoCorrectEnabled = false),
        )
    }
    Column(Modifier.fillMaxWidth().padding(16.dp), horizontalAlignment = Alignment.CenterHorizontally) {
        DestructiveButton(
            stringResource(R.string.leave_button), onClick = model::submit, enabled = model.matches && !model.busy, busy = model.busy,
        )
        Text(
            stringResource(R.string.delete_footnote),
            modifier = Modifier.padding(top = 8.dp),
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
            textAlign = TextAlign.Center,
        )
    }
}

/** Why the account can't be deleted from here, and [wayOut] of it. */
@Composable
private fun Refusal(text: String, wayOut: @Composable ColumnScope.() -> Unit = {}) {
    Section {
        Row(Modifier.padding(16.dp), horizontalArrangement = Arrangement.spacedBy(12.dp), verticalAlignment = Alignment.Top) {
            Icon(
                painterResource(R.drawable.ic_info),
                contentDescription = null,
                modifier = Modifier.size(28.dp),
                tint = MaterialTheme.colorScheme.onSurfaceVariant,
            )
            Text(text, style = MaterialTheme.typography.bodyLarge)
        }
    }
    Column(Modifier.fillMaxWidth().padding(16.dp), content = wayOut)
}

@Composable
private fun DestructiveButton(title: String, onClick: () -> Unit, enabled: Boolean = true, busy: Boolean = false) {
    Button(
        onClick = onClick,
        enabled = enabled,
        modifier = Modifier.fillMaxWidth().heightIn(min = 52.dp),
        colors = ButtonDefaults.buttonColors(
            containerColor = MaterialTheme.colorScheme.error,
            contentColor = MaterialTheme.colorScheme.onError,
        ),
    ) {
        if (busy) {
            CircularProgressIndicator(Modifier.size(20.dp), color = LocalContentColor.current, strokeWidth = 2.dp)
            Spacer(Modifier.size(8.dp))
        }
        Text(title, style = MaterialTheme.typography.titleMedium, textAlign = TextAlign.Center)
    }
}
