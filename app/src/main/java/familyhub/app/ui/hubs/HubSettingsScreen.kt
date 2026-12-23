package familyhub.app.ui.hubs

import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.os.Build
import android.widget.Toast
import androidx.annotation.DrawableRes
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.selection.selectableGroup
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.ListItem
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TopAppBar
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.unit.dp
import familyhub.app.R
import familyhub.app.model.ActiveHub
import familyhub.app.model.AppModel
import familyhub.app.model.SavedHub
import familyhub.app.ui.AdaptiveListItem
import familyhub.app.ui.BarTitle
import familyhub.app.ui.DialogText
import familyhub.app.ui.onboarding.HubRow
import familyhub.app.ui.onboarding.openInBrowser

/**
 * S1 «Hub» (`fh:ios/FamilyHub/UI/Hubs/HubSettingsView.swift`, family-hub v1.11.0): the active hub's name, address and
 * version, its website, and the hubs on this device: switch, remove (S3), add.
 *
 * Android's ways where iOS has its own: Up in the app bar, a copy button (a long press there), a bin on each hub's row
 * (a swipe there) and Material's dialog for the question.
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun HubSettingsScreen(model: AppModel, hub: ActiveHub, back: () -> Unit) {
    // The hub the question is about, by its origin: it stays across a rotation.
    var removing: String? by rememberSaveable { mutableStateOf(null) }
    Scaffold(
        topBar = {
            TopAppBar(
                title = { BarTitle(stringResource(R.string.ios_hub_title)) },
                navigationIcon = {
                    IconButton(onClick = back) {
                        Icon(painterResource(R.drawable.ic_back), contentDescription = stringResource(R.string.ios_back))
                    }
                },
            )
        },
    ) { padding ->
        Column(Modifier.padding(padding).verticalScroll(rememberScrollState())) {
            HubInfo(hub)
            HorizontalDivider(Modifier.padding(vertical = 8.dp))
            SavedHubs(model, hub, remove = { removing = it.origin })
        }
    }
    model.hubs.firstOrNull { it.origin == removing }?.let { saved ->
        RemoveHubDialog(
            origin = saved.origin,
            remove = {
                removing = null
                model.remove(saved)
            },
            cancel = { removing = null },
        )
    }
}

@Composable
private fun HubInfo(hub: ActiveHub) {
    val context = LocalContext.current
    val origin = hub.saved.origin
    Info(stringResource(R.string.ios_hub_name), hub.document?.name)
    Info(stringResource(R.string.ios_hub_address), origin, monospace = true) {
        IconButton(onClick = { copy(context, origin) }) {
            Icon(painterResource(R.drawable.ic_copy), contentDescription = stringResource(R.string.common_copy))
        }
    }
    Info(stringResource(R.string.ios_hub_version), hub.document?.version)
    ActionRow(stringResource(R.string.ios_hub_open_web), R.drawable.ic_globe) { openInBrowser(context, origin) }
}

/** The hubs on this device: a tap switches to one, the bin asks to remove it. */
@Composable
private fun SavedHubs(model: AppModel, hub: ActiveHub, remove: (SavedHub) -> Unit) {
    val hubs = model.hubs
    // The hubs without a session here; none until that is read, so no row says so for a moment by mistake.
    val signedOut by produceState(emptySet<String>(), hubs) {
        value = hubs.filterNot { model.hasSession(it) }.map { it.origin }.toSet()
    }
    Text(
        stringResource(R.string.ios_hub_hubs),
        modifier = Modifier.padding(horizontal = 16.dp, vertical = 8.dp).semantics { heading() },
        style = MaterialTheme.typography.titleSmall,
        color = MaterialTheme.colorScheme.primary,
    )
    Column(Modifier.selectableGroup()) {
        hubs.forEach { saved ->
            val isActive = saved.origin == hub.saved.origin
            Row(verticalAlignment = Alignment.CenterVertically) {
                Row(
                    Modifier
                        .weight(1f)
                        .selectable(selected = isActive, role = Role.RadioButton, onClick = { model.activate(saved) })
                        .padding(start = 4.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    HubRow(
                        name = saved.name,
                        origin = saved.origin,
                        modifier = Modifier.weight(1f),
                        note = if (saved.origin in signedOut) stringResource(R.string.ios_hub_signed_out) else null,
                    )
                    if (isActive) {
                        Icon(
                            painterResource(R.drawable.ic_check),
                            contentDescription = null,
                            tint = MaterialTheme.colorScheme.primary,
                        )
                    }
                }
                IconButton(onClick = { remove(saved) }, modifier = Modifier.padding(horizontal = 4.dp)) {
                    Icon(
                        painterResource(R.drawable.ic_delete),
                        contentDescription = stringResource(R.string.ios_hub_remove),
                        tint = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
            }
        }
    }
    ActionRow(stringResource(R.string.ios_hub_add), R.drawable.ic_add, onClick = model::addHub)
    Text(
        stringResource(R.string.ios_hub_footer),
        modifier = Modifier.padding(horizontal = 16.dp, vertical = 8.dp),
        style = MaterialTheme.typography.bodySmall,
        color = MaterialTheme.colorScheme.onSurfaceVariant,
    )
}

/** A label over its value, «—» until it is known. */
@Composable
private fun Info(label: String, value: String?, monospace: Boolean = false, action: (@Composable () -> Unit)? = null) {
    AdaptiveListItem(
        headlineContent = { Text(label) },
        supportingContent = { Text(value ?: "—", fontFamily = if (monospace) FontFamily.Monospace else null) },
        trailingContent = action,
    )
}

@Composable
private fun ActionRow(title: String, @DrawableRes icon: Int, onClick: () -> Unit) {
    ListItem(
        headlineContent = { Text(title) },
        modifier = Modifier.clickable(role = Role.Button, onClick = onClick),
        leadingContent = { Icon(painterResource(icon), contentDescription = null, tint = MaterialTheme.colorScheme.primary) },
    )
}

/** S3: the question before a hub is removed. */
@Composable
fun RemoveHubDialog(origin: String, remove: () -> Unit, cancel: () -> Unit) {
    AlertDialog(
        onDismissRequest = cancel,
        title = { Text(stringResource(R.string.ios_hub_remove_confirm, origin)) },
        text = { DialogText(stringResource(R.string.ios_hub_remove_text)) },
        confirmButton = {
            TextButton(onClick = remove, colors = ButtonDefaults.textButtonColors(contentColor = MaterialTheme.colorScheme.error)) {
                Text(stringResource(R.string.ios_hub_remove))
            }
        },
        dismissButton = { TextButton(onClick = cancel) { Text(stringResource(R.string.common_cancel)) } },
    )
}

/** Copies the hub's address, which is no secret. Android 13 and later show what was copied themselves. */
private fun copy(context: Context, address: String) {
    context.getSystemService(ClipboardManager::class.java)?.setPrimaryClip(ClipData.newPlainText(null, address)) ?: return
    if (Build.VERSION.SDK_INT < Build.VERSION_CODES.TIRAMISU) {
        Toast.makeText(context, R.string.common_copied, Toast.LENGTH_SHORT).show()
    }
}
