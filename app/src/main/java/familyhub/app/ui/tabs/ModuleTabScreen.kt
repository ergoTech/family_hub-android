package familyhub.app.ui.tabs

import android.content.ActivityNotFoundException
import android.content.Intent
import android.net.Uri
import android.widget.Toast
import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.background
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LocalTextStyle
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Scaffold
import androidx.compose.material3.SnackbarHost
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.SwipeToDismissBox
import androidx.compose.material3.SwipeToDismissBoxValue
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TopAppBar
import androidx.compose.material3.pulltorefresh.PullToRefreshBox
import androidx.compose.material3.rememberSwipeToDismissBoxState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.CustomAccessibilityAction
import androidx.compose.ui.semantics.customActions
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.lifecycle.repeatOnLifecycle
import familyhub.app.R
import familyhub.app.ui.LocalDemo
import familyhub.app.model.ActiveHub
import familyhub.app.model.ModuleTabModel
import familyhub.app.model.TabScreen
import familyhub.app.theme.FamilyHubTheme
import familyhub.app.ui.AdaptiveListItem
import familyhub.app.ui.BarTitle
import familyhub.app.ui.DialogText
import familyhub.app.ui.family.CompactError
import familyhub.app.ui.family.ErrorDialog
import familyhub.app.ui.family.PlaceholderRows
import familyhub.app.ui.family.Section
import familyhub.app.ui.isLargeText
import familyhub.app.ui.ownDirection
import familyhub.app.ui.readableLines
import familyhub.app.ui.success
import familyhub.hubkit.tabs.TabTone
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch

