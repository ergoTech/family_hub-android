package familyhub.app.ui.services

import android.content.ClipData
import android.content.ClipboardManager
import android.os.Build
import androidx.activity.compose.LocalActivity
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.selection.toggleable
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.CircularProgressIndicator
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
import androidx.compose.material3.TextButton
import androidx.compose.material3.TopAppBar
import androidx.compose.material3.pulltorefresh.PullToRefreshBox
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.draw.rotate
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.collapse
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.expand
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleOwner
import androidx.lifecycle.compose.LifecycleEventEffect
import androidx.lifecycle.compose.LocalLifecycleOwner
import familyhub.app.R
import familyhub.app.model.ActiveHub
import familyhub.app.model.AssistantConnector
import familyhub.app.model.AssistantKind
import familyhub.app.model.ConnectSummary
import familyhub.app.model.ServiceCard
import familyhub.app.model.ServicesModel
import familyhub.app.model.isSite
import familyhub.app.theme.FamilyHubTheme
import familyhub.app.ui.AdaptiveListItem
import familyhub.app.ui.BarTitle
import familyhub.app.ui.DialogText
import familyhub.app.ui.copied
import familyhub.app.ui.family.Chevron
import familyhub.app.ui.family.ErrorDialog
import familyhub.app.ui.family.PlaceholderRows
import familyhub.app.ui.family.Section
import familyhub.app.ui.isLargeText
import familyhub.app.ui.ownDirection
import familyhub.app.ui.turned
import familyhub.hubkit.models.AccountConnection
import java.time.Instant
import java.util.Locale
import kotlinx.coroutines.launch

/**
 * C2: one service's page (one card of the web's /connect): its status, «Open» (the service's own screen) and the «Show in
 * tab bar» switch, a collapsible section (collapsed by default) with the address and the person's connections with their
 * revoke buttons, the setup row, the owner's switch and «Who can use it» (a sheet), and the sign-out of a personal service
 * the person can only leave (`fh:ios/FamilyHub/UI/Services/ServiceView.swift`, family-hub v1.11.0).
 *
 * The ChatGPT and Claude buttons (C4) open ChatGPT's sheet ([ChatGPTSheet]) or Claude's page after the browser-key step,
 * where the hub needs it (`AssistantConnect.swift`, `BrowserKeyStep.swift`). The Setup row shows the setup's state and
 * opens C3, the setup page ([SetupScreen]).
 *
 * @param openScreen opens the service's own screen (what its tab shows).
 * @param openSetup opens the service's setup page.
 * @param home back to C1 (G8 «Go home»).
 */
@Composable
fun ServiceScreen(
    hub: ActiveHub,
    model: ServicesModel,
    id: String,
    openScreen: (String) -> Unit,
    home: () -> Unit,
    back: () -> Unit,
    modifier: Modifier = Modifier,
    openSetup: (String) -> Unit = {},
) {
    // A service the person does not see (a member, and the owner switched it off) is not found, as on iOS.
    val card = model.cards.firstOrNull { it.id == id }
    val leavesPage = { flash: ServicesModel.Flash -> flash is ServicesModel.Flash.SignedOut && (card == null || card.isBare) }
    ConnectPage(hub, model, id, card?.name(hub.language()).orEmpty(), back, modifier, leavesPage) { connector, snackbar ->
        when {
            card != null -> ServicePage(hub, model, connector, card, openScreen, openSetup, back, snackbar)
            model.account != null -> NotFound(home)
            else -> Column(Modifier.fillMaxSize().verticalScroll(rememberScrollState())) { PlaceholderRows() }
        }
    }
}

