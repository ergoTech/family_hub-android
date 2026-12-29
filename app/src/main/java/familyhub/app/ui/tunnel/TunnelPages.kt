package familyhub.app.ui.tunnel

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.selection.selectableGroup
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Icon
import androidx.compose.material3.ListItem
import androidx.compose.material3.ListItemDefaults
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.RadioButton
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.unit.dp
import familyhub.app.R
import familyhub.app.model.ActiveHub
import familyhub.app.model.TunnelModel
import familyhub.app.model.TunnelQuestion
import familyhub.app.model.TunnelWords
import familyhub.app.model.endedBy
import familyhub.app.model.shownEvents
import familyhub.app.theme.FamilyHubTheme
import familyhub.app.ui.family.CompactError
import familyhub.app.ui.family.PageBack
import familyhub.app.ui.family.PageScaffold
import familyhub.app.ui.family.PlaceholderRows
import familyhub.app.ui.family.Section
import familyhub.app.ui.leftToRight
import familyhub.app.ui.onboarding.QrCamera
import familyhub.hubkit.models.TunnelModule
import familyhub.hubkit.models.TunnelModuleUpdate
import familyhub.hubkit.models.TunnelProfile
import familyhub.hubkit.models.TunnelScope
import familyhub.hubkit.models.TunnelSetting
import familyhub.hubkit.models.TunnelState
import java.time.Instant
import kotlinx.coroutines.launch

// The pages over the tunnel's (`TunnelSheets.swift`, family-hub v1.23.0; sheets on iOS): a module's own settings, the
// profile with its removal, and every event.

/** What every one of these pages does: the reads, the messages, and the state to draw once there is one. */
@Composable
private fun StatePage(
    hub: ActiveHub,
    model: TunnelModel,
    title: String,
    back: () -> Unit,
    modifier: Modifier,
    content: @Composable (TunnelState) -> Unit,
) {
    val scope = rememberCoroutineScope()
    val snackbar = remember { SnackbarHostState() }
    TunnelReads(hub, model)
    PageBack(back)
    PageScaffold(title, back, modifier, snackbar = snackbar, sidePadding = 0.dp) {
        val state = model.state
        val loadError = model.loadError
        when {
            state != null -> content(state)
            loadError != null -> Section { CompactError(loadError, retry = { scope.launch { model.load() } }) }
            else -> Section { PlaceholderRows() }
        }
    }
    TunnelMessages(model, snackbar)
}

// A module's own settings

/**
 * «If the tunnel drops» as three choices, each with a line saying what it does, then the module's home network, off by
 * default: on asks for the step-up, off closes at once. A choice that would end the module's sessions asks first; the
 * home network ends none.
 */
@Composable
fun TunnelModuleScreen(hub: ActiveHub, scope: TunnelScope, id: String, back: () -> Unit, modifier: Modifier = Modifier) {
    val model = remember(hub, scope) { TunnelModel.of(hub, scope) }
    val words = rememberTunnelWords()
    val state = model.state
    val row = state?.modules?.firstOrNull { it.id == id }
    // The module went, or the tunnel did: nothing to set here.
    LaunchedEffect(state != null && row == null) { if (state != null && row == null) back() }
    val title = row?.let { stringResource(R.string.tunnel_override_title, words.name(it)) }.orEmpty()
    StatePage(hub, model, title, back, modifier) { read ->
        read.modules.firstOrNull { it.id == id }?.let { ModuleSettings(words, model, it) }
    }
}

/** A choice of the module's own kill switch: [value] null is the default. */
private class Override(val id: String, val value: Boolean?, val title: Int, val text: Int)

private fun overrides(row: TunnelModule) = listOf(
    Override(
        "default", null,
        if (row.defaultKillSwitch.value) R.string.tunnel_override_default_block else R.string.tunnel_override_default_direct,
        if (row.defaultKillSwitch.source == TunnelSetting.Source.Module) {
            R.string.tunnel_override_source_module
        } else {
            R.string.tunnel_override_source_tunnel
        },
    ),
    Override("block", true, R.string.tunnel_override_block, R.string.tunnel_override_block_text),
    Override("direct", false, R.string.tunnel_override_direct, R.string.tunnel_override_direct_text),
)