/**
 * A module's tab: the document the module wrote, drawn with the app's own components (sections of rows with badges,
 * links, swipe actions and a menu, the document's own actions in the header), with the tab's label as the title unless
 * the document has its own (`fh:ios/FamilyHub/UI/ModuleTabs/ModuleTabView.swift`, family-hub v1.11.0). Read when it
 * appears, on pull, when the app returns and every `refresh_after` seconds while it is on screen.
 *
 * @param icon the drawable of the tab's icon, for the empty state.
 * @param back the arrow of a screen pushed onto the Services stack ("Open" on its service's page); null for the tab's own
 *   root.
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun ModuleTabScreen(
    hub: ActiveHub,
    model: ModuleTabModel,
    icon: Int,
    back: (() -> Unit)? = null,
    modifier: Modifier = Modifier,
) {
    val scope = rememberCoroutineScope()
    val snackbar = remember { SnackbarHostState() }
    val haptic = LocalHapticFeedback.current
    var pulling by remember { mutableStateOf(false) }
    val lifecycle = LocalLifecycleOwner.current.lifecycle
    val seconds = model.refreshAfter
    // On show and whenever the hub answers again or the app is back (a read under 10 s old is not repeated), then every
    // `refresh_after` seconds while the app is in front.
    LaunchedEffect(model, hub.refreshEpoch, seconds) {
        model.load()
        if (seconds > 0) {
            lifecycle.repeatOnLifecycle(Lifecycle.State.STARTED) {
                while (true) {
                    delay(seconds * 1000L)
                    model.load(force = true)
                }
            }
        }
    }
    LaunchedEffect(model, hub.confirms.closedCount) { model.readAfterConfirmation() }
    LaunchedEffect(model, model.closedForms) { model.readAfterForm() }
    // The module's toast, in Material's snackbar where iOS shows a capsule.
    val flash = model.flash
    LaunchedEffect(flash) {
        if (flash != null) {
            model.consumeFlash(flash)
            // Not in this effect: consuming the flash changes its key, which would cancel the snackbar at once.
            haptic.success()
            scope.launch { snackbar.showSnackbar(flash) }
        }
    }
    val screen = model.screen
    val large = isLargeText()
    Scaffold(
        modifier = modifier,
        topBar = {
            TopAppBar(
                title = { BarTitle(screen?.title ?: model.label) },
                navigationIcon = {
                    if (back != null) {
                        IconButton(onClick = back) {
                            Icon(painterResource(R.drawable.ic_back), contentDescription = stringResource(R.string.ios_back))
                        }
                    }
                },
                actions = { if (!large) screen?.actions?.forEach { DocumentActionButton(it, model) } },
            )
        },
        snackbarHost = { SnackbarHost(snackbar) },
    ) { padding ->
        Column(Modifier.padding(padding).fillMaxSize()) {
            val actions = screen?.actions.orEmpty()
            if (large && actions.isNotEmpty()) {
                FlowRow(Modifier.padding(horizontal = 8.dp)) { actions.forEach { DocumentActionButton(it, model) } }
            }
            PullToRefreshBox(
                isRefreshing = pulling,
                onRefresh = {
                    pulling = true
                    scope.launch {
                        try {
                            model.load(force = true, byHand = true)
                        } finally {
                            pulling = false
                        }
                    }
                },
                modifier = Modifier.weight(1f).fillMaxWidth(),
            ) {
                TabContent(screen, model, icon, retry = { scope.launch { model.load(force = true, byHand = true) } })
            }
        }
    }
    model.error?.let { ErrorDialog(it, dismiss = { model.error = null }) }
    model.linking?.let { LinkDialog(it, dismiss = { model.linking = null }) }
    model.confirming?.let { pending ->
        ConfirmDialog(
            pending.action,
            dismiss = { model.confirming = null },
            confirm = { model.launch { model.confirm(pending) } },
        )
    }
    model.confirmingDocument?.let { action ->
        ConfirmDialog(
            action,
            dismiss = { model.confirmingDocument = null },
            confirm = { model.launch { model.confirmDocument(action) } },
        )
    }
    model.openForm?.let { form ->
        // In the hub's scope: an answer in flight is taken even if the screen goes meanwhile.
        ModuleFormDialog(form, close = model::closeForm, submit = { model.launch { model.finish(form, form.submit()) } })
    }
}

@Composable
private fun TabContent(screen: TabScreen?, model: ModuleTabModel, icon: Int, retry: () -> Unit) {
    val error = model.loadError
    when {
        screen == null && error != null -> Column(Modifier.fillMaxSize().verticalScroll(rememberScrollState())) {
            CompactError(error, retry)
        }
        screen == null -> Column(Modifier.fillMaxSize().verticalScroll(rememberScrollState())) { PlaceholderRows() }
        screen.isEmpty -> TabEmptyView(screen.empty, icon)
        else -> Column(Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(bottom = 16.dp)) {
            screen.sections.forEach { section ->
                Section(header = section.header, footer = section.footer) {
                    section.rows.forEach { row -> key(section.id, row.id) { TabRowItem(row, model) } }
                }
            }
        }
    }
}

/** The empty state: the module's words, else the app's. */
@Composable
private fun TabEmptyView(empty: TabScreen.Empty?, icon: Int) {
    Column(
        Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(horizontal = 32.dp, vertical = 80.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        Icon(painterResource(icon), contentDescription = null, tint = MaterialTheme.colorScheme.onSurfaceVariant)
        Text(
            empty?.title ?: stringResource(R.string.ios_tabs_empty_title),
            style = MaterialTheme.typography.titleLarge,
            textAlign = TextAlign.Center,
        )
        val text = if (empty != null) empty.text else stringResource(R.string.ios_tabs_empty_text)
        if (text != null) {
            Text(
                text,
                style = MaterialTheme.typography.bodyMedium,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                textAlign = TextAlign.Center,
            )
        }
    }
}

/**
 * One of the document's own actions, a button in the header: its form, or its question first, or sent at once.
 */
@Composable
private fun DocumentActionButton(action: TabScreen.Action, model: ModuleTabModel) {
    TextButton(onClick = { model.launch { model.chooseDocument(action) } }) {
        Text(
            action.title,
            maxLines = readableLines(1),
            overflow = TextOverflow.Ellipsis,
            color = if (action.isDestructive) MaterialTheme.colorScheme.error else Color.Unspecified,
        )
    }
}

/** An action's question, with the action's own title on the button that says yes. */
@Composable
private fun ConfirmDialog(action: TabScreen.Action, dismiss: () -> Unit, confirm: () -> Unit) {
    AlertDialog(
        onDismissRequest = dismiss,
        text = { DialogText(action.confirm.orEmpty()) },
        confirmButton = {
            TextButton(onClick = confirm) {
                Text(action.title, color = if (action.isDestructive) MaterialTheme.colorScheme.error else Color.Unspecified)
            }
        },
        dismissButton = { TextButton(onClick = dismiss) { Text(stringResource(R.string.common_cancel)) } },
    )
}

/** A link of a row: its host first, then the browser, once the person says yes. */
@Composable
private fun LinkDialog(link: ModuleTabModel.PendingLink, dismiss: () -> Unit) {
    val context = LocalContext.current
    val demo = LocalDemo.current
    AlertDialog(
        onDismissRequest = dismiss,
        title = { Text(stringResource(R.string.ios_tabs_link_title)) },
        text = { DialogText(stringResource(R.string.ios_tabs_link_message, link.host)) },
        confirmButton = {
            TextButton(
                onClick = {
                    dismiss()
                    if (demo != null) return@TextButton demo.explainDemo(R.string.demo_cant_link)
                    try {
                        val view = Intent(Intent.ACTION_VIEW, Uri.parse(link.url))
                            .addCategory(Intent.CATEGORY_BROWSABLE)
                            .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
                        context.startActivity(view)
                    } catch (_: ActivityNotFoundException) {
                        Toast.makeText(context, R.string.android_no_browser, Toast.LENGTH_LONG).show()
                    }
                },
            ) { Text(stringResource(R.string.ios_tabs_link_open)) }
        },
        dismissButton = { TextButton(onClick = dismiss) { Text(stringResource(R.string.common_cancel)) } },
    )
}

/**
 * A row: an emoji, the title with its badge, a subtitle, a trailing detail; a tap opens its link (after the host is
 * shown); a swipe runs the row's action (the destructive ones from the end, the rest from the start; with several on
 * that side the swipe opens a menu of them), and a long press opens the menu of all of them. TalkBack has them as custom
 * actions.
 */
@OptIn(ExperimentalMaterial3Api::class, ExperimentalFoundationApi::class)
@Composable
private fun TabRowItem(row: TabScreen.Row, model: ModuleTabModel) {
    val scope = rememberCoroutineScope()
    var menu by remember { mutableStateOf<List<TabScreen.Action>?>(null) }
    val content = @Composable {
        Box {
            RowContent(
                row,
                Modifier
                    .combinedClickable(
                        enabled = row.url != null || row.actions.isNotEmpty(),
                        onClickLabel = if (row.url != null) stringResource(R.string.ios_tabs_link_hint) else null,
                        onClick = { model.tap(row) },
                        onLongClick = { if (row.actions.isNotEmpty()) menu = row.actions },
                    )
                    .semantics {
                        customActions = row.actions.map { action ->
                            CustomAccessibilityAction(action.title) {
                                model.launch { model.choose(action, row) }
                                true
                            }
                        }
                    },
            )
            menu?.let { actions ->
                DropdownMenu(expanded = true, onDismissRequest = { menu = null }) {
                    actions.forEach { action ->
                        DropdownMenuItem(
                            text = {
                                Text(action.title, color = if (action.isDestructive) MaterialTheme.colorScheme.error else Color.Unspecified)
                            },
                            onClick = {
                                menu = null
                                model.launch { model.choose(action, row) }
                            },
                        )
                    }
                }
            }
        }
    }
    if (row.actions.isEmpty()) {
        content()
        return
    }
    val state = rememberSwipeToDismissBoxState()
    // The callback is made once for the state: it reads the row now on screen, not the one the state was made with.
    val current by rememberUpdatedState(row)
    val onDismiss = remember(state) {
        { value: SwipeToDismissBoxValue ->
            val shown = current
            val side = when (value) {
                SwipeToDismissBoxValue.StartToEnd -> shown.leadingActions
                SwipeToDismissBoxValue.EndToStart -> shown.trailingActions
                SwipeToDismissBoxValue.Settled -> emptyList()
            }
            when (side.size) {
                0 -> Unit
                1 -> model.launch { model.choose(side.first(), shown) }
                else -> menu = side
            }
            // The row never leaves: it springs back, and the module's new document drops it when the action took it away.
            scope.launch { state.reset() }
            Unit
        }
    }
    SwipeToDismissBox(
        state = state,
        onDismiss = onDismiss,
        enableDismissFromStartToEnd = row.leadingActions.isNotEmpty(),
        enableDismissFromEndToStart = row.trailingActions.isNotEmpty(),
        backgroundContent = {
            val toEnd = state.dismissDirection == SwipeToDismissBoxValue.EndToStart
            val side = if (toEnd) row.trailingActions else row.leadingActions
            if (side.isNotEmpty() && state.dismissDirection != SwipeToDismissBoxValue.Settled) {
                SwipeBackground(side, destructive = toEnd)
            }
        },
    ) {
        Box(Modifier.background(FamilyHubTheme.colors.surface1)) { content() }
    }
}

/** What a swipe shows behind the row: the title of the action it runs (the first of several, with «…»). */
@Composable
private fun SwipeBackground(side: List<TabScreen.Action>, destructive: Boolean) {
    val container = if (destructive) MaterialTheme.colorScheme.errorContainer else MaterialTheme.colorScheme.primaryContainer
    val onContainer = if (destructive) MaterialTheme.colorScheme.onErrorContainer else MaterialTheme.colorScheme.onPrimaryContainer
    Row(
        Modifier.fillMaxSize().background(container).padding(horizontal = 20.dp),
        horizontalArrangement = if (destructive) Arrangement.End else Arrangement.Start,
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Text(
            side.first().title + if (side.size > 1) "…" else "",
            color = onContainer,
            style = MaterialTheme.typography.labelLarge,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
        )
    }
}

/** The row's look; TalkBack reads it as one element: title, subtitle, detail, badge. */
@Composable
private fun RowContent(row: TabScreen.Row, modifier: Modifier = Modifier) {
    AdaptiveListItem(
        headlineContent = {
            // The badge takes the next line when the title leaves it no room.
            FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp), itemVerticalAlignment = Alignment.CenterVertically) {
                Text(row.title, style = MaterialTheme.typography.bodyLarge.ownDirection())
                row.badge?.let { TabBadgeView(it) }
            }
        },
        supportingContent = row.subtitle?.let { { Text(it, style = LocalTextStyle.current.ownDirection()) } },
        leadingContent = row.emoji?.let { { Text(it, style = MaterialTheme.typography.titleLarge) } },
        trailingContent = row.detail?.let {
            { Text(it, style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant, textAlign = TextAlign.End) }
        },
        modifier = modifier.fillMaxWidth().semantics(mergeDescendants = true) {},
    )
}

