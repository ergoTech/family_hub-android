package familyhub.app.ui.admin

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Button
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.ListItem
import androidx.compose.material3.ListItemDefaults
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Scaffold
import androidx.compose.material3.SnackbarHost
import androidx.compose.material3.SnackbarHostState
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
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import familyhub.app.R
import familyhub.app.model.ActiveHub
import familyhub.app.model.AdminStore
import familyhub.app.model.ModuleAlerts
import familyhub.app.model.quoted
import familyhub.app.model.words
import familyhub.app.model.TunnelModel
import familyhub.app.theme.FamilyHubTheme
import familyhub.app.ui.AppFormat
import familyhub.app.ui.BarTitle
import familyhub.app.ui.NoAccessView
import familyhub.app.ui.family.AppLanguage
import familyhub.app.ui.family.CompactError
import familyhub.app.ui.family.IconTile
import familyhub.app.ui.family.PlaceholderRows
import familyhub.app.ui.family.Section
import familyhub.app.ui.family.TileRow
import familyhub.app.ui.family.Trailing
import familyhub.app.ui.family.color
import familyhub.app.ui.tunnel.TunnelEntryRow
import familyhub.app.ui.warning
import familyhub.hubkit.icons.TileColor
import familyhub.hubkit.icons.TilePalette
import familyhub.hubkit.models.AdminAccount
import familyhub.hubkit.models.AdminModule
import familyhub.hubkit.models.ModuleState
import familyhub.hubkit.models.TunnelScope
import kotlinx.coroutines.launch

/** Where a tap on the Admin tab's root goes (`AdminRoute` and `AdminSheet` of `AdminTab.swift`). */
sealed interface AdminDestination {
    /** A6: an installed module. */
    data class Module(val id: String) : AdminDestination

    /** A5: install a module. */
    data object Install : AdminDestination

    /** A11. */
    data object Alerts : AdminDestination

    /** A12. */
    data object Allowlist : AdminDestination

    /** «Hub tunnel». */
    data object Tunnel : AdminDestination

    /** A13. */
    data object Audit : AdminDestination

    /** A3: a family's sheet. */
    data class Family(val id: String) : AdminDestination

    /** A2. */
    data object CreateFamily : AdminDestination

    /** A4: a module that is not installed, whose data is kept. */
    data class Kept(val id: String) : AdminDestination
}

/**
 * The Admin tab's root (A1, the superadmin only): the store reads the hub once when the root appears, on a pull, and
 * when the hub answers again; the modules and the alerts every minute while the tab is on the front (the shell runs
 * [AdminStore.poll]).
 */
@Composable
fun AdminRoot(
    hub: ActiveHub,
    store: AdminStore,
    goHome: () -> Unit,
    open: (AdminDestination) -> Unit,
    modifier: Modifier = Modifier,
) {
    LaunchedEffect(store, hub.refreshEpoch) { store.loadOnce(hub.refreshEpoch) }
    val tunnel = remember(hub) { TunnelModel.of(hub, TunnelScope.Hub) }
    LaunchedEffect(tunnel, hub.refreshEpoch) { tunnel.loadOnce(hub.refreshEpoch) }
    AdminScreen(store, goHome, open, modifier, tunnel)
}

/** A1 drawn from [store]; [AdminRoot] reads, and a test holds the store in the state it wants. */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun AdminScreen(
    store: AdminStore,
    goHome: () -> Unit,
    open: (AdminDestination) -> Unit,
    modifier: Modifier = Modifier,
    tunnel: TunnelModel? = null,
) {
    val scope = rememberCoroutineScope()
    var pulling by remember { mutableStateOf(false) }
    val snackbar = remember { SnackbarHostState() }
    val haptic = LocalHapticFeedback.current
    // What a page over the root did: a family deleted, kept data erased.
    val flash = store.flash
    val context = LocalContext.current
    val tags = remember { AppLanguage.tags(context) }
    val locale = AppLanguage.resolve(tags, LocalConfiguration.current.locales)
    val flashText = when (flash) {
        is AdminStore.Flash.FamilyDeleted -> stringResource(R.string.admin_family_deleted, quoted(flash.name, locale))
        is AdminStore.Flash.KeptWiped -> stringResource(R.string.admin_kept_wiped, quoted(flash.module, locale))
        AdminStore.Flash.RecoveryRevoked -> stringResource(R.string.recovery_revoked)
        null -> null
    }
    LaunchedEffect(flash) {
        if (flash != null && flashText != null) {
            store.consumeFlash(flash)
            // Each of them took something away: a family, a module's kept data, a recovery link.
            haptic.warning()
            // Not in this effect: consuming the flash changes its key, which would cancel the snackbar at once.
            scope.launch { snackbar.showSnackbar(flashText) }
        }
    }
    Scaffold(
        modifier = modifier,
        snackbarHost = { SnackbarHost(snackbar) },
        topBar = { TopAppBar(title = { BarTitle(stringResource(R.string.tab_admin)) }) },
    ) { padding ->
        // G6: the hub says this person is not its administrator (a role lost while the tab was open).
        if (store.noAccess) {
            NoAccessView(home = goHome, modifier = Modifier.padding(padding))
        } else {
            PullToRefreshBox(
                isRefreshing = pulling,
                onRefresh = {
                    pulling = true
                    scope.launch {
                        try {
                            if (tunnel != null) launch { tunnel.load() }
                            store.refreshAll()
                        } finally {
                            pulling = false
                        }
                    }
                },
                modifier = Modifier.padding(padding).fillMaxSize(),
            ) {
                AdminList(store, tunnel, open)
            }
        }
    }
}

