package familyhub.app.ui.family

import android.content.ActivityNotFoundException
import android.content.Context
import android.content.Intent
import android.os.Build
import android.provider.Settings
import androidx.annotation.StringRes
import androidx.compose.foundation.clickable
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
import androidx.compose.material3.SnackbarHost
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TopAppBar
import androidx.compose.material3.pulltorefresh.PullToRefreshBox
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.buildAnnotatedString
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.withStyle
import androidx.compose.ui.unit.dp
import androidx.core.net.toUri
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.LifecycleEventEffect
import familyhub.app.R
import familyhub.app.model.ActiveHub
import familyhub.app.model.NotifySettingsModel
import familyhub.app.theme.FamilyHubTheme
import familyhub.app.ui.AppFormat
import familyhub.app.ui.BarTitle
import familyhub.hubkit.models.NotifyModule
import familyhub.hubkit.models.PushDevice
import familyhub.hubkit.push.NotifyKind
import java.time.Instant
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.launch

/** The key under which this page's model survives a rotation ([ActiveHub.kept]). */
const val NOTIFY_PAGE_KEY = "notify"

/**
 * Family → «Notifications and calls» (`fh:ios/FamilyHub/UI/Family/NotifySettingsView.swift`, family-hub v1.23.0): what
 * the system keeps from this phone, with a row to its settings; the switches of the services that notify; «My devices»
 * with ring, remove and the tests; and this phone's confirmation keys. Where the phone can get nothing from the hub, the
 * page says why.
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
    val snackbar = remember { SnackbarHostState() }
    var removing by rememberSaveable { mutableStateOf<String?>(null) }
    // The person may be just back from the system's settings.
    LifecycleEventEffect(Lifecycle.Event.ON_RESUME) { model.readSystem() }
    val flash = model.flash?.let { stringResource(it) }
    LaunchedEffect(flash) {
        if (flash != null) {
            model.consumeFlash()
            // Not in this effect: consuming the flash changes its key, which would cancel the snackbar at once.
            scope.launch { snackbar.showSnackbar(flash) }
        }
    }
    PageBack(back)
    Scaffold(
        modifier = modifier,
        snackbarHost = { SnackbarHost(snackbar) },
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
                        SystemRows(model)
                        CannotReach(model)
                        Services(model, settings.modules, scope)
                        Devices(model, scope, remove = { removing = it.id })
                        model.confirmKeys?.let { ConfirmKeysSection(it) }
                    }
                    loadError != null -> Section { CompactError(loadError, retry = { scope.launch { model.load() } }) }
                    else -> Section { PlaceholderRows() }
                }
            }
        }
    }
    model.devices.firstOrNull { it.id == removing }?.let { device ->
        DangerDialog(
            title = stringResource(R.string.push_device_remove_confirm),
            text = stringResource(R.string.push_device_remove_text),
            action = stringResource(R.string.push_device_remove),
            onConfirm = {
                removing = null
                model.remove(device)
            },
            cancel = { removing = null },
        )
    }
    model.error?.let { ErrorDialog(it, dismiss = model::dismissError) }
}

/** The system keeps notifications, or the screen of a call, from this phone: each row opens where that is changed. */
@Composable
private fun SystemRows(model: NotifySettingsModel) {
    val context = LocalContext.current
    if (model.systemOff) {
        Section(footer = stringResource(systemOffFooter(Build.VERSION.SDK_INT))) {
            TileRow(
                title = stringResource(R.string.push_system_off),
                icon = R.drawable.ic_bell,
                color = Color(0xFFFF3B30),
                onClick = {
                    context.openSettings(
                        Intent(Settings.ACTION_APP_NOTIFICATION_SETTINGS)
                            .putExtra(Settings.EXTRA_APP_PACKAGE, context.packageName),
                    )
                },
            )
        }
    }
    if (model.fullScreenOff && Build.VERSION.SDK_INT >= Build.VERSION_CODES.UPSIDE_DOWN_CAKE) {
        Section(footer = stringResource(R.string.android_notify_fullscreen_off_footer)) {
            TileRow(
                title = stringResource(R.string.android_notify_fullscreen_off),
                icon = R.drawable.ic_call,
                color = Color(0xFFFF9500),
                onClick = {
                    context.openSettings(
                        Intent(
                            Settings.ACTION_MANAGE_APP_USE_FULL_SCREEN_INTENT,
                            "package:${context.packageName}".toUri(),
                        ),
                    )
                },
            )
        }
    }
}