/** A badge: its words in the tone's text colour on the tone's soft fill (the web's `--*-text` tokens). */
@Composable
fun TabBadgeView(badge: TabScreen.Badge, modifier: Modifier = Modifier) {
    val colors = FamilyHubTheme.colors
    val text = when (badge.tone) {
        TabTone.Neutral -> MaterialTheme.colorScheme.onSurfaceVariant
        TabTone.Accent -> MaterialTheme.colorScheme.primary
        TabTone.Success -> colors.successText
        TabTone.Warning -> colors.warningText
        TabTone.Danger -> colors.dangerText
    }
    val fill = if (badge.tone == TabTone.Neutral) colors.surface3 else text.copy(alpha = 0.14f)
    Text(
        badge.text,
        modifier = modifier.background(fill, RoundedCornerShape(50)).padding(horizontal = 8.dp, vertical = 3.dp),
        color = text,
        style = MaterialTheme.typography.labelSmall,
        fontWeight = FontWeight.SemiBold,
        maxLines = readableLines(1),
    )
}

/** The key under which a module tab's model outlives its screen (a tab switch, a rotation): [ActiveHub.kept]. */
fun moduleTabKey(id: String, pushed: Boolean): String = (if (pushed) "module-screen:" else "module-tab:") + id

/**
 * A module's tab in the bar: its label and icon come from the account ([ActiveHub.moduleTabs]); the model is kept with
 * the hub, so the tab shows what it read last when it is selected again.
 */