@Composable
private fun ModuleSettings(words: TunnelWords, model: TunnelModel, row: TunnelModule) {
    val saving = row.id in model.saving
    // The choice the question is about, by its id.
    var asking by rememberSaveable { mutableStateOf<String?>(null) }
    val options = overrides(row)
    val send = { value: Boolean? -> model.setModule(row, TunnelModuleUpdate(row.on, value, row.lan)) }
    Section(header = stringResource(R.string.tunnel_override_drops), footer = stringResource(R.string.tunnel_override_footer)) {
        Column(Modifier.selectableGroup()) {
            options.forEach { option ->
                val selected = row.killSwitch == option.value
                ListItem(
                    headlineContent = { Text(stringResource(option.title)) },
                    supportingContent = { Text(stringResource(option.text)) },
                    modifier = Modifier
                        .testTag("tunnel.override.${option.id}")
                        .selectable(selected = selected, enabled = !saving, role = Role.RadioButton) {
                            when {
                                selected -> Unit
                                row.endedBy(TunnelModuleUpdate(row.on, option.value, row.lan)).isEmpty() -> send(option.value)
                                else -> asking = option.id
                            }
                        },
                    leadingContent = { RadioButton(selected = selected, onClick = null, enabled = !saving) },
                    colors = ListItemDefaults.colors(containerColor = Color.Transparent),
                )
            }
        }
    }
    Section {
        TunnelSwitchRow(
            title = stringResource(R.string.tunnel_lan),
            text = stringResource(R.string.tunnel_lan_text, words.name(row)),
            checked = row.lan,
            saving = saving,
            modifier = Modifier.testTag("tunnel.override.lan"),
        ) { on -> model.setModule(row, TunnelModuleUpdate(row.on, row.killSwitch, on)) }
    }
    options.firstOrNull { it.id == asking }?.let { option ->
        if (row.sessions.isEmpty()) return NothingToEnd { asking = null }
        EndSessionsDialog(
            words.endSessions(row.sessions),
            confirm = {
                asking = null
                send(option.value)
            },
            cancel = { asking = null },
        )
    }
}

// The profile and its removal

/**
 * The profile's facts (the hub gives no key back, only the router's fingerprint), its notes, «Replace profile» and
 * «Remove tunnel», which names the sessions it ends. [close] leaves the page once the tunnel is removed or a file chosen.
 */
@Composable
fun TunnelProfileScreen(
    hub: ActiveHub,
    scope: TunnelScope,
    camera: QrCamera,
    openScan: () -> Unit,
    close: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val model = remember(hub, scope) { TunnelModel.of(hub, scope) }
    TunnelProfileContent(hub, model, camera, openScan, close, rememberTunnelNow(), modifier)
}