/**
 * What the «Notifications are off» row says about calls. Below Android 14 it must not promise them: on API 30 nothing
 * rang with notifications off; API 31 to 33 were not checked and count as silent.
 */
@StringRes
internal fun systemOffFooter(sdk: Int): Int = if (sdk >= Build.VERSION_CODES.UPSIDE_DOWN_CAKE) {
    R.string.push_system_off_footer
} else {
    R.string.android_notify_system_off_no_calls
}

/** A system settings page; the app's own page there where the phone's maker left that one out. */
private fun Context.openSettings(page: Intent) {
    try {
        startActivity(page)
    } catch (_: ActivityNotFoundException) {
        startActivity(Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS, "package:$packageName".toUri()))
    }
}

/** Why this phone gets nothing from this hub, said plainly. */
@Composable
private fun CannotReach(model: NotifySettingsModel) {
    if (model.phoneGetsPushes) return
    val words = when (model.reach) {
        NotifySettingsModel.Reach.HubCannot -> R.string.android_notify_hub_no_android
        NotifySettingsModel.Reach.PhoneCannot -> R.string.android_notify_phone_no_push
        NotifySettingsModel.Reach.Yes, null -> return
    }
    Section {
        Text(stringResource(words), modifier = Modifier.padding(16.dp), style = MaterialTheme.typography.bodyMedium)
    }
}

/** «My devices»: this phone first, each with its «ring», its tests and «Remove». */
@Composable
private fun Devices(model: NotifySettingsModel, scope: CoroutineScope, remove: (PushDevice) -> Unit) {
    val devices = model.devices
    val header = stringResource(R.string.push_devices)
    if (model.offersThisPhone) {
        Section(header = header, footer = stringResource(R.string.push_thisphone_off)) {
            ButtonRow(
                stringResource(R.string.push_thisphone_on),
                busy = model.running == NotifySettingsModel.THIS_PHONE,
                icon = R.drawable.ic_bell,
            ) {
                model.turnOnThisPhone()
            }
        }
    } else if (devices.isEmpty()) {
        Section(header = header) {
            Text(
                stringResource(R.string.push_devices_none),
                modifier = Modifier.padding(16.dp),
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
        }
    }
    devices.forEachIndexed { index, device ->
        key(device.id) {
            Section(header = header.takeIf { index == 0 && !model.offersThisPhone }) {
                DeviceRow(model, device)
                if (model.showsRing(device)) {
                    val ring = stringResource(R.string.push_device_ring)
                    SwitchRow(
                        title = ring,
                        hint = null,
                        checked = device.ring,
                        onChange = { on -> scope.launch { model.setRing(device, on) } },
                        description = stringResource(R.string.android_notify_switch_description, device.name, ring),
                    )
                }
                model.testKinds(device).forEach { kind ->
                    val call = kind == NotifyKind.CALL
                    ButtonRow(
                        stringResource(if (call) R.string.push_test_call else R.string.push_test_alert),
                        busy = model.running == model.testKey(device, kind),
                        icon = if (call) R.drawable.ic_call else R.drawable.ic_bell,
                    ) { model.test(device, kind) }
                }
                ListItem(
                    headlineContent = {
                        Text(stringResource(R.string.push_device_remove), color = FamilyHubTheme.colors.dangerText)
                    },
                    modifier = Modifier.fillMaxWidth().clickable(role = Role.Button) { remove(device) },
                    colors = ListItemDefaults.colors(containerColor = Color.Transparent),
                )
            }
        }
    }
}

/** «This device · last active 2 h ago»: the first words in the accent colour. */
@Composable
private fun DeviceRow(model: NotifySettingsModel, device: PushDevice) {
    val locale = LocalConfiguration.current.locales[0]
    val active = device.lastUsedAt?.let {
        stringResource(R.string.push_device_active, AppFormat.relative(it, Instant.now(), locale))
    }
    val mine = if (model.isThisDevice(device)) stringResource(R.string.push_device_this) else null
    val accent = MaterialTheme.colorScheme.primary
    val line = buildAnnotatedString {
        if (mine != null) withStyle(SpanStyle(color = accent, fontWeight = FontWeight.SemiBold)) { append(mine) }
        if (mine != null && active != null) append(" · ")
        if (active != null) append(active)
    }
    ListItem(
        headlineContent = { Text(device.name) },
        supportingContent = if (line.isEmpty()) null else ({ Text(line) }),
        modifier = Modifier.semantics(mergeDescendants = true) {},
        leadingContent = { IconTile(R.drawable.ic_phone, Color(0xFF007AFF)) },
        colors = ListItemDefaults.colors(containerColor = Color.Transparent),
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
