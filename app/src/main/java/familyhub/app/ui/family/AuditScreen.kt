package familyhub.app.ui.family

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.text.selection.SelectionContainer
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.ListItem
import androidx.compose.material3.ListItemDefaults
import androidx.compose.material3.LocalTextStyle
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TopAppBar
import androidx.compose.material3.pulltorefresh.PullToRefreshBox
import androidx.compose.material3.rememberModalBottomSheetState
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
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.LocalLayoutDirection
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextDirection
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.unit.dp
import familyhub.app.R
import familyhub.app.model.ActiveHub
import familyhub.app.model.AuditDay
import familyhub.app.model.AuditModel
import familyhub.app.model.AuditScope
import familyhub.app.theme.FamilyHubTheme
import familyhub.app.ui.AppFormat
import familyhub.app.ui.BarTitle
import familyhub.app.ui.onboarding.errorText
import familyhub.app.ui.readableLines
import familyhub.hubkit.client.HubError
import familyhub.hubkit.client.HubErrorCode
import familyhub.hubkit.models.AuditEntry
import java.util.Locale
import kotlinx.coroutines.launch

/**
 * F11 «Family log» / «My activity» (and A13 «Hub log»): the log, newest first, grouped by day, 50 entries at a time
 * (`AuditView` of `fh:ios/FamilyHub/UI/Family/AuditView.swift`, family-hub v1.11.0). Reads when it opens, on a pull and
 * whenever the hub answers again.
 */
@Composable
fun AuditScreen(hub: ActiveHub, scope: AuditScope, back: () -> Unit, modifier: Modifier = Modifier) {
    val model = remember(hub, scope) { AuditModel(hub, scope) }
    LaunchedEffect(model, hub.refreshEpoch) { model.load() }
    AuditContent(model, back, modifier)
}

/** F11 drawn from [model]; [AuditScreen] reads, and a test or a preview holds the model in the state it wants. */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun AuditContent(model: AuditModel, back: () -> Unit, modifier: Modifier = Modifier) {
    val scope = rememberCoroutineScope()
    val locale = LocalConfiguration.current.locales[0]
    var pulling by remember { mutableStateOf(false) }
    // The entry the sheet shows, by its id: it stays across a rotation.
    var openedId: String? by rememberSaveable { mutableStateOf(null) }
    val opened = model.entries?.firstOrNull { it.id == openedId }
    PageBack(back)
    Scaffold(
        modifier = modifier,
        topBar = {
            TopAppBar(
                title = { BarTitle(stringResource(model.title)) },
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
            val entries = model.entries
            val loadError = model.loadError
            when {
                entries == null && loadError != null ->
                    Column(Modifier.fillMaxSize().verticalScroll(rememberScrollState())) {
                        CompactError(loadError, retry = { scope.launch { model.load() } })
                    }
                entries == null -> Column(Modifier.fillMaxSize().verticalScroll(rememberScrollState())) { PlaceholderRows() }
                entries.isEmpty() -> EmptyLog(model)
                else -> LogList(model, locale, open = { openedId = it.id })
            }
        }
    }
    if (opened != null) {
        AuditEntrySheet(opened, who = model.who(opened) ?: stringResource(R.string.audit_system), locale, dismiss = { openedId = null })
    }
}

@Composable
private fun EmptyLog(model: AuditModel) {
    Column(
        Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(32.dp),
        verticalArrangement = Arrangement.spacedBy(8.dp, Alignment.CenterVertically),
        horizontalAlignment = Alignment.CenterHorizontally,
    ) {
        if (model.isMine) IntroText()
        Icon(
            painterResource(R.drawable.ic_history),
            contentDescription = null,
            modifier = Modifier.size(48.dp),
            tint = MaterialTheme.colorScheme.onSurfaceVariant,
        )
        Text(stringResource(R.string.audit_empty_title), style = MaterialTheme.typography.titleMedium, textAlign = TextAlign.Center)
        Text(
            stringResource(model.emptyText),
            style = MaterialTheme.typography.bodyMedium,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
            textAlign = TextAlign.Center,
        )
    }
}

@Composable
private fun IntroText() {
    Text(
        stringResource(R.string.audit_mine_intro),
        modifier = Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 12.dp),
        style = MaterialTheme.typography.bodyMedium,
        color = MaterialTheme.colorScheme.onSurfaceVariant,
    )
}

@Composable
private fun LogList(model: AuditModel, locale: Locale, open: (AuditEntry) -> Unit) {
    val scope = rememberCoroutineScope()
    val groups = model.groups()
    LazyColumn(Modifier.fillMaxSize().navigationBarsPadding(), contentPadding = PaddingValues(bottom = 16.dp)) {
        if (model.isMine) item(key = "intro") { IntroText() }
        groups.forEachIndexed { index, group ->
            // By position: entries out of order around a midnight may open the same date twice.
            item(key = "day-$index") {
                Text(
                    dayText(group.day, locale),
                    modifier = Modifier.padding(start = 32.dp, top = 16.dp, bottom = 8.dp).semantics { heading() },
                    style = MaterialTheme.typography.titleSmall,
                    color = MaterialTheme.colorScheme.primary,
                )
            }
            items(group.entries, key = { it.id }) { entry -> EntryRow(model, entry, locale, open) }
        }
        if (model.hasMore) {
            item(key = "more") {
                Column(Modifier.fillMaxWidth(), horizontalAlignment = Alignment.CenterHorizontally) {
                    TextButton(onClick = { scope.launch { model.loadMore() } }, enabled = !model.loadingMore) {
                        if (model.loadingMore) {
                            CircularProgressIndicator(Modifier.size(20.dp), strokeWidth = 2.dp)
                        } else {
                            Text(stringResource(R.string.audit_more))
                        }
                    }
                    model.moreError?.let { error ->
                        Text(
                            errorText((error as? HubError)?.code ?: HubErrorCode.Internal),
                            modifier = Modifier.padding(horizontal = 16.dp),
                            style = MaterialTheme.typography.bodySmall,
                            color = FamilyHubTheme.colors.dangerText,
                            textAlign = TextAlign.Center,
                        )
                    }
                }
            }
        }
    }
}

