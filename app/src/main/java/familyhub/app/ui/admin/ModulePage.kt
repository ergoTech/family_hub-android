package familyhub.app.ui.admin

import android.widget.Toast
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.ListItem
import androidx.compose.material3.ListItemDefaults
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Scaffold
import androidx.compose.material3.SnackbarHost
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TopAppBar
import androidx.compose.material3.pulltorefresh.PullToRefreshBox
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalResources
import androidx.compose.ui.platform.LocalUriHandler
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import familyhub.app.R
import familyhub.app.model.ActiveHub
import familyhub.app.model.AdminStore
import familyhub.app.model.ModuleAlerts
import familyhub.app.model.ModulePageModel
import familyhub.app.model.ModuleSheet
import familyhub.app.model.RepoInput
import familyhub.app.model.UpdateLook
import familyhub.app.model.quoted
import familyhub.app.model.shortCommit
import familyhub.app.model.words
import familyhub.app.theme.FamilyHubTheme
import familyhub.app.ui.AppFormat
import familyhub.app.ui.BarTitle
import familyhub.app.ui.DialogText
import familyhub.app.ui.ownDirection
import familyhub.app.ui.family.CompactError
import familyhub.app.ui.family.ErrorDialog
import familyhub.app.ui.family.IconTile
import familyhub.app.ui.family.PlaceholderRows
import familyhub.app.ui.family.Section
import familyhub.app.ui.family.TileRow
import familyhub.app.ui.family.color
import familyhub.app.ui.services.ModuleTile
import familyhub.app.ui.services.TileSize
import familyhub.hubkit.icons.TileColor
import familyhub.hubkit.models.AdminModule
import familyhub.hubkit.models.ModuleState
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.launch
import java.time.Instant

// A6: one module for the superadmin, with A7 (who can use it), A8 (secrets) and A9 (remove it)
// (`fh:ios/FamilyHub/UI/Admin/AdminModulePage.swift`, family-hub v1.16.0). Its web pages (the repository, «What's new»)
// open in the browser, never inside the app.

/** The key under which A6's model survives a rotation ([ActiveHub.kept]). */
fun modulePageKey(id: String): String = "module/$id"

private val PageMaxWidth = 480.dp

/**
 * A6 as a page of the Admin tab.
 *
 * @param update A5 for this module.
 * @param home back to A1: after a removal, or when there is no such module.
 */
@Composable
fun ModulePage(
    hub: ActiveHub,
    store: AdminStore,
    id: String,
    update: () -> Unit,
    home: () -> Unit,
    back: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val model = remember(hub, id) { hub.kept(modulePageKey(id)) { ModulePageModel(id, hub, store) } }
    // The page may be restored before A1 read anything: the snapshot's lists are read again, once for a refresh.
    LaunchedEffect(store, hub.refreshEpoch) { store.loadOnce(hub.refreshEpoch) }
    // Read again after a job, which drops every release check.
    LaunchedEffect(store, id, id in store.releases) { store.loadRelease(id) }
    // Only a module with workers is asked for its sessions; a job that changed it has them read again.
    val module = model.module
    LaunchedEffect(model, hub.refreshEpoch, module?.workers, module?.commit, module?.state) {
        if (module?.workers == true) model.sessions.load()
    }
    val context = LocalContext.current
    val resources = LocalResources.current
    val removed = model.removed
    LaunchedEffect(removed) {
        if (removed != null) {
            val words = resources.getString(R.string.module_removed, quoted(removed.displayName(hub.language()), hub.locale))
            Toast.makeText(context, words, Toast.LENGTH_LONG).show()
            home()
        }
    }
    ModuleContent(hub, store, model, update, home, back, modifier)
}

