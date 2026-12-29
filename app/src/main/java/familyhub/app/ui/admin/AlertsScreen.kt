package familyhub.app.ui.admin

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.selection.toggleable
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.ListItem
import androidx.compose.material3.ListItemDefaults
import androidx.compose.material3.LocalTextStyle
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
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
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.platform.LocalLayoutDirection
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.KeyboardCapitalization
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.unit.dp
import familyhub.app.R
import familyhub.app.model.ActiveHub
import familyhub.app.model.AdminStore
import familyhub.app.model.AlertsModel
import familyhub.app.model.TelegramForm
import familyhub.app.theme.FamilyHubTheme
import familyhub.app.ui.AppFormat
import familyhub.app.ui.BarTitle
import familyhub.app.ui.family.Chevron
import familyhub.app.ui.family.CompactError
import familyhub.app.ui.family.ErrorDialog
import familyhub.app.ui.family.IconTile
import familyhub.app.ui.family.PageBack
import familyhub.app.ui.family.PageScaffold
import familyhub.app.ui.family.PlaceholderRows
import familyhub.app.ui.family.Section
import familyhub.app.ui.family.color
import familyhub.app.ui.leftToRight
import familyhub.app.ui.onboarding.PrimaryButton
import familyhub.app.ui.onboarding.errorText
import familyhub.app.ui.ownDirection
import familyhub.app.ui.services.ModuleTile
import familyhub.app.ui.services.TileSize
import familyhub.app.ui.success
import familyhub.hubkit.client.HubError
import familyhub.hubkit.client.HubErrorCode
import familyhub.hubkit.icons.TileColor
import familyhub.hubkit.models.ModuleAlert
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.launch

/** The keys under which A11's models survive a rotation ([ActiveHub.kept]). */
const val ALERTS_PAGE_KEY = "admin-alerts"
const val TELEGRAM_PAGE_KEY = "admin-telegram"

/**
 * A11 «Alerts»: Telegram, the watched modules and what does not work now (`AlertsView` of
 * `fh:ios/FamilyHub/UI/Admin/AdminSystem.swift`, family-hub v1.16.0). Reads when it opens, on a pull and whenever the
 * hub answers again; the minute's poll of the shell ([AdminStore.poll]) goes on while it is up.
 */
@Composable
fun AlertsScreen(
    hub: ActiveHub,
    store: AdminStore,
    openTelegram: () -> Unit,
    openModule: (String) -> Unit,
    back: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val model = remember(hub) { hub.kept(ALERTS_PAGE_KEY) { AlertsModel(hub) } }
    LaunchedEffect(store, hub.refreshEpoch) { store.readAlertsPage(all = store.modules == null) }
    AlertsContent(hub, store, model, openTelegram, openModule, back, modifier)
}

private suspend fun AdminStore.readAlertsPage(all: Boolean) {
    coroutineScope {
        launch { refreshTelegram() }
        launch { refreshAlerts() }
        if (all) launch { refreshModules() }
    }
}

/** A11 drawn from [store] and [model]; [AlertsScreen] reads, and a test holds them in the state it wants. */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun AlertsContent(
    hub: ActiveHub,
    store: AdminStore,
    model: AlertsModel,
    openTelegram: () -> Unit,
    openModule: (String) -> Unit,
    back: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val scope = rememberCoroutineScope()
    val snackbar = remember { SnackbarHostState() }
    val haptic = LocalHapticFeedback.current
    var pulling by remember { mutableStateOf(false) }
    val flash = model.flash
    val flashText = flash?.let { stringResource(it) }
    LaunchedEffect(flash) {
        if (flashText != null) {
            model.consumeFlash()
            // The settings saved or the test message sent.
            haptic.success()
            // Not in this effect: consuming the flash changes its key, which would cancel the snackbar at once.
            scope.launch { snackbar.showSnackbar(flashText) }
        }
    }
    PageBack(back)
    Scaffold(
        modifier = modifier,
        topBar = {
            TopAppBar(
                title = { BarTitle(stringResource(R.string.alerts_title)) },
                navigationIcon = {
                    IconButton(onClick = back) {
                        Icon(painterResource(R.drawable.ic_back), contentDescription = stringResource(R.string.ios_back))
                    }
                },
            )
        },
        snackbarHost = { SnackbarHost(snackbar) },
    ) { padding ->
        PullToRefreshBox(
            isRefreshing = pulling,
            onRefresh = {
                pulling = true
                scope.launch {
                    try {
                        store.readAlertsPage(all = true)
                    } finally {
                        pulling = false
                    }
                }
            },
            modifier = Modifier.padding(padding).fillMaxSize(),
        ) {
            Column(Modifier.fillMaxSize().verticalScroll(rememberScrollState()).navigationBarsPadding().padding(bottom = 16.dp)) {
                TelegramSection(store, model, openTelegram)
                WatchedSection(hub, store, model, retry = { scope.launch { store.readAlertsPage(all = true) } })
                ActiveSection(hub, store, openModule, retry = { scope.launch { store.refreshAlerts() } })
            }
        }
    }
    model.error?.let { ErrorDialog(it, dismiss = model::dismissError) }
}