@Composable
private fun dayText(day: AuditDay, locale: Locale): String = when (day) {
    AuditDay.Today -> stringResource(R.string.audit_today)
    AuditDay.Yesterday -> stringResource(R.string.audit_yesterday)
    is AuditDay.On -> AppFormat.day(day.noon, locale)
}

/** The log's words for an action; an action this app does not know is shown as it is. */
@Composable
fun auditWords(action: String): String = AuditModel.words(action)?.let { stringResource(it) } ?: action

@Composable
private fun EntryRow(model: AuditModel, entry: AuditEntry, locale: Locale, open: (AuditEntry) -> Unit) {
    val look = AuditModel.look(entry.action)
    val who = model.who(entry) ?: stringResource(R.string.audit_system)
    val rtl = LocalLayoutDirection.current == LayoutDirection.Rtl
    ListItem(
        headlineContent = { Text(auditWords(entry.action)) },
        supportingContent = {
            Text(
                factsLine(rtl, who, AppFormat.time(entry.at, locale), entry.target),
                style = if (rtl) LocalTextStyle.current.copy(textDirection = TextDirection.Rtl) else LocalTextStyle.current,
                maxLines = readableLines(1),
                overflow = TextOverflow.Ellipsis,
            )
        },
        leadingContent = { IconTile(look.icon, look.color.color()) },
        trailingContent = { Chevron() },
        modifier = Modifier.clickableUnless(false) { open(entry) },
        colors = ListItemDefaults.colors(containerColor = Color.Transparent),
    )
}

/**
 * [AppFormat.join] of a row's facts. Right to left the name and the target are isolated, or a Latin or Cyrillic name takes
 * the half-day mark away from its time and turns the line around. The time stays bare: it is written in the interface
 * language, and isolated Android draws its mark on the wrong side.
 */
private fun factsLine(rtl: Boolean, who: String, time: String, target: String?): String {
    fun isolated(part: String?) =
        if (rtl) part?.takeIf { it.isNotEmpty() }?.let { "$FIRST_STRONG_ISOLATE$it$POP_ISOLATE" } else part
    return AppFormat.join(isolated(who), time, isolated(target))
}

private const val FIRST_STRONG_ISOLATE = '\u2068'
private const val POP_ISOLATE = '\u2069'

/** An entry in full (a sheet): who, when, target, address, the event's name and its details. */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun AuditEntrySheet(entry: AuditEntry, who: String, locale: Locale, dismiss: () -> Unit) {
    ModalBottomSheet(onDismissRequest = dismiss, sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true)) {
        Column(Modifier.fillMaxWidth().verticalScroll(rememberScrollState()).navigationBarsPadding().padding(bottom = 16.dp)) {
            // Side by side by their own widths: «Close» grows with the font and must not lie over the title.
            Row(Modifier.fillMaxWidth().padding(horizontal = 24.dp, vertical = 8.dp)) {
                Text(
                    auditWords(entry.action),
                    style = MaterialTheme.typography.titleLarge,
                    modifier = Modifier.weight(1f).semantics { heading() },
                )
                TextButton(onClick = dismiss) { Text(stringResource(R.string.common_close)) }
            }
            Field(stringResource(R.string.audit_who), who)
            Field(stringResource(R.string.audit_when), AppFormat.dateTime(entry.at, locale))
            entry.target?.takeIf { it.isNotEmpty() }?.let { Field(stringResource(R.string.audit_target), it, mono = true) }
            entry.ip?.takeIf { it.isNotEmpty() }?.let { Field(stringResource(R.string.audit_ip), it, mono = true) }
            Field(stringResource(R.string.audit_action), entry.action, mono = true)
            if (entry.detail.isNotEmpty()) {
                HorizontalDivider(Modifier.padding(vertical = 8.dp))
                Text(
                    stringResource(R.string.audit_detail),
                    modifier = Modifier.padding(start = 24.dp, top = 8.dp, bottom = 4.dp).semantics { heading() },
                    style = MaterialTheme.typography.titleSmall,
                    color = MaterialTheme.colorScheme.primary,
                )
                entry.detail.entries.sortedBy { it.key }.forEach { (key, value) -> Field(key, value, monoLabel = true) }
            }
        }
    }
}

/** A label with its value under it; the value may be selected and copied. */
@Composable
private fun Field(label: String, value: String, mono: Boolean = false, monoLabel: Boolean = false) {
    // The label and its value are one element for a screen reader.
    Column(Modifier.fillMaxWidth().semantics(mergeDescendants = true) {}.padding(horizontal = 24.dp, vertical = 6.dp)) {
        Text(
            label,
            style = MaterialTheme.typography.labelMedium,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
            fontFamily = if (monoLabel) FontFamily.Monospace else null,
        )
        SelectionContainer {
            Text(value, style = MaterialTheme.typography.bodyLarge, fontFamily = if (mono) FontFamily.Monospace else null)
        }
    }
}