/** A6 drawn from [model]; a test or a preview holds the store and the model in the state it wants. */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun ModuleContent(
    hub: ActiveHub,
    store: AdminStore,
    model: ModulePageModel,
    update: () -> Unit,
    home: () -> Unit,
    back: () -> Unit,
    modifier: Modifier = Modifier,
    now: Instant = Instant.now(),
) {
    val module = model.module
    val snackbar = remember { SnackbarHostState() }
    val resources = LocalResources.current
    val flash = model.flash
    LaunchedEffect(flash) {
        if (flash != null) {
            snackbar.showSnackbar(resources.getString(flash))
            model.flash = null
        }
    }
    val scope = rememberCoroutineScope()
    var pulling by remember { mutableStateOf(false) }
    Scaffold(
        modifier = modifier,
        snackbarHost = { SnackbarHost(snackbar) },
        topBar = {
            TopAppBar(
                title = { BarTitle(module?.displayName(hub.language()).orEmpty()) },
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
                        store.refreshModules()
                        store.refreshAlerts()
                        refreshQuietly(store, model.id)
                        if (model.module?.workers == true) model.sessions.load()
                    } finally {
                        pulling = false
                    }
                }
            },
            modifier = Modifier.padding(padding).fillMaxSize(),
        ) {
            Box(Modifier.fillMaxSize(), contentAlignment = Alignment.TopCenter) {
                Column(
                    Modifier.widthIn(max = PageMaxWidth).fillMaxWidth().verticalScroll(rememberScrollState()).padding(bottom = 24.dp),
                ) {
                    val error = store.modulesError
                    when {
                        module != null -> Module(hub, store, model, module, update, now)
                        store.modules == null && error != null ->
                            CompactError(error, retry = { scope.launch { store.refreshModules() } })
                        store.modules == null -> PlaceholderRows()
                        // A removal takes the module away a moment before the page leaves.
                        model.removed == null && model.job == null && !model.busy -> NotFound(home)
                    }
                }
            }
            if (model.busy) LinearProgressIndicator(Modifier.fillMaxWidth())
        }
    }
    model.confirming?.let { action -> module?.let { Confirm(hub, model, it, action) } }
    if (module != null) {
        when (model.sheet) {
            ModuleSheet.Visibility -> VisibilitySheet(hub, store, model)
            ModuleSheet.Secrets -> SecretsSheet(hub, model, module)
            ModuleSheet.Remove -> RemoveSheet(hub, model, module)
            null -> Unit
        }
    }
    if (module?.workers == true) WorkersDialogs(hub, model.sessions)
    model.job?.let { run ->
        JobSheet(
            hub, store, run.job, run.module.displayName(hub.language()),
            close = { model.job = null },
            onSucceeded = { model.removed(run.module) },
        )
    }
    model.error?.let { ErrorDialog(it, dismiss = { model.error = null }) }
}

/** A release check for a pull: one the deployer cannot give leaves what was read. */
private suspend fun refreshQuietly(store: AdminStore, id: String) {
    try {
        store.refreshRelease(id)
    } catch (e: CancellationException) {
        throw e
    } catch (_: Exception) {
    }
}

@Composable
private fun Module(
    hub: ActiveHub,
    store: AdminStore,
    model: ModulePageModel,
    module: AdminModule,
    update: () -> Unit,
    now: Instant,
) {
    Header(hub, module)
    if (module.state == ModuleState.Failed) FailedCard(hub, model, module)
    Alerts(hub, store.alerts(module.id))
    Source(hub, module, now)
    Access(model, module)
    if (module.workers) WorkersSection(model.sessions, now)
    Manage(hub, store, model, module, update)
    Section(footer = stringResource(R.string.module_remove_footer)) {
        TileRow(
            R.drawable.ic_delete, FamilyHubTheme.colors.danger,
            stringResource(R.string.module_remove, module.displayName(hub.language())),
            titleColor = MaterialTheme.colorScheme.error, chevron = false,
        ) { if (!model.busy) model.openRemove() }
    }
}

@Composable
private fun Header(hub: ActiveHub, module: AdminModule) {
    Column(
        Modifier.fillMaxWidth().padding(horizontal = 24.dp, vertical = 16.dp).semantics(mergeDescendants = true) {},
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        ModuleTile(hub, module.id, size = TileSize.Header)
        Text(module.displayName(hub.language()), style = MaterialTheme.typography.headlineSmall.ownDirection(), textAlign = TextAlign.Center)
        StateCapsule(module.state)
        Text(
            AppFormat.join(
                stringResource(R.string.module_version, module.version),
                stringResource(R.string.module_since, AppFormat.day(module.deployedAt, hub.locale)),
            ),
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
            textAlign = TextAlign.Center,
        )
    }
}

