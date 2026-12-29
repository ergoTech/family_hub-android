package familyhub.app.ui.family

import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.selection.toggleable
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.ListItem
import androidx.compose.material3.ListItemDefaults
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TopAppBar
import androidx.compose.material3.pulltorefresh.PullToRefreshBox
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import familyhub.app.R
import familyhub.app.model.ActiveHub
import familyhub.app.model.NotifySettingsModel
import familyhub.app.ui.BarTitle
import familyhub.hubkit.models.NotifyModule
import familyhub.hubkit.push.NotifyKind
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.launch

/** The key under which this page's model survives a rotation ([ActiveHub.kept]). */
const val NOTIFY_PAGE_KEY = "notify"

/**
 * Family → «Notifications and calls» (`fh:ios/FamilyHub/UI/Family/NotifySettingsView.swift`, family-hub v1.11.0), as
 * far as the Android app has it: a note that notifications and calls come later while the hub cannot push to this phone,
 * this phone's confirmation keys, and the switches of the services that notify. The devices part (this phone, ring,
 * tests) comes with T7.6.
 */
@Composable
fun NotifySettingsScreen(hub: ActiveHub, back: () -> Unit, modifier: Modifier = Modifier) {
    val model = remember(hub) { hub.kept(NOTIFY_PAGE_KEY) { NotifySettingsModel(hub) } }
    // Read once the page opens and again when the hub answers after a problem (`.task` and `onHubRefresh`).
    LaunchedEffect(model, hub.refreshEpoch) { model.load() }
    NotifySettingsContent(model, back, modifier)
}

/** The page drawn from [model]; a test or a preview holds the model in the state it wants. */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun NotifySettingsContent(model: NotifySettingsModel, back: () -> Unit, modifier: Modifier = Modifier) {
    val scope = rememberCoroutineScope()
    var pulling by remember { mutableStateOf(false) }
    PageBack(back)
    Scaffold(
        modifier = modifier,
        topBar = {
            TopAppBar(
                title = { BarTitle(stringResource(R.string.push_title)) },
                navigationIcon = {
                    IconButton(onClick = back) {
                        Icon(painterResource(R.drawable.ic_back), contentDescription = stringResource(R.string.ios_back))
                    }
                },
            )
        },
    ) { padding ->
        PullToRefreshBox(
            isRefreshing = pulling,
            onRefresh = {
                pulling = true
                scope.launch {
                    try {
                        model.load()
                    } finally {
                        pulling = false
                    }
                }
            },
            modifier = Modifier.padding(padding).fillMaxSize(),
        ) {
            Column(Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(bottom = 16.dp)) {
                val settings = model.settings
                val loadError = model.loadError
                when {
                    settings != null && !model.hubSends -> Section {
                        Text(
                            stringResource(R.string.push_hub_off),
                            modifier = Modifier.padding(16.dp),
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                    }
                    settings != null -> {
                        if (!model.phoneGetsPushes) Section { LaterNote() }
                        model.confirmKeys?.let { ConfirmKeysSection(it) }
                        Services(model, settings.modules, scope)
                    }
                    loadError != null -> Section { CompactError(loadError, retry = { scope.launch { model.load() } }) }
                    else -> Section { PlaceholderRows() }
                }
            }
        }
    }
    model.error?.let { ErrorDialog(it, dismiss = model::dismissError) }
}

/** What this phone cannot get from this hub, said plainly. */
@Composable
private fun LaterNote() {
    Text(
        stringResource(R.string.android_notify_later),
        modifier = Modifier.padding(16.dp),
        style = MaterialTheme.typography.bodyMedium,
    )
}

@Composable
private fun Services(model: NotifySettingsModel, modules: List<NotifyModule>, scope: CoroutineScope) {
    if (modules.isEmpty()) {
        Section(header = stringResource(R.string.push_services)) {
            Text(
                stringResource(R.string.push_services_none),
                modifier = Modifier.padding(16.dp),
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
        }
        return
    }
    modules.forEachIndexed { index, module ->
        Section(
            header = if (index == 0) stringResource(R.string.push_services) else null,
            footer = if (index == modules.lastIndex) stringResource(R.string.push_services_footer) else null,
        ) {
            val name = model.name(module)
            ModuleTitle(name)
            val kinds = listOf(
                NotifyKind.ALERT to R.string.push_alerts,
                NotifyKind.CALL to R.string.push_calls,
                NotifyKind.CONFIRM to R.string.push_confirms,
            )
            kinds.filter { (kind, _) -> module.declares(kind) }.forEach { (kind, label) ->
                val hint = if (kind == NotifyKind.CONFIRM) stringResource(R.string.push_confirms_hint) else null
                // The words a screen reader says: the service, the kind, and the hint (a description replaces the texts).
                val named = stringResource(R.string.android_notify_switch_description, name, stringResource(label))
                SwitchRow(
                    title = stringResource(label),
                    hint = hint,
                    checked = module.isOn(kind),
                    onChange = { on -> scope.launch { model.set(module, kind, on) } },
                    description = if (hint == null) named else "$named $hint",
                )
            }
        }
    }
}

@Composable
private fun ModuleTitle(name: String) {
    ListItem(
        headlineContent = { Text(name, style = MaterialTheme.typography.titleMedium) },
        modifier = Modifier.semantics { heading() },
        leadingContent = { IconTile(R.drawable.ic_bell, Color(0xFFFF3B30)) },
        colors = ListItemDefaults.colors(containerColor = Color.Transparent),
    )
}

/** A row with a switch; the whole row toggles, and the switch carries the words a screen reader says. */
@Composable
private fun SwitchRow(title: String, hint: String?, checked: Boolean, onChange: (Boolean) -> Unit, description: String) {
    ListItem(
        headlineContent = { Text(title) },
        supportingContent = hint?.let { { Text(it) } },
        modifier = Modifier
            .fillMaxWidth()
            .toggleable(value = checked, role = Role.Switch, onValueChange = onChange)
            .semantics { contentDescription = description },
        trailingContent = { Switch(checked = checked, onCheckedChange = null) },
        colors = ListItemDefaults.colors(containerColor = Color.Transparent),
    )
}