/**
 * What a service's page and the "all in one" connector's page share: the bar with «Back», the page's own read, pull to
 * refresh, the snackbar and the errors, and the [AssistantConnector] of the card [id] with its two sheets. [leavesPage] as
 * in [FlashSnackbar].
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
internal fun ConnectPage(
    hub: ActiveHub,
    model: ServicesModel,
    id: String,
    title: String,
    back: () -> Unit,
    modifier: Modifier = Modifier,
    leavesPage: (ServicesModel.Flash) -> Boolean = { false },
    content: @Composable (AssistantConnector, SnackbarHostState) -> Unit,
) {
    val scope = rememberCoroutineScope()
    val snackbar = remember { SnackbarHostState() }
    val connector = remember(hub, id) { hub.kept(assistantsKey(id)) { AssistantConnector(hub) } }
    AssistantEffects(hub, model, connector)
    // The page reads on its own: the list under it is not composed while the page shows, so its read stops with it.
    LaunchedEffect(model, hub.refreshEpoch) { model.load() }
    var pulling by remember { mutableStateOf(false) }
    FlashSnackbar(model, snackbar, leavesPage)
    Scaffold(
        modifier = modifier,
        topBar = {
            TopAppBar(
                title = { BarTitle(title) },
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
                        model.load(force = true)
                        hub.refreshBadges()
                    } finally {
                        pulling = false
                    }
                }
            },
            modifier = Modifier.padding(padding).fillMaxSize(),
        ) { content(connector, snackbar) }
    }
    model.error?.let { ErrorDialog(it, dismiss = { model.error = null }) }
    connector.error?.let { ErrorDialog(it, dismiss = { connector.error = null }) }
    if (connector.pending != null) BrowserKeySheet(hub, connector)
    connector.chatGPTSheet?.let { ChatGPTSheet(hub, connector, it) }
}

/** The key under which a service page's [AssistantConnector] survives a rotation ([ActiveHub.kept]). */
internal fun assistantsKey(id: String) = "assistants:$id"

/**
 * What the page gives its connector while it is shown: the clipboard, the Custom Tab and the link opener over this
 * activity, and the page's own read. `ON_PAUSE` and `ON_RESUME` are how it learns that the person left the app and is back
 * from an assistant.
 */
@Composable
private fun AssistantEffects(hub: ActiveHub, model: ServicesModel, connector: AssistantConnector) {
    val context = LocalContext.current
    val label = stringResource(R.string.connect_address)
    DisposableEffect(connector, context, model, label) {
        connector.copy = { copyToClipboard(context, label, it) }
        val browser = CustomTabBrowser(context)
        connector.browser = browser
        connector.opener = ViewUrlOpener(context)
        connector.refresh = {
            model.load(force = true)
            hub.refreshBadges()
        }
        onDispose { connector.detach(browser) }
    }
    // The activity's lifecycle, not the page's: every change of page pauses a page too, and that is not leaving the app.
    val activity = LocalActivity.current
    val owner = activity as? LifecycleOwner ?: LocalLifecycleOwner.current
    LifecycleEventEffect(Lifecycle.Event.ON_PAUSE, owner) { if (activity?.isChangingConfigurations != true) connector.leftApp() }
    // The app's scope: the read goes on if the person leaves the page at once.
    LifecycleEventEffect(Lifecycle.Event.ON_RESUME, owner) { hub.launch { connector.becameActive() } }
}