@Composable
private fun StateCapsule(state: ModuleState) {
    val colors = FamilyHubTheme.colors
    val dot = when (state) {
        ModuleState.Deploying -> colors.warningText
        ModuleState.Running -> colors.successText
        ModuleState.Failed -> colors.danger
        ModuleState.Stopped, is ModuleState.Other -> colors.gray
    }
    Row(
        Modifier.clip(CircleShape).background(colors.surface3).padding(horizontal = 10.dp, vertical = 4.dp),
        horizontalArrangement = Arrangement.spacedBy(6.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Box(Modifier.size(8.dp).clip(CircleShape).background(dot))
        Text(stringResource(state.words), style = MaterialTheme.typography.labelMedium)
    }
}

@Composable
private fun FailedCard(hub: ActiveHub, model: ModulePageModel, module: AdminModule) {
    Section {
        Row(Modifier.padding(16.dp), horizontalArrangement = Arrangement.spacedBy(12.dp)) {
            Icon(painterResource(R.drawable.ic_warning), contentDescription = null, tint = FamilyHubTheme.colors.danger)
            Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                Text(
                    stringResource(R.string.module_failed_title, quoted(module.displayName(hub.language()), hub.locale)),
                    style = MaterialTheme.typography.titleMedium,
                )
                Text(
                    stringResource(R.string.module_failed_text),
                    style = MaterialTheme.typography.bodyMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
                FilledTonalButton(onClick = { model.confirming = AdminStore.Action.Start }, enabled = !model.busy) {
                    Text(stringResource(R.string.module_start))
                }
            }
        }
    }
}

@Composable
private fun Alerts(hub: ActiveHub, alerts: ModuleAlerts) {
    if (alerts.isEmpty) return
    Section(header = stringResource(R.string.module_alerts), footer = stringResource(R.string.alerts_footer)) {
        alerts.whole?.let { AlertRow(hub, stringResource(R.string.module_alerts_down), it.since) }
        alerts.accounts.forEach { AlertRow(hub, it.account.orEmpty(), it.since, mono = true) }
    }
}

@Composable
private fun AlertRow(hub: ActiveHub, title: String, since: Instant, mono: Boolean = false) {
    ListItem(
        headlineContent = { Text(title, fontFamily = if (mono) FontFamily.Monospace else null) },
        supportingContent = { Text(stringResource(R.string.alerts_since, AppFormat.dateTime(since, hub.locale))) },
        modifier = Modifier.semantics(mergeDescendants = true) {},
        leadingContent = { IconTile(R.drawable.ic_warning, FamilyHubTheme.colors.danger) },
        colors = ListItemDefaults.colors(containerColor = Color.Transparent),
    )
}

@Composable
private fun Source(hub: ActiveHub, module: AdminModule, now: Instant) {
    val open = rememberOpenLink()
    Section(header = stringResource(R.string.module_source)) {
        val url = RepoInput.githubUrl(module.repo)
        ListItem(
            overlineContent = { Text(stringResource(R.string.module_repo)) },
            headlineContent = {
                Text(
                    module.repo,
                    fontFamily = FontFamily.Monospace,
                    color = if (url != null) MaterialTheme.colorScheme.primary else Color.Unspecified,
                )
            },
            trailingContent = url?.let {
                { Icon(painterResource(R.drawable.ic_open_in_new), contentDescription = null) }
            },
            modifier = if (url != null) {
                Modifier.clickable(role = Role.Button) { open(url) }
            } else {
                Modifier.semantics(mergeDescendants = true) {}
            },
            colors = ListItemDefaults.colors(containerColor = Color.Transparent),
        )
        if (module.path.isNotEmpty()) Fact(stringResource(R.string.module_path), module.path, mono = true)
        Fact(stringResource(R.string.module_commit), shortCommit(module.commit), mono = true)
        Fact(stringResource(R.string.module_deployed), AppFormat.relative(module.deployedAt, now, hub.locale))
    }
}

/** Opens a web page in the browser; says so when the device has none. */
@Composable
private fun rememberOpenLink(): (String) -> Unit {
    val uris = LocalUriHandler.current
    val context = LocalContext.current
    return { url ->
        try {
            uris.openUri(url)
        } catch (_: IllegalArgumentException) {
            Toast.makeText(context, R.string.android_no_browser, Toast.LENGTH_LONG).show()
        }
    }
}

@Composable
private fun Fact(title: String, value: String, mono: Boolean = false) {
    ListItem(
        overlineContent = { Text(title) },
        headlineContent = { Text(value, fontFamily = if (mono) FontFamily.Monospace else null) },
        modifier = Modifier.semantics(mergeDescendants = true) {},
        colors = ListItemDefaults.colors(containerColor = Color.Transparent),
    )
}

@Composable
private fun Access(model: ModulePageModel, module: AdminModule) {
    val visibility = module.visibility
    val who = when {
        visibility.all -> stringResource(R.string.module_visibility_all)
        visibility.accounts.isEmpty() -> stringResource(R.string.module_visibility_some_zero)
        else -> pluralStringResource(R.plurals.module_visibility_some, visibility.accounts.size, visibility.accounts.size)
    }
    Section(header = stringResource(R.string.module_access)) {
        TileRow(R.drawable.ic_visibility, TileColor.Indigo.color(), stringResource(R.string.module_visibility), value = who) {
            if (!model.busy) model.openVisibility()
        }
        Fact(stringResource(R.string.module_enabled_in), module.enabledIn.toString())
    }
}

@Composable
private fun Manage(hub: ActiveHub, store: AdminStore, model: ModulePageModel, module: AdminModule, update: () -> Unit) {
    fun confirm(action: AdminStore.Action) {
        if (!model.busy) model.confirming = action
    }
    Section(header = stringResource(R.string.module_manage)) {
        UpdateRows(hub, store, model, module, update)
        TileRow(R.drawable.ic_key, TileColor.Orange.color(), stringResource(R.string.module_secrets)) {
            if (!model.busy) model.openSecrets()
        }
        if (module.state.isRunning) {
            TileRow(R.drawable.ic_stop, TileColor.Gray.color(), stringResource(R.string.module_stop), chevron = false) {
                confirm(AdminStore.Action.Stop)
            }
        } else {
            TileRow(R.drawable.ic_play, TileColor.Green.color(), stringResource(R.string.module_start), chevron = false) {
                confirm(AdminStore.Action.Start)
            }
        }
        TileRow(R.drawable.ic_history, TileColor.Purple.color(), stringResource(R.string.module_rollback), chevron = false) {
            confirm(AdminStore.Action.Rollback)
        }
    }
}

/**
 * «Update: v1.0.0 → v1.1.0» with «What's new», or that the latest version runs with «Check again», or the plain
 * «Update» while the deployer is asked and when it cannot tell.
 */
@Composable
private fun UpdateRows(hub: ActiveHub, store: AdminStore, model: ModulePageModel, module: AdminModule, update: () -> Unit) {
    val open = rememberOpenLink()
    val blue = TileColor.Blue.color()
    val deploy = { if (!model.busy) update() }
    when (val look = UpdateLook.of(store.releases[module.id])) {
        is UpdateLook.Update -> {
            TileRow(R.drawable.ic_upload, blue, stringResource(R.string.module_update_to, look.from, look.to), onClick = deploy)
            look.url?.let { url ->
                TileRow(R.drawable.ic_open_in_new, blue, stringResource(R.string.module_update_news), chevron = false) {
                    open(url)
                }
            }
        }
        is UpdateLook.Latest -> {
            ListItem(
                headlineContent = {
                    Text(
                        look.tag?.let { stringResource(R.string.module_update_latest, it) }
                            ?: stringResource(R.string.module_update_latest_commit, look.commit),
                    )
                },
                supportingContent = {
                    TextButton(onClick = { hub.launch { model.checkAgain() } }, enabled = !model.checking) {
                        if (model.checking) {
                            CircularProgressIndicator(Modifier.size(18.dp), strokeWidth = 2.dp)
                        } else {
                            Text(stringResource(R.string.module_update_check))
                        }
                    }
                },
                leadingContent = { IconTile(R.drawable.ic_check_circle, TileColor.Green.color()) },
                colors = ListItemDefaults.colors(containerColor = Color.Transparent),
            )
        }
        UpdateLook.Plain -> ListItem(
            headlineContent = { Text(stringResource(R.string.module_update)) },
            modifier = Modifier.clickable(role = Role.Button, onClick = deploy),
            leadingContent = { IconTile(R.drawable.ic_upload, blue) },
            trailingContent = if (store.isReleaseLoading(module.id)) {
                { CircularProgressIndicator(Modifier.size(20.dp), strokeWidth = 2.dp) }
            } else {
                null
            },
            colors = ListItemDefaults.colors(containerColor = Color.Transparent),
        )
    }
}

@Composable
private fun NotFound(home: () -> Unit) {
    Column(
        Modifier.fillMaxWidth().padding(horizontal = 24.dp, vertical = 48.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.spacedBy(16.dp),
    ) {
        Text(
            stringResource(R.string.module_not_found),
            modifier = Modifier.semantics { heading() },
            style = MaterialTheme.typography.titleMedium,
            textAlign = TextAlign.Center,
        )
        Button(onClick = home) { Text(stringResource(R.string.tab_admin)) }
    }
}

/** The «yes» before a start, a stop or a rollback. */
@Composable
private fun Confirm(hub: ActiveHub, model: ModulePageModel, module: AdminModule, action: AdminStore.Action) {
    val name = quoted(module.displayName(hub.language()), hub.locale)
    val (title, text, words) = when (action) {
        AdminStore.Action.Start ->
            Triple(R.string.module_start_confirm, R.string.module_start_text, R.string.module_start)
        AdminStore.Action.Stop -> Triple(R.string.module_stop_confirm, R.string.module_stop_text, R.string.module_stop)
        AdminStore.Action.Rollback ->
            Triple(R.string.module_rollback_confirm, R.string.module_rollback_text, R.string.module_rollback)
    }
    AlertDialog(
        onDismissRequest = { model.confirming = null },
        title = { Text(stringResource(title, name)) },
        text = { DialogText(stringResource(text)) },
        confirmButton = {
            TextButton(
                onClick = {
                    model.confirming = null
                    hub.launch { model.run(action) }
                },
                colors = if (action == AdminStore.Action.Start) {
                    ButtonDefaults.textButtonColors()
                } else {
                    ButtonDefaults.textButtonColors(contentColor = MaterialTheme.colorScheme.error)
                },
            ) { Text(stringResource(words)) }
        },
        dismissButton = {
            TextButton(onClick = { model.confirming = null }) { Text(stringResource(R.string.common_cancel)) }
        },
    )
}