@Composable
internal fun TunnelProfileContent(
    hub: ActiveHub,
    model: TunnelModel,
    camera: QrCamera,
    openScan: () -> Unit,
    close: () -> Unit,
    now: Instant,
    modifier: Modifier = Modifier,
) {
    val words = rememberTunnelWords()
    val state = model.state
    val gone = state != null && state.profile == null
    LaunchedEffect(gone) { if (gone) close() }
    val upload = rememberTunnelUpload(model, camera, openScan, chosen = close)
    var removing by rememberSaveable { mutableStateOf(false) }
    StatePage(hub, model, stringResource(R.string.tunnel_profile_title), close, modifier) { read ->
        val profile = read.profile ?: return@StatePage
        Section { Facts(words, profile, now) }
        val notes = profile.warnings.mapNotNull { words.warning(it.code) }
        if (notes.isNotEmpty()) {
            Section(header = stringResource(R.string.tunnel_profile_notes)) { notes.forEach { Note(it) } }
        }
        Section(footer = stringResource(R.string.tunnel_replace_footnote)) { TunnelReplaceRow(model.uploading, upload) }
        Section {
            ListItem(
                headlineContent = { Text(stringResource(R.string.tunnel_remove), color = FamilyHubTheme.colors.dangerText) },
                modifier = Modifier.testTag("tunnel.remove").clickable(enabled = !model.removing, role = Role.Button) { removing = true },
                leadingContent = {
                    Box(Modifier.size(32.dp), contentAlignment = Alignment.Center) {
                        if (model.removing) {
                            CircularProgressIndicator(Modifier.size(20.dp), strokeWidth = 2.dp)
                        } else {
                            Icon(painterResource(R.drawable.ic_delete), contentDescription = null, tint = FamilyHubTheme.colors.dangerText)
                        }
                    }
                },
                colors = ListItemDefaults.colors(containerColor = Color.Transparent),
            )
        }
        if (removing) {
            TunnelQuestionDialog(
                TunnelQuestion(stringResource(R.string.tunnel_remove_title), words.removeText(read)),
                action = stringResource(R.string.tunnel_remove_button),
                confirm = {
                    removing = false
                    model.remove()
                },
                cancel = { removing = false },
            )
        }
    }
}

@Composable
private fun Facts(words: TunnelWords, profile: TunnelProfile, now: Instant) {
    Fact(stringResource(R.string.tunnel_fact_router), profile.endpoint, machine = true)
    Fact(stringResource(R.string.tunnel_fact_address), profile.shortAddress, machine = true)
    if (profile.peerFingerprint.isNotEmpty()) Fact(stringResource(R.string.tunnel_fact_key), profile.peerFingerprint, machine = true)
    Fact(
        stringResource(R.string.tunnel_fact_psk),
        stringResource(if (profile.presharedKey) R.string.tunnel_fact_yes else R.string.tunnel_fact_no),
    )
    profile.uploadedAt?.let { Fact(stringResource(R.string.tunnel_fact_uploaded), words.eventTime(it, now)) }
}

/** A fact: its name and the value under it, so a long router name is read whole. */
@Composable
private fun Fact(label: String, value: String, machine: Boolean = false) {
    ListItem(
        headlineContent = { Text(label) },
        supportingContent = {
            if (machine) {
                Text(value, style = MaterialTheme.typography.bodyMedium.leftToRight(), fontFamily = FontFamily.Monospace)
            } else {
                Text(value)
            }
        },
        modifier = Modifier.semantics(mergeDescendants = true) {},
        colors = ListItemDefaults.colors(containerColor = Color.Transparent),
    )
}

@Composable
private fun Note(text: String) {
    ListItem(
        headlineContent = { Text(text, style = MaterialTheme.typography.bodyMedium) },
        leadingContent = {
            Box(Modifier.size(32.dp), contentAlignment = Alignment.Center) {
                Icon(painterResource(R.drawable.ic_warning), contentDescription = null, tint = FamilyHubTheme.colors.warningText)
            }
        },
        colors = ListItemDefaults.colors(containerColor = Color.Transparent),
    )
}

// Every event

@Composable
fun TunnelEventsScreen(hub: ActiveHub, scope: TunnelScope, back: () -> Unit, modifier: Modifier = Modifier) {
    TunnelEventsContent(hub, remember(hub, scope) { TunnelModel.of(hub, scope) }, back, rememberTunnelNow(), modifier)
}

@Composable
internal fun TunnelEventsContent(hub: ActiveHub, model: TunnelModel, back: () -> Unit, now: Instant, modifier: Modifier = Modifier) {
    val words = rememberTunnelWords()
    StatePage(hub, model, stringResource(R.string.tunnel_events_title), back, modifier) { state ->
        Section { state.shownEvents.forEach { TunnelEventRow(words, it, now) } }
    }
}