@Composable
internal fun NotFound(home: () -> Unit) {
    Column(
        Modifier.fillMaxSize().padding(32.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.spacedBy(12.dp, Alignment.CenterVertically),
    ) {
        Text(stringResource(R.string.notfound_title), style = MaterialTheme.typography.titleLarge, textAlign = TextAlign.Center)
        Text(
            stringResource(R.string.error_not_found),
            style = MaterialTheme.typography.bodyMedium,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
            textAlign = TextAlign.Center,
        )
        Button(onClick = home) { Text(stringResource(R.string.common_home)) }
    }
}

@Composable
private fun ServicePage(
    hub: ActiveHub,
    model: ServicesModel,
    connector: AssistantConnector,
    card: ServiceCard,
    openScreen: (String) -> Unit,
    openSetup: (String) -> Unit,
    back: () -> Unit,
    snackbar: SnackbarHostState,
) {
    var accessOpen by rememberSaveable(card.id) { mutableStateOf(false) }
    Column(Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(bottom = 24.dp)) {
        ServiceHeader(hub, card, model)
        if (card.enabled) {
            if (model.hasScreen(card)) ScreenSection(hub, model, card, openScreen)
            ConnectSection(hub, model, connector, card, stringResource(model.hint(card)), snackbar)
            // A module with nothing to set up (`has_setup: false`) has no Setup row, for the owner or anyone.
            if ((card.isPersonal || hub.isOwner) && card.module?.showsSetup != false) SetupSection(model, card, open = { openSetup(card.id) })
        }
        if (hub.isOwner && !card.isBare) {
            SwitchSection(model, card)
            card.module?.access?.let { AccessSection(model, it, open = { accessOpen = true }) }
        }
        if (card.canOnlyLeave) LeaveSection(model, card, back)
    }
    if (accessOpen) AccessSheet(card, model, dismiss = { accessOpen = false })
}

/** The page's header: the 64 dp tile, the name, the status capsule, the description, and why it is unwell. */
@Composable
private fun ServiceHeader(hub: ActiveHub, card: ServiceCard, model: ServicesModel) {
    val look = model.look(card)
    val detail = model.detail(card)
    Column(
        Modifier.fillMaxWidth().padding(horizontal = 32.dp, vertical = 16.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.spacedBy(10.dp),
    ) {
        ModuleTile(hub, card.id, size = TileSize.Header, dimmed = !card.enabled)
        Text(card.name(hub.language()), style = MaterialTheme.typography.headlineSmall, textAlign = TextAlign.Center)
        if (look != null) StatusCapsule(look)
        val leaving = card.leaving
        if (card.isBare && leaving != null) {
            Text(
                stringResource(if (leaving.hidden) R.string.connect_leaving_hidden else R.string.connect_leaving_off),
                style = MaterialTheme.typography.bodyMedium,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                textAlign = TextAlign.Center,
            )
        } else if (card.description.isNotEmpty()) {
            Text(
                card.description,
                style = MaterialTheme.typography.bodyMedium.ownDirection(),
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                textAlign = TextAlign.Center,
            )
        }
        if (detail != null) {
            Text(detail, style = MaterialTheme.typography.bodySmall, color = FamilyHubTheme.colors.warningText, textAlign = TextAlign.Center)
        }
    }
}

/** «Open» opens the service's own screen; «Show in tab bar» pins it, on hubs that keep pins. */
@Composable
private fun ScreenSection(hub: ActiveHub, model: ServicesModel, card: ServiceCard, openScreen: (String) -> Unit) {
    Section(footer = if (hub.hasTabPins) stringResource(R.string.ios_services_pin_footer) else null) {
        ListItem(
            headlineContent = { Text(stringResource(R.string.ios_services_open)) },
            trailingContent = { Chevron() },
            modifier = Modifier.clickable(role = Role.Button) { openScreen(card.id) },
            colors = ListItemDefaults.colors(containerColor = Color.Transparent),
        )
        if (hub.hasTabPins) {
            val pinned = model.isPinned(card)
            val busy = card.id in model.pinning
            ListItem(
                headlineContent = { Text(stringResource(R.string.ios_services_pin)) },
                trailingContent = { Switch(checked = pinned, onCheckedChange = null, enabled = !busy) },
                modifier = Modifier.toggleable(
                    value = pinned,
                    enabled = !busy,
                    role = Role.Switch,
                    onValueChange = { on -> hub.launch { model.setPinned(card, on) } },
                ),
                colors = ListItemDefaults.colors(containerColor = Color.Transparent),
            )
        }
    }
}

/**
 * The address and the connections: one collapsible section, closed by default, whose header says who the card is connected
 * to. It opens by itself when a connection is pending or the person comes back from an assistant.
 *
 * @param hint the footnote under the Connect buttons.
 * @param intro a line over the address.
 * @param connects false dims the Connect buttons.
 */
@Composable
internal fun ConnectSection(
    hub: ActiveHub,
    model: ServicesModel,
    connector: AssistantConnector,
    card: ServiceCard,
    hint: String,
    snackbar: SnackbarHostState,
    intro: String? = null,
    connects: Boolean = true,
) {
    var open by rememberSaveable(card.id) { mutableStateOf(false) }
    val toggle = { open = !open }
    val returnsBefore = remember { connector.returns }
    LaunchedEffect(connector.pending != null) { if (connector.pending != null) open = true }
    LaunchedEffect(connector.returns) { if (connector.returns > returnsBefore) open = true }
    val summary = when (val s = model.connectSummary(card)) {
        ConnectSummary.Unknown -> null
        ConnectSummary.None -> stringResource(R.string.ios_services_connect_none)
        is ConnectSummary.Some -> stringResource(R.string.ios_services_connect_some, s.names.joinToString(", "))
    }
    Section {
        ListItem(
            headlineContent = { Text(stringResource(R.string.ios_services_connect_title)) },
            supportingContent = summary?.let { { Text(it) } },
            trailingContent = {
                Icon(
                    painterResource(R.drawable.ic_chevron_right),
                    contentDescription = null,
                    modifier = Modifier.rotate(if (open) turned(OPEN_ROTATION) else 0f),
                    tint = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            },
            modifier = Modifier.clickable(role = Role.Button, onClick = toggle).semantics {
                if (open) collapse { toggle(); true } else expand { toggle(); true }
            },
            colors = ListItemDefaults.colors(containerColor = Color.Transparent),
        )
        if (open) {
            // The assistants' buttons are list rows and bring this inset themselves: everything lines up with them.
            Column(Modifier.padding(vertical = 8.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                if (intro != null) {
                    Text(
                        intro,
                        modifier = Modifier.padding(horizontal = ROW_INSET),
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
                Text(
                    stringResource(R.string.connect_address),
                    modifier = Modifier.padding(horizontal = ROW_INSET),
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
                // The copy button's own padding is the rest of the inset.
                CopyField(card.mcpUrl, snackbar, Modifier.padding(start = ROW_INSET, end = 4.dp))
                ConnectButtons(hub, card, connector, connects)
                Text(
                    hint,
                    modifier = Modifier.padding(horizontal = ROW_INSET),
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
                ConnectionsRows(hub, model, card)
            }
        }
    }
}

/**
 * An address to copy (IA `CopyField`): monospaced, wrapping as [breakableAddress] says, a copy button; «Copied» in the
 * snackbar, but on Android 13 and later, which show what was copied themselves.
 */
@Composable
fun CopyField(value: String, snackbar: SnackbarHostState, modifier: Modifier = Modifier) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val copied = stringResource(R.string.common_copied)
    val haptic = LocalHapticFeedback.current
    val label = stringResource(R.string.connect_address)
    Row(modifier, verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        Text(
            breakableAddress(value),
            modifier = Modifier.weight(1f).semantics { contentDescription = value },
            style = MaterialTheme.typography.bodyMedium,
            fontFamily = FontFamily.Monospace,
        )
        IconButton(
            onClick = {
                context.getSystemService(ClipboardManager::class.java)?.setPrimaryClip(ClipData.newPlainText(label, value))
                haptic.copied()
                if (Build.VERSION.SDK_INT < Build.VERSION_CODES.TIRAMISU) scope.launch { snackbar.showSnackbar(copied) }
            },
        ) {
            Icon(painterResource(R.drawable.ic_copy), contentDescription = stringResource(R.string.common_copy))
        }
    }
}

/** The two Connect buttons, dimmed when not [enabled]: ChatGPT's explains (its sheet), Claude's leaves the app. */
@Composable
private fun ConnectButtons(hub: ActiveHub, card: ServiceCard, connector: AssistantConnector, enabled: Boolean) {
    for (assistant in AssistantKind.entries) {
        val title = stringResource(if (assistant == AssistantKind.ChatGPT) R.string.connect_chatgpt else R.string.connect_claude)
        ListItem(
            headlineContent = { Text(title, fontWeight = FontWeight.SemiBold) },
            leadingContent = { AssistantTile(assistant.id) },
            trailingContent = {
                Icon(
                    painterResource(if (assistant == AssistantKind.ChatGPT) R.drawable.ic_info else R.drawable.ic_open_in_new),
                    contentDescription = null,
                    modifier = Modifier.size(18.dp),
                    tint = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            },
            modifier = Modifier.alpha(if (enabled) 1f else DISABLED_ALPHA).clickable(enabled = enabled && !connector.checking, role = Role.Button) {
                // The app's scope: a rotation while the hub is asked about the browser's key must not lose the tap.
                hub.launch { connector.connect(assistant, card) }
            },
            colors = ListItemDefaults.colors(containerColor = Color.Transparent),
        )
    }
}

/** The service's connections the person sees, each with its revoke button (or a Site key's). */
@Composable
private fun ConnectionsRows(hub: ActiveHub, model: ServicesModel, card: ServiceCard) {
    val scope = rememberCoroutineScope()
    Text(
        stringResource(R.string.connect_connections),
        modifier = Modifier.padding(horizontal = ROW_INSET),
        style = MaterialTheme.typography.bodySmall,
        color = MaterialTheme.colorScheme.onSurfaceVariant,
    )
    val list = model.connections(card)
    when {
        list != null && list.isEmpty() -> Text(
            stringResource(R.string.connect_connections_none),
            modifier = Modifier.padding(horizontal = ROW_INSET),
            style = MaterialTheme.typography.bodyMedium,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
        list != null -> list.forEach { ConnectionRow(hub, model, it, card) }
        model.connectionsError != null -> TextButton(
            onClick = { scope.launch { model.load(force = true) } },
            // The button's own padding is the rest of the inset.
            modifier = Modifier.padding(horizontal = 4.dp),
        ) {
            Text(stringResource(R.string.offline_retry))
        }
        else -> PlaceholderRows()
    }
}

/** One connection: the assistant's tile, its name, whose it is (to the owner), since when and when last used, and revoke. */
@Composable
private fun ConnectionRow(hub: ActiveHub, model: ServicesModel, connection: AccountConnection, card: ServiceCard) {
    val scope = rememberCoroutineScope()
    var asks by remember { mutableStateOf(false) }
    var busy by remember { mutableStateOf(false) }
    val locale = Locale.forLanguageTag(hub.language())
    val now = Instant.now()
    val name = model.nameOf(connection)
    val subtitle = buildList {
        if (hub.isOwner && model.isOthers(connection)) add(connection.person.name)
        if (connection.isSite) {
            add(stringResource(R.string.connect_site))
        } else {
            connection.createdAt?.let { add(stringResource(R.string.connect_connected_on, ServicesFormat.date(it, now, locale))) }
        }
        connection.lastUsedAt?.let { add(stringResource(R.string.connect_used, ServicesFormat.relative(it, now, locale))) }
    }.joinToString(" · ")
    val site = connection.isSite
    val action = stringResource(if (site) R.string.connect_site_revoke else R.string.connect_revoke)
    val label = if (site) {
        stringResource(R.string.connect_site_revoke_label, name, connection.person.name)
    } else {
        stringResource(R.string.connect_revoke_label, name, connection.person.name)
    }
    val revoke: @Composable () -> Unit = {
        if (model.canRevoke(connection)) {
            if (busy) {
                CircularProgressIndicator(Modifier.size(24.dp), strokeWidth = 2.dp)
            } else {
                TextButton(
                    onClick = { asks = true },
                    colors = ButtonDefaults.textButtonColors(contentColor = FamilyHubTheme.colors.dangerText),
                    modifier = Modifier.semantics { contentDescription = label },
                ) { Text(action) }
            }
        }
    }
    val large = isLargeText()
    Row(
        Modifier.padding(horizontal = ROW_INSET),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(16.dp),
    ) {
        AssistantTile(connection.assistant)
        Column(Modifier.weight(1f)) {
            Text(name)
            if (subtitle.isNotEmpty()) {
                Text(subtitle, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
            }
            if (large) revoke()
        }
        if (!large) revoke()
    }
    if (asks) {
        AlertDialog(
            onDismissRequest = { asks = false },
            title = {
                Text(
                    if (site) {
                        stringResource(R.string.connect_site_revoke_confirm, ServicesFormat.quote(name, hub.language()))
                    } else {
                        stringResource(R.string.connect_revoke_confirm, name, ServicesFormat.quote(card.name(hub.language()), hub.language()))
                    },
                )
            },
            text = {
                DialogText(
                    when {
                        site -> stringResource(R.string.connect_site_revoke_text)
                        model.isOthers(connection) -> stringResource(R.string.connect_revoke_other, connection.person.name)
                        else -> stringResource(R.string.connect_revoke_text)
                    },
                )
            },
            confirmButton = {
                TextButton(
                    onClick = {
                        asks = false
                        scope.launch {
                            busy = true
                            try {
                                model.revoke(connection)
                            } finally {
                                busy = false
                            }
                        }
                    },
                    colors = ButtonDefaults.textButtonColors(contentColor = FamilyHubTheme.colors.dangerText),
                ) { Text(action) }
            },
            dismissButton = { TextButton(onClick = { asks = false }) { Text(stringResource(R.string.common_cancel)) } },
        )
    }
}

/** The Setup row: whether the person (or, for the family's service, the owner) has set the service up. */
@Composable
private fun SetupSection(model: ServicesModel, card: ServiceCard, open: () -> Unit) {
    val setup = model.setupState(card)
    Section {
        AdaptiveListItem(
            headlineContent = {
                Text(if (card.isPersonal) stringResource(R.string.connect_setup_mine, card.name(model.hub.language())) else stringResource(R.string.connect_setup))
            },
            // Under the title: beside it, «Needs setup» leaves a narrow screen no room for the title in some languages.
            supportingContent = setup.configured?.let { configured ->
                {
                    Text(
                        stringResource(if (configured) R.string.connect_setup_done else R.string.connect_setup_needed),
                        color = if (setup.warns) FamilyHubTheme.colors.warningText else MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
            },
            trailingContent = { Chevron() },
            modifier = Modifier.clickable(role = Role.Button, onClick = open),
        )
    }
}

/** The owner's switch of the service for the family (optimistic). */
@Composable
private fun SwitchSection(model: ServicesModel, card: ServiceCard) {
    val busy = card.id in model.switching
    Section(footer = if (!card.enabled) stringResource(R.string.connect_enabled_off) else null) {
        ListItem(
            headlineContent = { Text(stringResource(R.string.connect_enabled)) },
            trailingContent = { Switch(checked = card.enabled, onCheckedChange = null, enabled = !busy) },
            modifier = Modifier.toggleable(
                value = card.enabled,
                enabled = !busy,
                role = Role.Switch,
                onValueChange = { on -> model.hub.launch { model.setEnabled(card, on) } },
            ),
            colors = ListItemDefaults.colors(containerColor = Color.Transparent),
        )
    }
}

/** The owner's «Who can use it»: the row says who, and opens the sheet that changes it. */
@Composable
private fun AccessSection(model: ServicesModel, access: familyhub.hubkit.models.ModuleAccess, open: () -> Unit) {
    val resources = LocalContext.current.resources
    Section {
        AdaptiveListItem(
            headlineContent = { Text(stringResource(R.string.access_title)) },
            supportingContent = { Text(accessText(resources, access, model.members)) },
            trailingContent = { Chevron() },
            modifier = Modifier.clickable(role = Role.Button, onClick = open),
        )
    }
}

/** «Sign out» of a personal service the person can only leave, after its question. */
@Composable
private fun LeaveSection(model: ServicesModel, card: ServiceCard, back: () -> Unit) {
    var asks by remember { mutableStateOf(false) }
    var leaving by remember { mutableStateOf(false) }
    Section {
        ListItem(
            headlineContent = {
                Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.Center) {
                    if (leaving) {
                        CircularProgressIndicator(Modifier.size(24.dp), strokeWidth = 2.dp)
                    } else {
                        Text(stringResource(R.string.setup_signout), color = FamilyHubTheme.colors.dangerText)
                    }
                }
            },
            modifier = Modifier.clickable(enabled = !leaving, role = Role.Button) { asks = true },
            colors = ListItemDefaults.colors(containerColor = Color.Transparent),
        )
    }
    if (asks) {
        val language = model.hub.language()
        AlertDialog(
            onDismissRequest = { asks = false },
            title = { Text(stringResource(R.string.setup_signout_confirm, ServicesFormat.quote(card.name(language), language))) },
            text = { DialogText(stringResource(R.string.setup_signout_text_off)) },
            confirmButton = {
                TextButton(
                    onClick = {
                        asks = false
                        leaving = true
                        // The app's scope: the page goes with the bare card, and the sign-out must still finish and go back.
                        model.hub.launch {
                            val left = try {
                                model.leave(card)
                            } finally {
                                leaving = false
                            }
                            // A bare card is gone once the person signed out: back to the list.
                            if (left && model.cards.none { it.id == card.id }) back()
                        }
                    },
                    colors = ButtonDefaults.textButtonColors(contentColor = FamilyHubTheme.colors.dangerText),
                ) { Text(stringResource(R.string.setup_signout)) }
            },
            dismissButton = { TextButton(onClick = { asks = false }) { Text(stringResource(R.string.common_cancel)) } },
        )
    }
}

private const val OPEN_ROTATION = 90f

/** How far a list row's content stands from the card's edge (Material 3). */
private val ROW_INSET = 16.dp

/** Material's opacity of what cannot be used. */
private const val DISABLED_ALPHA = 0.38f

/** Lets a long address break after a slash. */
internal const val ZERO_WIDTH_SPACE = "\u200B"

/** Keeps a long address from breaking after a slash. */
internal const val WORD_JOINER = "\u2060"