@Composable
private fun AdminList(store: AdminStore, tunnel: TunnelModel?, open: (AdminDestination) -> Unit) {
    val scope = rememberCoroutineScope()
    val context = LocalContext.current
    val tags = remember { AppLanguage.tags(context) }
    val locale = AppLanguage.resolve(tags, LocalConfiguration.current.locales)
    Column(Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(bottom = 16.dp)) {
        FamiliesSection(store, locale, open, retry = { scope.launch { store.refreshAccounts() } })
        ModulesSection(store, open, retry = { scope.launch { store.refreshModules() } })
        KeptSection(store, open)
        SystemSection(store, tunnel, open)
    }
}

// Families

@Composable
private fun FamiliesSection(store: AdminStore, locale: java.util.Locale, open: (AdminDestination) -> Unit, retry: () -> Unit) {
    Section(header = stringResource(R.string.admin_families), footer = stringResource(R.string.admin_families_footer)) {
        val accounts = store.accounts
        val error = store.accountsError
        when {
            accounts != null -> accounts.forEach { account ->
                ListItem(
                    headlineContent = { Text(account.name) },
                    supportingContent = { Text(facts(account, locale)) },
                    modifier = Modifier.clickable(role = Role.Button) { open(AdminDestination.Family(account.id)) },
                    leadingContent = { IconTile(R.drawable.ic_tab_family, TilePalette.color(account.id).color(), size = 40.dp) },
                    trailingContent = { Trailing(null, chevron = true) },
                    colors = ListItemDefaults.colors(containerColor = Color.Transparent),
                )
            }
            error != null -> CompactError(error, retry)
            else -> PlaceholderRows()
        }
        AddRow(stringResource(R.string.admin_family_create)) { open(AdminDestination.CreateFamily) }
    }
}

/** The last row of a section that adds one to it: as «Invite to the family» on the Family tab. */
@Composable
private fun AddRow(title: String, onClick: () -> Unit) = TileRow(
    R.drawable.ic_add, TileColor.Blue.color(), title, titleColor = MaterialTheme.colorScheme.primary, chevron = false, onClick = onClick,
)

/** «n people · n services · since {date}». */
@Composable
private fun facts(account: AdminAccount, locale: java.util.Locale): String = listOf(
    pluralStringResource(R.plurals.admin_family_people, account.members, account.members),
    pluralStringResource(R.plurals.admin_family_services, account.modules, account.modules),
    stringResource(R.string.admin_family_since, AppFormat.day(account.createdAt, locale)),
).joinToString(" · ")

// Modules

@Composable
private fun ModulesSection(store: AdminStore, open: (AdminDestination) -> Unit, retry: () -> Unit) {
    Section(header = stringResource(R.string.admin_modules)) {
        val modules = store.modules
        val error = store.modulesError
        when {
            modules != null && modules.isEmpty() -> EmptyModules { open(AdminDestination.Install) }
            modules != null -> {
                modules.forEach { module ->
                    ModuleRow(module, store.name(module.id), store.alerts(module.id), onClick = { open(AdminDestination.Module(module.id)) })
                }
                AddRow(stringResource(R.string.admin_modules_install)) { open(AdminDestination.Install) }
            }
            error != null -> CompactError(error, retry)
            else -> PlaceholderRows()
        }
    }
}

