package familyhub.app.ui.tabs

import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.SwipeToDismissBox
import androidx.compose.material3.SwipeToDismissBoxValue
import androidx.compose.material3.Text
import androidx.compose.material3.rememberSwipeToDismissBoxState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.CustomAccessibilityAction
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.customActions
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.testTag
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.buildAnnotatedString
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.text.withStyle
import androidx.compose.ui.unit.dp
import familyhub.app.R
import familyhub.app.model.ModuleTabModel
import familyhub.app.model.TabScreen
import familyhub.app.theme.FamilyHubTheme
import familyhub.app.ui.family.Chevron
import familyhub.app.ui.isLargeText
import familyhub.app.ui.ownDirection
import familyhub.app.ui.readableLines
import familyhub.app.ui.rowStart
import kotlinx.coroutines.launch

// The rows of a module's tab and of a section's own page (`fh:docs/CONTRACT.md`, "Tabs"; `TabRowView` of
// `fh:ios/FamilyHub/UI/ModuleTabs/ModuleTabView.swift`, family-hub v1.22.0).

/** The most lines of a row's title and of the line under it at the usual text sizes. */
private const val ROW_LINES = 2

/**
 * A row: its lead or emoji in the section's [column], the title, and under it the detail, the subtitle, the badge and the
 * people. A tap does what [TabScreen.Row.routing] says; the row's actions are in the menu of a long press, in the swipes
 * (the first plain one from the start, the destructive ones from the end) and, for TalkBack, custom actions. A row with
 * actions and no other way in keeps a visible «More actions».
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
internal fun TabRowItem(row: TabScreen.Row, model: ModuleTabModel, column: LeadColumn?, openPage: (TabScreen.Row) -> Unit) {
    var menu by remember { mutableStateOf<List<TabScreen.Action>?>(null) }
    val content = @Composable {
        Box {
            Row(verticalAlignment = Alignment.CenterVertically) {
                RowContent(
                    row, column,
                    Modifier
                        .weight(1f)
                        .rowTap(row, model, openPage, openMenu = { menu = row.actions })
                        .rowActions(row, model),
                )
                if (row.showsMore) MoreButton(row, open = { menu = row.actions })
            }
            menu?.let { actions ->
                RowMenu(actions, dismiss = { menu = null }) { action -> model.launch { model.choose(action, row) } }
            }
        }
    }
    if (row.actions.isEmpty()) {
        content()
        return
    }
    val scope = rememberCoroutineScope()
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

/** What a tap and a long press on the row do; a row with nothing to do takes no touch. */
@OptIn(ExperimentalFoundationApi::class)
@Composable
private fun Modifier.rowTap(
    row: TabScreen.Row,
    model: ModuleTabModel,
    openPage: (TabScreen.Row) -> Unit,
    openMenu: () -> Unit,
): Modifier {
    val routing = row.routing
    if (routing == TabScreen.Row.Routing.None) return this
    return combinedClickable(
        role = Role.Button,
        onClickLabel = when (routing) {
            TabScreen.Row.Routing.Page -> stringResource(R.string.ios_tabs_row_page_hint)
            TabScreen.Row.Routing.Link -> stringResource(R.string.ios_tabs_link_hint)
            is TabScreen.Row.Routing.Tap -> routing.action.title
            else -> stringResource(R.string.ios_tabs_row_menu_hint)
        },
        onClick = {
            when (routing) {
                TabScreen.Row.Routing.Page -> openPage(row)
                TabScreen.Row.Routing.Link -> model.tap(row)
                is TabScreen.Row.Routing.Tap -> model.launch { model.choose(routing.action, row) }
                else -> openMenu()
            }
        },
        onLongClickLabel = if (row.actions.isEmpty()) null else stringResource(R.string.ios_tabs_row_more),
        onLongClick = if (row.actions.isEmpty()) null else openMenu,
    )
}

