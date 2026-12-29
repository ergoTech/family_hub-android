package familyhub.app.ui.tabs

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.RowScope
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LocalContentColor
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
import androidx.compose.runtime.SideEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.compositeOver
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.testTag
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.lifecycle.repeatOnLifecycle
import familyhub.app.R
import familyhub.app.model.ActiveHub
import familyhub.app.model.ModuleScreen
import familyhub.app.model.ModuleTabModel
import familyhub.app.model.RowPageModel
import familyhub.app.model.TabScreen
import familyhub.app.theme.FamilyHubTheme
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
 * A module's tab: the document the module wrote, drawn with the app's own components (sections of rows, the document's own
 * actions in the header), with the tab's label as the title unless the document has its own
 * (`fh:ios/FamilyHub/UI/ModuleTabs/ModuleTabView.swift`, family-hub v1.22.0). Read when it appears, on pull, when the app
 * returns and every `refresh_after` seconds while it is on screen.
 *
 * @param icon the drawable of the tab's icon, for the empty state.
 * @param open opens the page of a row or of a section over this screen.
 * @param back the arrow of a screen pushed onto the Services stack ("Open" on its service's page); null for the tab's own
 *   root.
 */
@Composable
fun ModuleTabScreen(
    hub: ActiveHub,
    model: ModuleTabModel,
    icon: Int,
    open: (ModulePageLink) -> Unit,
    back: (() -> Unit)? = null,
    modifier: Modifier = Modifier,
) {
    val snackbar = remember { SnackbarHostState() }
    ModuleTabReads(hub, model)
    ModuleTabFlash(model, snackbar)
    val screen = model.screen
    // At the large sizes the words of the actions take a line of their own under the bar; icons stay in it.
    val (inBar, underBar) = screen?.actions.orEmpty().partition { it.icon != null || !isLargeText() }
    ModuleScaffold(
        title = screen?.title ?: model.label, back = back, snackbar = snackbar, modifier = modifier,
        actions = { inBar.forEach { DocumentActionButton(it, model) } },
    ) { padding ->
        Column(Modifier.padding(padding).fillMaxSize()) {
            if (underBar.isNotEmpty()) {
                FlowRow(Modifier.padding(horizontal = 8.dp)) { underBar.forEach { DocumentActionButton(it, model) } }
            }
            RefreshBox({ model.load(force = true, byHand = true) }, Modifier.weight(1f).fillMaxWidth()) {
                TabContent(screen, model, icon, open)
            }
        }
    }
    ModuleTabDialogs(model, snackbar)
}

/** What opens over a module's screen: the page of a row, or of a section. */
sealed interface ModulePageLink {
    val section: String

    data class Row(override val section: String, val row: String) : ModulePageLink

    /** @property searching the page opens with its search focused; not kept over the process's death. */
    data class Section(override val section: String, val searching: Boolean = false) : ModulePageLink
}

/**
 * The reads of a screen that draws the tab's document: on show and whenever the hub answers again or the app is back (a
 * read under 10 s old is not repeated), then every `refresh_after` seconds while the app is in front, and after a
 * confirmation or a form closed.
 */
@Composable
internal fun ModuleTabReads(hub: ActiveHub, model: ModuleTabModel) {
    val lifecycle = LocalLifecycleOwner.current.lifecycle
    val seconds = model.refreshAfter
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
    LaunchedEffect(model, hub.model.closedLives) { model.readAfterLive() }
}

/** The module's toast, in Material's snackbar where iOS shows a capsule. */
@Composable
internal fun ModuleTabFlash(model: ModuleTabModel, snackbar: SnackbarHostState) {
    val scope = rememberCoroutineScope()
    val haptic = LocalHapticFeedback.current
    val flash = model.flash
    LaunchedEffect(flash) {
        if (flash != null && model.consumeFlash(flash)) {
            // Not in this effect: consuming the flash changes its key, which would cancel the snackbar at once.
            haptic.success()
            scope.launch { snackbar.showSnackbar(flash) }
        }
    }
}

/** What waits for the person over a screen that draws the tab's document: an error, a link, a question, a form. */
@Composable
internal fun ModuleTabDialogs(model: ModuleTabModel, snackbar: SnackbarHostState) {
    model.error?.let { ErrorDialog(it, dismiss = { model.error = null }) }
    ModuleTabLinks(model, snackbar)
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

/** The bar and the snackbar of a module's screens. An empty [title] leaves the bar to its buttons. */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
internal fun ModuleScaffold(
    title: String,
    back: (() -> Unit)?,
    snackbar: SnackbarHostState,
    modifier: Modifier = Modifier,
    actions: @Composable RowScope.() -> Unit = {},
    content: @Composable (PaddingValues) -> Unit,
) {
    Scaffold(
        modifier = modifier,
        topBar = {
            TopAppBar(
                title = { if (title.isNotEmpty()) BarTitle(title) },
                navigationIcon = {
                    if (back != null) {
                        IconButton(onClick = back) {
                            Icon(painterResource(R.drawable.ic_back), contentDescription = stringResource(R.string.ios_back))
                        }
                    }
                },
                actions = actions,
            )
        },
        snackbarHost = { SnackbarHost(snackbar) },
        content = content,
    )
}

/** Pull to refresh: the spinner stays until [refresh] ends. */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
internal fun RefreshBox(refresh: suspend () -> Unit, modifier: Modifier = Modifier, content: @Composable () -> Unit) {
    val scope = rememberCoroutineScope()
    var pulling by remember { mutableStateOf(false) }
    PullToRefreshBox(
        isRefreshing = pulling,
        onRefresh = {
            pulling = true
            scope.launch {
                try {
                    refresh()
                } finally {
                    pulling = false
                }
            }
        },
        modifier = modifier,
    ) { content() }
}

@Composable
private fun TabContent(screen: TabScreen?, model: ModuleTabModel, icon: Int, open: (ModulePageLink) -> Unit) {
    when {
        screen == null -> TabUnread(model)
        screen.isEmpty && screen.attention == null -> TabEmptyView(screen.empty, icon)
        else -> Column(Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(bottom = 16.dp)) {
            screen.attention?.let { attention ->
                Section(header = stringResource(R.string.ios_tabs_attention_header)) {
                    AttentionCard(attention, act = { model.launch { model.chooseDocument(attention.action) } })
                }
            }
            if (screen.isEmpty) {
                TabEmptyWords(screen.empty, icon, Modifier.padding(vertical = 48.dp))
            } else {
                screen.sections.forEach { SectionCard(it, model, open) }
            }
        }
    }
}

/** A section of the tab: its first rows, «Show all (N)» when it is folded, and a magnifier when it has a search. */
@Composable
private fun SectionCard(section: TabScreen.Section, model: ModuleTabModel, open: (ModulePageLink) -> Unit) {
    val column = LeadColumn.of(section)
    val search: (@Composable () -> Unit)? = section.search?.let {
        { SearchButton(section.id, it, open = { open(ModulePageLink.Section(section.id, searching = true)) }) }
    }
    Section(header = section.header, footer = section.footer, headerAction = search) {
        section.shownRows.forEach { row ->
            key(section.id, row.id) {
                TabRowItem(row, model, column, openPage = { open(ModulePageLink.Row(it.section, it.id)) })
            }
        }
        if (section.foldsRows) ShowAllRow(section, column, open = { open(ModulePageLink.Section(section.id)) })
    }
}

/** While there is no document: the error of the first read, else rows to come. */
@Composable
internal fun TabUnread(model: ModuleTabModel) {
    val scope = rememberCoroutineScope()
    val error = model.loadError
    Column(Modifier.fillMaxSize().verticalScroll(rememberScrollState())) {
        if (error != null) {
            CompactError(error, retry = { scope.launch { model.load(force = true, byHand = true) } })
        } else {
            PlaceholderRows()
        }
    }
}

/** The empty state on a screen of its own. */
@Composable
internal fun TabEmptyView(empty: TabScreen.Empty?, icon: Int) =
    TabEmptyWords(empty, icon, Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(vertical = 80.dp))

/** The empty state: the module's words, else the app's. */
@Composable
private fun TabEmptyWords(empty: TabScreen.Empty?, icon: Int, modifier: Modifier) {
    Column(
        modifier.fillMaxWidth().padding(horizontal = 32.dp),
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
 * One of the document's own actions, a button in the header: its form, or its question first, or sent at once. One with an
 * icon is a round icon button that a screen reader names by its title.
 */
@Composable
private fun DocumentActionButton(action: TabScreen.Action, model: ModuleTabModel) {
    val onClick = { model.launch { model.chooseDocument(action) } }
    val tag = Modifier.semantics { testTag = "docAction.${action.id}" }
    if (action.icon != null) {
        IconButton(onClick = onClick, modifier = tag) {
            Icon(
                painterResource(TabIconRes.orNeutral(action.icon)),
                contentDescription = action.title,
                tint = if (action.isDestructive) MaterialTheme.colorScheme.error else LocalContentColor.current,
            )
        }
        return
    }
    TextButton(onClick = onClick, modifier = tag) {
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
internal fun ConfirmDialog(action: TabScreen.Action, dismiss: () -> Unit, confirm: () -> Unit) {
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

/**
 * A badge: its words in the tone's text colour on the tone's soft fill (the web's `--*-text` tokens). The fill lies on the
 * card's colour, so the words read as well on a page's own background; in the light theme it is fainter than the web's,
 * whose words have too little contrast at this size.
 *
 * @param wraps a badge of several words that may take more lines in a narrow place, instead of losing its end.
 */
@Composable
fun TabBadgeView(badge: TabScreen.Badge, modifier: Modifier = Modifier, wraps: Boolean = false) {
    val colors = FamilyHubTheme.colors
    val text = if (badge.tone == TabTone.Accent) colors.accentTinted else badge.tone.color()
    val fill = when {
        badge.tone == TabTone.Neutral -> colors.surface3.copy(alpha = 0.6f)
        colors.isDark -> text.copy(alpha = 0.14f)
        else -> text.copy(alpha = 0.08f)
    }
    val shape = if (wraps) RoundedCornerShape(12.dp) else RoundedCornerShape(50)
    Text(
        badge.text,
        modifier = modifier.background(fill.compositeOver(colors.surface1), shape).padding(horizontal = 8.dp, vertical = 3.dp),
        color = text,
        style = MaterialTheme.typography.labelSmall.ownDirection(),
        fontWeight = FontWeight.SemiBold,
        maxLines = if (wraps) Int.MAX_VALUE else readableLines(1),
    )
}

/** The key under which a module tab's model outlives its screen (a tab switch, a rotation): [ActiveHub.kept]. */
fun moduleTabKey(id: String, pushed: Boolean): String = (if (pushed) "module-screen:" else "module-tab:") + id

/** The key of the model of a row's page, over the tab ([pushed] off) or over the module's screen in Services. */
fun rowPageKey(id: String, pushed: Boolean, row: ModulePageLink.Row): String =
    "row-page:${row.section}/${row.row}@${moduleTabKey(id, pushed)}"

/**
 * A module's tab in the bar: its label and icon come from the account ([ActiveHub.moduleTabs]); the model is kept with
 * the hub, so the tab shows what it read last when it is selected again.
 */
@Composable
fun ModuleTabRoot(hub: ActiveHub, id: String, open: (ModulePageLink) -> Unit, modifier: Modifier = Modifier) {
    val tab = hub.moduleTabs?.firstOrNull { it.id == id }
    val model = tabModel(hub, id, tab?.label ?: id, pushed = false)
    ModuleTabScreen(hub, model, TabIconRes.orNeutral(tab?.icon.orEmpty()), open, back = null, modifier)
}

/**
 * A module's screen pushed onto the Services stack («Open» on its service's page, a link for a module whose tab is not
 * in the bar): the same document its tab shows, with a back arrow.
 */
@Composable
fun ModuleScreenPage(
    hub: ActiveHub,
    id: String,
    open: (ModulePageLink) -> Unit,
    back: () -> Unit,
    modifier: Modifier = Modifier,
) = WithModuleScreen(hub, id, back, modifier) { screen ->
    ModuleTabScreen(hub, tabModel(hub, id, screen.label, pushed = true), TabIconRes.orNeutral(screen.icon), open, back, modifier)
}

/**
 * The page [link] opens over module [id]'s tab, or over its screen in Services ([pushed]), on that screen's own model:
 * after the death of the process this page comes back first, and makes the model itself.
 */
@Composable
fun ModuleOverPage(
    hub: ActiveHub,
    id: String,
    pushed: Boolean,
    link: ModulePageLink,
    open: (ModulePageLink) -> Unit,
    back: () -> Unit,
    modifier: Modifier = Modifier,
) = WithModuleScreen(hub, id, back, modifier) { screen ->
    val list = tabModel(hub, id, screen.label, pushed)
    when (link) {
        is ModulePageLink.Section -> SectionPageScreen(
            hub, list, link.section, TabIconRes.orNeutral(screen.icon),
            openRow = { open(ModulePageLink.Row(it.section, it.id)) }, back, modifier, link.searching,
        )
        is ModulePageLink.Row -> {
            // Remembered: once the page is left its model is forgotten, and the leaving screen must not make another.
            val page = remember(hub, list, link) {
                hub.kept(rowPageKey(id, pushed, link)) { RowPageModel(link.section, link.row, list) }
            }
            RowPageScreen(hub, page, back, modifier)
        }
    }
}

/** [content] for the module [id] of the account, or what stands in for it while there is none. */
@Composable
private fun WithModuleScreen(
    hub: ActiveHub,
    id: String,
    back: () -> Unit,
    modifier: Modifier,
    content: @Composable (ModuleScreen) -> Unit,
) {
    val screens = hub.moduleScreens
    val screen = screens?.firstOrNull { it.id == id }
    if (screen != null) {
        content(screen)
        return
    }
    ModuleScaffold(title = id, back = back, snackbar = remember { SnackbarHostState() }, modifier = modifier) { padding ->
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
private fun tabModel(hub: ActiveHub, id: String, label: String, pushed: Boolean): ModuleTabModel {
    val model = hub.kept(moduleTabKey(id, pushed)) { ModuleTabModel(id, label, hub) }
    SideEffect { if (model.label != label) model.label = label }
    return model
}