@Composable
private fun EmptyModules(install: () -> Unit) {
    Column(
        Modifier.fillMaxWidth().padding(24.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        Text(stringResource(R.string.admin_modules_empty_title), style = MaterialTheme.typography.titleMedium)
        Text(
            stringResource(R.string.admin_modules_empty_text),
            color = MaterialTheme.colorScheme.onSurfaceVariant,
            textAlign = TextAlign.Center,
        )
        Button(onClick = install) { Text(stringResource(R.string.admin_modules_install)) }
    }
}

/**
 * A module in the list: tile, name, and under it a dot with the alert words or the state, the version and the number of
 * families that have it on. The module's own icon (the Services tab's tile) joins with that tab: until then the tile is
 * the module's colour from its id.
 */
@Composable
private fun ModuleRow(module: AdminModule, name: String, alerts: ModuleAlerts, onClick: () -> Unit) {
    val alertWords = when {
        alerts.whole != null -> stringResource(R.string.admin_module_down)
        alerts.accounts.isNotEmpty() ->
            pluralStringResource(R.plurals.admin_module_alerts_count, alerts.accounts.size, alerts.accounts.size)
        else -> null
    }
    val enabledIn = if (module.enabledIn == 0) {
        stringResource(R.string.admin_module_enabled_in_zero)
    } else {
        pluralStringResource(R.plurals.admin_module_enabled_in, module.enabledIn, module.enabledIn)
    }
    val subtitle = AppFormat.join(alertWords ?: stringResource(module.state.words), "v${module.version}", enabledIn)
    ListItem(
        headlineContent = { Text(name) },
        supportingContent = { DotSubtitle(if (alertWords == null) stateTone(module) else FamilyHubTheme.colors.danger, subtitle) },
        modifier = Modifier.clickable(role = Role.Button, onClick = onClick),
        leadingContent = { IconTile(R.drawable.ic_tab_module, TilePalette.color(module.id).color(), size = 40.dp) },
        trailingContent = { Trailing(null, chevron = true) },
        colors = ListItemDefaults.colors(containerColor = Color.Transparent),
    )
}

/** The web's tone: deploying warning, running success, stopped gray, failed danger. */
@Composable
private fun stateTone(module: AdminModule): Color = when (module.state) {
    ModuleState.Deploying -> ORANGE
    ModuleState.Running -> GREEN
    ModuleState.Failed -> FamilyHubTheme.colors.danger
    else -> FamilyHubTheme.colors.gray
}

private val ORANGE = Color(0xFFFF9500)
private val GREEN = Color(0xFF34C759)

/** A dot and its words under a row's title (the web's `StatusDot`; the dot is hidden from the screen reader). */
@Composable
private fun DotSubtitle(color: Color, text: String) {
    Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(6.dp)) {
        Row(Modifier.size(8.dp).clip(CircleShape).background(color).clearAndSetSemantics {}) {}
        Text(text)
    }
}

// Not installed, data kept

@Composable
private fun KeptSection(store: AdminStore, open: (AdminDestination) -> Unit) {
    if (store.kept.isEmpty()) return
    Section(header = stringResource(R.string.admin_kept), footer = stringResource(R.string.admin_kept_footer)) {
        store.kept.forEach { kept ->
            ListItem(
                headlineContent = { Text(kept.id, style = MaterialTheme.typography.bodyLarge.copy(fontFamily = FontFamily.Monospace)) },
                supportingContent = {
                    DotSubtitle(ORANGE, pluralStringResource(R.plurals.admin_kept_row, kept.keptIn, kept.keptIn))
                },
                modifier = Modifier.clickable(role = Role.Button) { open(AdminDestination.Kept(kept.id)) },
                leadingContent = { IconTile(R.drawable.ic_tab_module, TilePalette.color(kept.id).color(), size = 40.dp) },
                trailingContent = { Trailing(null, chevron = true) },
                colors = ListItemDefaults.colors(containerColor = Color.Transparent),
            )
        }
    }
}

// System

@Composable
private fun SystemSection(store: AdminStore, tunnel: TunnelModel?, open: (AdminDestination) -> Unit) {
    Section(header = stringResource(R.string.admin_system)) {
        val alertCount = store.alerts?.size ?: 0
        TileRow(
            R.drawable.ic_bell, Color(0xFFFF3B30), stringResource(R.string.alerts_title),
            value = alertCount.takeIf { it > 0 }?.toString(),
        ) { open(AdminDestination.Alerts) }
        TileRow(
            R.drawable.ic_check_circle, TileColor.Green.color(), stringResource(R.string.allowlist_title),
            value = store.allowlist?.patterns?.size?.toString(),
        ) { open(AdminDestination.Allowlist) }
        // Only once the hub answered for it: an older hub has no tunnels, and no row.
        if (tunnel?.state != null) TunnelEntryRow(tunnel, open = { open(AdminDestination.Tunnel) })
        TileRow(R.drawable.ic_history, TileColor.Teal.color(), stringResource(R.string.audit_admin_title)) {
            open(AdminDestination.Audit)
        }
    }
}