/** The row's actions for a screen reader, and the row's tag. */
private fun Modifier.rowActions(row: TabScreen.Row, model: ModuleTabModel): Modifier = semantics(mergeDescendants = true) {
    testTag = "row.${row.section}.${row.id}"
    if (row.actions.isNotEmpty()) {
        customActions = (row.plainActions + row.trailingActions).map { action ->
            CustomAccessibilityAction(action.title) {
                model.launch { model.choose(action, row) }
                true
            }
        }
    }
}

@Composable
private fun MoreButton(row: TabScreen.Row, open: () -> Unit) {
    val label = "${stringResource(R.string.ios_tabs_row_more)}, ${row.title}"
    IconButton(onClick = open, modifier = Modifier.semantics { testTag = "rowActions.${row.section}.${row.id}" }) {
        Icon(painterResource(R.drawable.ic_more), contentDescription = label, tint = MaterialTheme.colorScheme.onSurfaceVariant)
    }
}

/** The menu of a row's [actions]: the plain ones, a divider, then the destructive ones. */
@Composable
private fun RowMenu(actions: List<TabScreen.Action>, dismiss: () -> Unit, choose: (TabScreen.Action) -> Unit) {
    DropdownMenu(expanded = true, onDismissRequest = dismiss) {
        val (destructive, plain) = actions.partition { it.isDestructive }
        val item = @Composable { action: TabScreen.Action ->
            val color = if (action.isDestructive) MaterialTheme.colorScheme.error else Color.Unspecified
            DropdownMenuItem(
                text = { Text(action.title, color = color) },
                onClick = {
                    dismiss()
                    choose(action)
                },
                leadingIcon = action.icon?.let { icon ->
                    {
                        val tint = if (action.isDestructive) color else MaterialTheme.colorScheme.onSurfaceVariant
                        Icon(painterResource(TabIconRes.orNeutral(icon)), contentDescription = null, tint = tint)
                    }
                },
            )
        }
        plain.forEach { item(it) }
        if (plain.isNotEmpty() && destructive.isNotEmpty()) HorizontalDivider()
        destructive.forEach { item(it) }
    }
}

/** What a swipe shows behind the row: the icon and the title of the action it runs (the first of several, with «…»). */
@Composable
private fun SwipeBackground(side: List<TabScreen.Action>, destructive: Boolean) {
    val container = if (destructive) MaterialTheme.colorScheme.errorContainer else MaterialTheme.colorScheme.primaryContainer
    val onContainer = if (destructive) MaterialTheme.colorScheme.onErrorContainer else MaterialTheme.colorScheme.onPrimaryContainer
    val action = side.first()
    Row(
        Modifier.fillMaxSize().background(container).padding(horizontal = 20.dp),
        horizontalArrangement = Arrangement.spacedBy(8.dp, if (destructive) Alignment.End else Alignment.Start),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        action.icon?.let { Icon(painterResource(TabIconRes.orNeutral(it)), contentDescription = null, tint = onContainer) }
        Text(
            action.title + if (side.size > 1) "…" else "",
            color = onContainer,
            style = MaterialTheme.typography.labelLarge,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
        )
    }
}

/** The row's look. At the large text sizes the lead stands above the title, and the parts of the lower line stack. */
@Composable
private fun RowContent(row: TabScreen.Row, column: LeadColumn?, modifier: Modifier = Modifier) {
    val large = isLargeText()
    val lead: (@Composable () -> Unit)? =
        if (column != null && (!large || row.lead != null || row.emoji != null)) ({ RowLead(row, column) }) else null
    val texts = @Composable { texts: Modifier ->
        Column(texts, verticalArrangement = Arrangement.spacedBy(4.dp)) {
            Text(
                row.title,
                textAlign = rowStart(),
                style = MaterialTheme.typography.bodyLarge.ownDirection(),
                color = when {
                    row.isCallToAction -> MaterialTheme.colorScheme.primary
                    row.isDangerAction -> MaterialTheme.colorScheme.error
                    else -> Color.Unspecified
                },
                maxLines = readableLines(ROW_LINES),
                overflow = TextOverflow.Ellipsis,
            )
            RowMeta(row)
        }
    }
    val padded = modifier.fillMaxWidth().heightIn(min = 56.dp).padding(horizontal = 16.dp, vertical = 10.dp)
    if (large) {
        Column(padded, verticalArrangement = Arrangement.spacedBy(8.dp, Alignment.CenterVertically)) {
            lead?.invoke()
            texts(Modifier)
        }
    } else {
        Row(padded, horizontalArrangement = Arrangement.spacedBy(16.dp), verticalAlignment = Alignment.CenterVertically) {
            lead?.invoke()
            texts(Modifier.weight(1f))
        }
    }
}

