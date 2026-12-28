package familyhub.app.ui.tabs

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.text.selection.SelectionContainer
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Icon
import androidx.compose.material3.LocalContentColor
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.testTag
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import familyhub.app.model.ActiveHub
import familyhub.app.model.RowPageModel
import familyhub.app.model.TabScreen
import familyhub.app.theme.accentFilledButtonColors
import familyhub.app.ui.CappedText
import familyhub.app.ui.family.CompactError
import familyhub.app.ui.family.ErrorDialog
import familyhub.app.ui.family.PlaceholderRows
import familyhub.app.ui.family.Section
import familyhub.app.ui.isLargeText
import familyhub.app.ui.ownDirection
import familyhub.app.ui.rowStart
import familyhub.hubkit.tabs.TabBlock
import familyhub.hubkit.tabs.TabFact
import familyhub.hubkit.tabs.TabLimits
import familyhub.hubkit.tabs.TabPage
import kotlinx.coroutines.launch

/**
 * A row's own page (`fh:docs/CONTRACT.md`, "Row pages"; `fh:ios/FamilyHub/UI/ModuleTabs/RowPageView.swift`, family-hub
 * v1.22.0): a header with a tile, the buttons of the row's actions, the module's cards, and each destructive action on a
 * row of its own at the bottom; "Edit" is in the bar. It closes itself when the row is gone.
 */
@Composable
internal fun RowPageScreen(hub: ActiveHub, model: RowPageModel, back: () -> Unit, modifier: Modifier = Modifier) {
    val snackbar = remember { SnackbarHostState() }
    val scope = rememberCoroutineScope()
    // On show, when the hub answers again or the app is back, and after a confirmation or a live screen, which
    // may have changed the row.
    LaunchedEffect(model, hub.refreshEpoch, hub.confirms.closedCount, hub.model.closedLives) { model.load() }
    LaunchedEffect(model.gone) { if (model.gone) back() }
    // The words of an action that took the row away, or that answers while this screen leaves, are for the one under it.
    if (!model.gone && !model.left) {
        ModuleTabFlash(model.list, snackbar)
        // A link or a live screen of the page's action is the tab's: this page shows it.
        ModuleTabLinks(model.list, snackbar)
    }
    val page = model.page
    ModuleScaffold(
        title = "", back = back, snackbar = snackbar, modifier = modifier,
        actions = {
            page?.edit?.takeIf { it.form != null }?.let { edit ->
                CappedText {
                    TextButton(onClick = model::edit, enabled = model.running == null, modifier = Modifier.semantics { testTag = "page.edit" }) {
                        Text(edit.title, maxLines = 1)
                    }
                }
            }
        },
    ) { padding ->
        RefreshBox({ model.load(byHand = true) }, Modifier.padding(padding).fillMaxSize()) {
            Column(Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(bottom = 24.dp)) {
                val error = model.loadError
                when {
                    page != null -> RowPageContent(page, model, snackbar)
                    error != null -> CompactError(error, retry = { scope.launch { model.load(byHand = true) } })
                    else -> PlaceholderRows()
                }
            }
        }
    }
    model.error?.let { ErrorDialog(it, dismiss = { model.error = null }) }
    model.confirming?.let { action ->
        ConfirmDialog(
            action,
            dismiss = { model.confirming = null },
            confirm = { model.list.launch { model.confirm(action) } },
        )
    }
    model.openForm?.let { form ->
        // In the hub's scope: an answer in flight is taken even if the screen goes meanwhile.
        ModuleFormDialog(form, close = model::closeForm, submit = { model.list.launch { model.finish(form, form.submit()) } })
    }
}