@Composable
fun ModuleTabRoot(hub: ActiveHub, id: String, modifier: Modifier = Modifier) {
    val tab = hub.moduleTabs?.firstOrNull { it.id == id }
    ModuleTabHost(hub, id, tab?.label ?: id, tab?.icon.orEmpty(), pushed = false, back = null, modifier)
}

/**
 * A module's screen pushed onto the Services stack («Open» on its service's page, a link for a module whose tab is not
 * in the bar): the same document its tab shows, with a back arrow.
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun ModuleScreenPage(hub: ActiveHub, id: String, back: () -> Unit, modifier: Modifier = Modifier) {
    val screens = hub.moduleScreens
    val screen = screens?.firstOrNull { it.id == id }
    if (screen != null) {
        ModuleTabHost(hub, id, screen.label, screen.icon, pushed = true, back = back, modifier)
        return
    }
    Scaffold(
        modifier = modifier,
        topBar = {
            TopAppBar(
                title = { BarTitle(id) },
                navigationIcon = {
                    IconButton(onClick = back) {
                        Icon(painterResource(R.drawable.ic_back), contentDescription = stringResource(R.string.ios_back))
                    }
                },
            )
        },
    ) { padding ->
        // The account is not read yet: rows; read and not there: the hub's "not found".
        if (screens == null) {
            Column(Modifier.padding(padding)) { PlaceholderRows() }
        } else {
            Text(
                stringResource(R.string.error_not_found),
                modifier = Modifier.padding(padding).fillMaxWidth().padding(32.dp),
                textAlign = TextAlign.Center,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
        }
    }
}

@Composable
private fun ModuleTabHost(
    hub: ActiveHub,
    id: String,
    label: String,
    icon: String,
    pushed: Boolean,
    back: (() -> Unit)?,
    modifier: Modifier,
) {
    val model = hub.kept(moduleTabKey(id, pushed)) { ModuleTabModel(id, label, hub) }
    androidx.compose.runtime.SideEffect { if (model.label != label) model.label = label }
    ModuleTabScreen(hub, model, TabIconRes.orNeutral(icon), back, modifier)
}