/** Under the title: the detail, the subtitle, the badge, and the people at the end, on a line of their own when they do not fit. */
@Composable
private fun RowMeta(row: TabScreen.Row) {
    val hasText = row.detail != null || row.subtitle != null
    if (!hasText && row.badge == null && row.people.isEmpty()) return
    val facts = @Composable {
        FlowRow(
            horizontalArrangement = Arrangement.spacedBy(8.dp),
            verticalArrangement = Arrangement.spacedBy(4.dp),
            itemVerticalAlignment = Alignment.CenterVertically,
        ) {
            if (hasText) {
                Text(
                    metaText(row.detail, row.subtitle),
                    textAlign = rowStart(),
                    style = MaterialTheme.typography.bodyMedium.ownDirection(),
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    // A state or an error is told in full.
                    maxLines = if (row.isStatusLine) Int.MAX_VALUE else readableLines(ROW_LINES),
                    overflow = TextOverflow.Ellipsis,
                )
            }
            row.badge?.let { TabBadgeView(it) }
        }
    }
    if (row.people.isEmpty()) {
        facts()
    } else if (isLargeText()) {
        facts()
        PeopleChips(row.people)
    } else {
        val hasFacts = hasText || row.badge != null
        FlowRow(
            Modifier.fillMaxWidth(),
            horizontalArrangement = if (hasFacts) Arrangement.SpaceBetween else Arrangement.End,
            verticalArrangement = Arrangement.spacedBy(6.dp),
            itemVerticalAlignment = Alignment.CenterVertically,
        ) {
            if (hasFacts) Box(Modifier.padding(end = 8.dp)) { facts() }
            PeopleChips(row.people)
        }
    }
}

/**
 * «detail · subtitle», each isolated: a time next to an Arabic line keeps its own direction. No line starts with a dot,
 * neither this one nor one the module put between the parts of its subtitle: the space before it does not break.
 */
internal fun metaText(detail: String?, subtitle: String?) = buildAnnotatedString {
    val parts = subtitle?.let(::withDotsKept)
    if (detail != null) withStyle(SpanStyle(fontWeight = FontWeight.Medium)) { append(if (parts != null) isolated(detail) else detail) }
    if (detail != null && parts != null) append(META_DOT)
    if (parts != null) append(if (detail != null) isolated(parts) else parts)
}

/** « · » with a no-break space before the dot. */
private val META_DOT = "${Char(0xA0)}· "

/** [text] whose dots between parts stay at the end of a line, never at the start of the next. */
internal fun withDotsKept(text: String): String = text.replace(" · ", META_DOT)

/** [text] between FIRST STRONG ISOLATE and POP DIRECTIONAL ISOLATE. */
private fun isolated(text: String): String = "${Char(0x2068)}$text${Char(0x2069)}"

/** «Show all (N)» under the first rows of a folded section, in line with their titles: the section's own page. */
@Composable
internal fun ShowAllRow(section: TabScreen.Section, column: LeadColumn?, open: () -> Unit) {
    Row(
        Modifier
            .fillMaxWidth()
            .clickable(role = Role.Button, onClick = open)
            .semantics { testTag = "showAll.${section.id}" }
            .heightIn(min = 56.dp)
            .padding(horizontal = 16.dp, vertical = 10.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        if (column != null && !isLargeText()) Spacer(Modifier.width(column.side.scaled() + 16.dp))
        Text(
            stringResource(R.string.ios_tabs_section_show_all, section.rows.size),
            modifier = Modifier.weight(1f),
            style = MaterialTheme.typography.bodyLarge,
            color = MaterialTheme.colorScheme.primary,
        )
        Chevron()
    }
}