@Composable
private fun TelegramSection(store: AdminStore, model: AlertsModel, open: () -> Unit) {
    val telegram = store.telegram
    val ready = telegram != null && telegram.tokenSet && telegram.chatId.isNotEmpty()
    Section(header = stringResource(R.string.telegram_title), footer = stringResource(R.string.alerts_telegram_footer)) {
        ListItem(
            headlineContent = { Text(stringResource(R.string.telegram_title)) },
            // Under the title, not beside it: a chat id is long enough to squeeze the title apart.
            supportingContent = when {
                ready -> {
                    { Text(telegram.chatId, style = LocalTextStyle.current.leftToRight(), fontFamily = FontFamily.Monospace) }
                }
                telegram != null -> {
                    { Text(stringResource(R.string.alerts_telegram_off)) }
                }
                else -> null
            },
            // Not before the settings are read: the form would open without the hub's chat id.
            modifier = Modifier.clickable(enabled = telegram != null, role = Role.Button, onClick = open),
            leadingContent = { IconTile(R.drawable.ic_send, TileColor.Blue.color()) },
            trailingContent = { Chevron() },
            colors = ListItemDefaults.colors(containerColor = Color.Transparent),
        )
        val canSend = ready && !model.sending
        ListItem(
            headlineContent = {
                Text(
                    stringResource(R.string.alerts_telegram_test),
                    color = if (canSend) {
                        MaterialTheme.colorScheme.primary
                    } else {
                        MaterialTheme.colorScheme.onSurface.copy(alpha = DISABLED_ALPHA)
                    },
                )
            },
            modifier = Modifier.clickable(enabled = canSend, role = Role.Button) { model.sendTest(store) },
            // The tile's width, so the words line up with the row above.
            leadingContent = { Box(Modifier.size(32.dp)) },
            trailingContent = if (model.sending) {
                { CircularProgressIndicator(Modifier.size(20.dp), strokeWidth = 2.dp) }
            } else {
                null
            },
            colors = ListItemDefaults.colors(containerColor = Color.Transparent),
        )
    }
}

private const val DISABLED_ALPHA = 0.38f