@Composable
private fun RowPageContent(page: TabPage, model: RowPageModel, snackbar: SnackbarHostState) {
    val (destructive, plain) = page.actions.map { TabScreen.Action(it) }.partition { it.isDestructive }
    PageHeader(page, model.row)
    if (plain.isNotEmpty()) {
        Column(Modifier.padding(start = 16.dp, end = 16.dp, top = 16.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
            plain.forEachIndexed { index, action -> PageButton(action, filled = index == 0 && page.tintsFirstAction, model) }
        }
    }
    page.blocks.take(TabLimits.MAX_BLOCKS).filter { it.isDrawable }.forEach { block ->
        Section(header = block.title) { BlockContent(block, snackbar) }
    }
    destructive.forEach { action -> Section(Modifier.padding(top = 12.dp)) { DangerRow(action, model) } }
}

/** The tile (the lead, else the emoji), the title, the subtitle and the badge; one under another at the large sizes. */
@Composable
private fun PageHeader(page: TabPage, row: String) {
    val lead = page.lead?.drawable
    val tile: (@Composable () -> Unit)? = when {
        lead != null -> ({ LeadTile(lead, row, HEADER_TILE.scaled(), onTile = true) })
        page.emoji != null -> ({ EmojiTile(page.emoji.orEmpty(), HEADER_TILE.scaled()) })
        else -> null
    }
    val texts = @Composable { modifier: Modifier ->
        Column(modifier, verticalArrangement = Arrangement.spacedBy(4.dp)) {
            SelectionContainer {
                Text(
                    page.title,
                    modifier = Modifier.semantics {
                        heading()
                        testTag = "page.title"
                    },
                    textAlign = rowStart(),
                    style = MaterialTheme.typography.headlineSmall.ownDirection(),
                )
            }
            page.subtitle?.let {
                Text(
                    it,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    textAlign = rowStart(),
                    style = MaterialTheme.typography.bodyMedium.ownDirection(),
                )
            }
            page.badge?.let { TabBadgeView(TabScreen.Badge(it.text, it.tone)) }
        }
    }
    val padded = Modifier.fillMaxWidth().padding(horizontal = 16.dp)
    if (isLargeText()) {
        Column(padded, verticalArrangement = Arrangement.spacedBy(12.dp)) {
            tile?.invoke()
            texts(Modifier)
        }
    } else {
        Row(padded, horizontalArrangement = Arrangement.spacedBy(16.dp), verticalAlignment = Alignment.CenterVertically) {
            tile?.invoke()
            texts(Modifier.weight(1f))
        }
    }
}

/** A full-width button. While an action is being sent its button spins in place of the icon, and every button waits. */
@Composable
private fun PageButton(action: TabScreen.Action, filled: Boolean, model: RowPageModel) {
    val onClick = { model.list.launch { model.choose(action) } }
    val modifier = Modifier.fillMaxWidth().semantics { testTag = "pageAction.${action.id}" }
    val enabled = model.running == null
    val padding = PaddingValues(horizontal = 16.dp, vertical = 12.dp)
    val label = @Composable { ActionLabel(action, running = model.running == action.id) }
    if (filled) {
        Button(onClick, modifier, enabled, colors = accentFilledButtonColors(), contentPadding = padding) { label() }
    } else {
        // Neutral, but not as grey as a button that is off.
        val colors = ButtonDefaults.outlinedButtonColors(contentColor = MaterialTheme.colorScheme.onSurface)
        OutlinedButton(onClick, modifier, enabled, colors = colors, contentPadding = padding) { label() }
    }
}

@Composable
private fun ActionLabel(action: TabScreen.Action, running: Boolean) {
    val icon = action.icon
    if (running) {
        CircularProgressIndicator(Modifier.size(ACTION_ICON.scaled()), color = LocalContentColor.current, strokeWidth = 2.dp)
    } else if (icon != null) {
        Icon(painterResource(TabIconRes.orNeutral(icon)), contentDescription = null, modifier = Modifier.size(ACTION_ICON.scaled()))
    }
    if (running || icon != null) Box(Modifier.width(8.dp))
    Text(action.title, textAlign = TextAlign.Center)
}

/** A destructive action: a red row on a card of its own. */
@Composable
private fun DangerRow(action: TabScreen.Action, model: RowPageModel) {
    val color = MaterialTheme.colorScheme.error
    CompositionLocalProvider(LocalContentColor provides color) {
        Row(
            Modifier
                .fillMaxWidth()
                .clickable(enabled = model.running == null, role = Role.Button) { model.list.launch { model.choose(action) } }
                .semantics { testTag = "pageAction.${action.id}" }
                .heightIn(min = 56.dp)
                .padding(horizontal = 16.dp, vertical = 12.dp),
            horizontalArrangement = Arrangement.Center,
            verticalAlignment = Alignment.CenterVertically,
        ) { ActionLabel(action, running = model.running == action.id) }
    }
}

@Composable
private fun BlockContent(block: TabBlock, snackbar: SnackbarHostState) {
    when (block.kind) {
        TabBlock.Kind.Text -> SelectionContainer(Modifier.padding(16.dp)) {
            Text(block.text.orEmpty(), style = MaterialTheme.typography.bodyLarge.ownDirection())
        }
        TabBlock.Kind.Facts -> Column(Modifier.padding(vertical = 4.dp)) { block.facts.forEach { FactRow(it) } }
        TabBlock.Kind.People -> FlowRow(
            Modifier.padding(16.dp),
            horizontalArrangement = Arrangement.spacedBy(8.dp),
            verticalArrangement = Arrangement.spacedBy(8.dp),
        ) { block.people.take(TabLimits.MAX_PEOPLE).forEach { LargePersonChip(it) } }
        TabBlock.Kind.Qr -> QrBlock(block.text.orEmpty(), block.caption, snackbar)
        TabBlock.Kind.Steps -> StepsBlock(block.shownSteps)
        null -> Unit
    }
}

/**
 * A fact: the value at the end of the label's line, or under the label when both do not fit and at the large sizes. A key
 * or a code is always under its label, in the monospaced face and selectable.
 */
@Composable
private fun FactRow(fact: TabFact) {
    val label = @Composable { Text(fact.label, style = MaterialTheme.typography.bodyLarge.ownDirection()) }
    val value = @Composable {
        Text(fact.value, style = MaterialTheme.typography.bodyLarge.ownDirection(), color = MaterialTheme.colorScheme.onSurfaceVariant)
    }
    val modifier = Modifier.fillMaxWidth().semantics(mergeDescendants = true) { }.padding(horizontal = 16.dp, vertical = 10.dp)
    if (fact.mono) {
        Column(modifier) {
            label()
            SelectionContainer { CodeText(fact.value, MaterialTheme.typography.bodyLarge, MaterialTheme.colorScheme.onSurfaceVariant) }
        }
    } else if (isLargeText()) {
        Column(modifier) {
            label()
            value()
        }
    } else {
        FlowRow(modifier, horizontalArrangement = Arrangement.SpaceBetween) {
            Box(Modifier.padding(end = 12.dp)) { label() }
            value()
        }
    }
}

private val HEADER_TILE = 64.dp
private val ACTION_ICON = 18.dp
