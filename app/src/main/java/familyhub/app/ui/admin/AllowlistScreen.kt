package familyhub.app.ui.admin

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.selection.SelectionContainer
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Scaffold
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
import androidx.compose.ui.platform.LocalLayoutDirection
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.unit.dp
import familyhub.app.R
import familyhub.app.model.ActiveHub
import familyhub.app.model.AdminStore
import familyhub.app.model.AllowEntry
import familyhub.app.theme.FamilyHubTheme
import familyhub.app.ui.BarTitle
import familyhub.app.ui.family.CompactError
import familyhub.app.ui.family.PageBack
import familyhub.app.ui.family.PlaceholderRows
import familyhub.app.ui.family.Section
import familyhub.app.ui.leftToRight
import kotlinx.coroutines.launch

/**
 * A12 «Allowed repositories», read only: only the server changes the list (`AllowlistView` of
 * `fh:ios/FamilyHub/UI/Admin/AdminSystem.swift`, family-hub v1.16.0).
 */
@Composable
fun AllowlistScreen(hub: ActiveHub, store: AdminStore, back: () -> Unit, modifier: Modifier = Modifier) {
    LaunchedEffect(store, hub.refreshEpoch) { store.refreshAllowlist() }
    AllowlistContent(store, back, modifier)
}

/** A12 drawn from [store]; [AllowlistScreen] reads, and a test holds the store in the state it wants. */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun AllowlistContent(store: AdminStore, back: () -> Unit, modifier: Modifier = Modifier) {
    val scope = rememberCoroutineScope()
    var pulling by remember { mutableStateOf(false) }
    PageBack(back)
    Scaffold(
        modifier = modifier,
        topBar = {
            TopAppBar(
                title = { BarTitle(stringResource(R.string.allowlist_title)) },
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
                        store.refreshAllowlist()
                    } finally {
                        pulling = false
                    }
                }
            },
            modifier = Modifier.padding(padding).fillMaxSize(),
        ) {
            Column(Modifier.fillMaxSize().verticalScroll(rememberScrollState()).navigationBarsPadding().padding(bottom = 16.dp)) {
                val allowlist = store.allowlist
                val error = store.allowlistError
                when {
                    allowlist != null && allowlist.patterns.isEmpty() -> EmptyAllowlist()
                    allowlist != null -> {
                        Section {
                            allowlist.patterns.forEach { AllowRow(AllowEntry(it)) }
                        }
                        Footer(Modifier.padding(horizontal = 32.dp, vertical = 8.dp))
                    }
                    error != null -> Section { CompactError(error, retry = { scope.launch { store.refreshAllowlist() } }) }
                    else -> Section { PlaceholderRows() }
                }
            }
        }
    }
}

@Composable
private fun EmptyAllowlist() {
    Column(
        Modifier.fillMaxWidth().semantics(mergeDescendants = true) {}.padding(32.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        Icon(
            painterResource(R.drawable.ic_check_circle),
            contentDescription = null,
            tint = MaterialTheme.colorScheme.onSurfaceVariant,
        )
        Text(stringResource(R.string.allowlist_empty), style = MaterialTheme.typography.titleMedium, textAlign = TextAlign.Center)
        Footer(textAlign = TextAlign.Center)
    }
}

/** A repository: its name, the branches it may be installed from, and a warning for «any repository of an owner». */
@Composable
private fun AllowRow(entry: AllowEntry) {
    // A repository reads left to right in every language, and still lines up with the row's other words.
    val start = if (LocalLayoutDirection.current == LayoutDirection.Rtl) TextAlign.Right else TextAlign.Left
    Column(
        Modifier.fillMaxWidth().semantics(mergeDescendants = true) {}.padding(horizontal = 16.dp, vertical = 10.dp),
        verticalArrangement = Arrangement.spacedBy(6.dp),
    ) {
        Text(
            entry.repo,
            modifier = Modifier.fillMaxWidth(),
            style = MaterialTheme.typography.bodyLarge.copy(fontFamily = FontFamily.Monospace).leftToRight(),
            textAlign = start,
        )
        if (entry.refs.isEmpty()) {
            Text(
                stringResource(R.string.allowlist_default_ref),
                style = MaterialTheme.typography.bodyMedium,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
        } else {
            FlowRow(horizontalArrangement = Arrangement.spacedBy(6.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                Text(
                    stringResource(R.string.allowlist_refs),
                    style = MaterialTheme.typography.bodyMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
                entry.refs.forEach { ref ->
                    Text(
                        ref,
                        modifier = Modifier
                            .background(MaterialTheme.colorScheme.onSurface.copy(alpha = CHIP_ALPHA), RoundedCornerShape(5.dp))
                            .padding(horizontal = 6.dp),
                        style = MaterialTheme.typography.bodySmall.copy(fontFamily = FontFamily.Monospace).leftToRight(),
                    )
                }
            }
        }
        if (entry.wildcard) {
            Text(
                stringResource(R.string.allowlist_wildcard),
                style = MaterialTheme.typography.bodySmall,
                color = FamilyHubTheme.colors.warningText,
            )
        }
    }
}

private const val CHIP_ALPHA = 0.08f

/** How the list is changed: the server's command, with its `code` parts in monospace. */
@Composable
private fun Footer(modifier: Modifier = Modifier, textAlign: TextAlign? = null) {
    // The text holds the server's command, which the person copies from here.
    val rtl = LocalLayoutDirection.current == LayoutDirection.Rtl
    SelectionContainer(modifier) {
        Text(
            codeSpans(stringResource(R.string.allowlist_footer_refs), rtl),
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
            textAlign = textAlign,
        )
    }
}