@Composable
private fun WatchedSection(hub: ActiveHub, store: AdminStore, model: AlertsModel, retry: () -> Unit) {
    Section(header = stringResource(R.string.alerts_watched), footer = stringResource(R.string.alerts_watched_footer)) {
        val telegram = store.telegram
        val modules = store.modules
        val error = store.telegramError ?: store.modulesError
        when {
            telegram != null && modules != null -> {
                val missing = telegram.watched.filter { id -> modules.none { it.id == id } }
                if (modules.isEmpty() && missing.isEmpty()) {
                    Text(
                        stringResource(R.string.admin_modules_empty_title),
                        modifier = Modifier.padding(16.dp),
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
                modules.forEach { module ->
                    WatchRow(hub, store, model, module.id, module.displayName(hub.language()), missing = false, watched = module.id in telegram.watched)
                }
                missing.forEach { id -> WatchRow(hub, store, model, id, id, missing = true, watched = true) }
            }
            error != null -> CompactError(error, retry)
            else -> PlaceholderRows()
        }
    }
}

@Composable
private fun WatchRow(
    hub: ActiveHub,
    store: AdminStore,
    model: AlertsModel,
    id: String,
    name: String,
    missing: Boolean,
    watched: Boolean,
) {
    ListItem(
        headlineContent = { Text(name, style = LocalTextStyle.current.ownDirection()) },
        supportingContent = if (missing) {
            { Text(stringResource(R.string.alerts_watched_missing)) }
        } else {
            null
        },
        modifier = Modifier.toggleable(value = watched, enabled = !model.watching, role = Role.Switch) { model.watch(store, id, it) },
        leadingContent = { ModuleTile(hub, id, size = TileSize.Row) },
        trailingContent = { Switch(checked = watched, onCheckedChange = null) },
        colors = ListItemDefaults.colors(containerColor = Color.Transparent),
    )
}

@Composable
private fun ActiveSection(hub: ActiveHub, store: AdminStore, openModule: (String) -> Unit, retry: () -> Unit) {
    val alerts = store.alerts
    val error = store.alertsError
    Section(
        header = stringResource(R.string.alerts_active),
        footer = if (alerts.isNullOrEmpty()) null else stringResource(R.string.alerts_footer),
    ) {
        when {
            alerts != null && alerts.isEmpty() -> EverythingWorks()
            alerts != null -> alerts.forEach { AlertRow(hub, store.name(it.module), it) { openModule(it.module) } }
            error != null -> CompactError(error, retry)
            else -> PlaceholderRows()
        }
    }
}

@Composable
private fun EverythingWorks() {
    Column(
        Modifier.fillMaxWidth().semantics(mergeDescendants = true) {}.padding(24.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        Icon(
            painterResource(R.drawable.ic_check_circle),
            contentDescription = null,
            modifier = Modifier.size(40.dp),
            tint = TileColor.Green.color(),
        )
        Text(stringResource(R.string.alerts_empty), style = MaterialTheme.typography.titleMedium, textAlign = TextAlign.Center)
        Text(
            stringResource(R.string.alerts_empty_text),
            style = MaterialTheme.typography.bodyMedium,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
            textAlign = TextAlign.Center,
        )
    }
}

/** A module that does not work: for one family (its id) or for everyone. */
@Composable
private fun AlertRow(hub: ActiveHub, name: String, alert: ModuleAlert, open: () -> Unit) {
    val locale = LocalConfiguration.current.locales[0]
    val since = stringResource(R.string.alerts_since, AppFormat.dateTime(alert.since, locale))
    ListItem(
        headlineContent = { Text(name, style = LocalTextStyle.current.ownDirection()) },
        supportingContent = {
            Column {
                Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                    Box(Modifier.size(8.dp).clip(CircleShape).background(FamilyHubTheme.colors.danger).clearAndSetSemantics {})
                    val account = alert.account
                    if (account != null) {
                        Text(account, fontFamily = FontFamily.Monospace)
                    } else {
                        Text(stringResource(R.string.alerts_down))
                    }
                }
                Text(since)
            }
        },
        modifier = Modifier.clickable(role = Role.Button, onClick = open),
        leadingContent = { ModuleTile(hub, alert.module, size = TileSize.Row) },
        trailingContent = { Chevron() },
        colors = ListItemDefaults.colors(containerColor = Color.Transparent),
    )
}

/**
 * The Telegram settings (`TelegramSheet` of `AdminSystem.swift`; a page on Android, as the app's other forms): the chat
 * id and a new bot token. The hub never shows the token it has.
 */
@Composable
fun TelegramScreen(
    hub: ActiveHub,
    store: AdminStore,
    saved: () -> Unit,
    back: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val form = remember(hub) { hub.kept(TELEGRAM_PAGE_KEY) { TelegramForm(hub) } }
    val scope = rememberCoroutineScope()
    // The page may be opened again after the process died: nothing was read yet.
    LaunchedEffect(store, hub.refreshEpoch) { if (store.telegram == null) store.refreshTelegram() }
    LaunchedEffect(form.saved) { if (form.saved) saved() }
    PageBack(back)
    // A chat id and a token read left to right and still line up with the form's labels.
    val start = if (LocalLayoutDirection.current == LayoutDirection.Rtl) TextAlign.Right else TextAlign.Left
    val machineText = MaterialTheme.typography.bodyLarge.copy(fontFamily = FontFamily.Monospace, textAlign = start).leftToRight()
    PageScaffold(
        title = stringResource(R.string.telegram_title),
        back = back,
        modifier = modifier,
        buttons = {
            PrimaryButton(
                title = stringResource(R.string.common_save),
                onClick = { form.save(store) },
                enabled = form.canSave(store),
                busy = form.busy,
            )
        },
    ) {
        Text(stringResource(R.string.telegram_text), style = MaterialTheme.typography.bodyMedium)
        val loadError = store.telegramError
        if (store.telegram == null && loadError != null) {
            CompactError(loadError, retry = { scope.launch { store.refreshTelegram() } })
        }
        OutlinedTextField(
            value = form.chat(store),
            onValueChange = form::typeChat,
            modifier = Modifier.fillMaxWidth(),
            label = { Text(stringResource(R.string.telegram_chat)) },
            placeholder = { Text("-1001234567890", style = LocalTextStyle.current.leftToRight()) },
            singleLine = true,
            textStyle = machineText,
            keyboardOptions = KeyboardOptions(
                capitalization = KeyboardCapitalization.None,
                autoCorrectEnabled = false,
                imeAction = ImeAction.Next,
            ),
        )
        val tokenSet = store.telegram?.tokenSet == true
        OutlinedTextField(
            value = form.token,
            onValueChange = { form.token = it },
            modifier = Modifier.fillMaxWidth(),
            label = { Text(stringResource(R.string.telegram_token)) },
            placeholder = {
                if (tokenSet) {
                    Text(stringResource(R.string.secrets_keep))
                } else {
                    Text("123456:AA…", style = LocalTextStyle.current.leftToRight())
                }
            },
            singleLine = true,
            textStyle = machineText,
            visualTransformation = PasswordVisualTransformation(),
            keyboardOptions = KeyboardOptions(
                capitalization = KeyboardCapitalization.None,
                autoCorrectEnabled = false,
                keyboardType = KeyboardType.Password,
                imeAction = ImeAction.Done,
            ),
            keyboardActions = KeyboardActions(onDone = { form.save(store) }),
        )
        form.error?.let {
            Text(
                errorText((it as? HubError)?.code ?: HubErrorCode.Internal),
                style = MaterialTheme.typography.bodySmall,
                color = FamilyHubTheme.colors.dangerText,
            )
        }
    }
}
