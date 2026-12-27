package familyhub.app.ui.tabs

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.consumeWindowInsets
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.Text
import androidx.compose.material3.TextField
import androidx.compose.material3.TextFieldDefaults
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.hintText
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.testTag
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import familyhub.app.R
import familyhub.app.model.ActiveHub
import familyhub.app.model.ModuleTabModel
import familyhub.app.model.TabScreen
import familyhub.app.theme.FamilyHubTheme
import familyhub.app.ui.ownDirection

/**
 * A section's own page, behind «Show all (N)» and the magnifier of its header (`fh:docs/CONTRACT.md`, "Previews and
 * section pages" and "Section search"; `fh:ios/FamilyHub/UI/ModuleTabs/SectionPageView.swift`, family-hub v1.22.0): every
 * row of the section, drawn from the tab's own document, so its reads and its actions show here too, under a search field
 * that filters on the device.
 *
 * @param searching the page opens with its search focused, once.
 */
@Composable
internal fun SectionPageScreen(
    hub: ActiveHub,
    model: ModuleTabModel,
    section: String,
    icon: Int,
    openRow: (TabScreen.Row) -> Unit,
    back: () -> Unit,
    modifier: Modifier = Modifier,
    searching: Boolean = false,
) {
    val snackbar = remember { SnackbarHostState() }
    // Not again after a rotation or a way back from a row's page.
    var focuses by rememberSaveable { mutableStateOf(searching) }
    var query by rememberSaveable { mutableStateOf("") }
    ModuleTabReads(hub, model)
    ModuleTabFlash(model, snackbar)
    val screen = model.screen
    val shown = screen?.sections?.firstOrNull { it.id == section }
    ModuleScaffold(shown?.header ?: screen?.title ?: model.label, back, snackbar, modifier) { padding ->
        Column(Modifier.padding(padding).consumeWindowInsets(padding).imePadding().fillMaxSize()) {
            if (shown != null) {
                SearchField(
                    query, shown.search?.placeholder ?: stringResource(R.string.ios_tabs_search),
                    focuses, onFocused = { focuses = false }, onChange = { query = it },
                )
            }
            RefreshBox({ model.load(force = true, byHand = true) }, Modifier.weight(1f).fillMaxWidth()) {
                when {
                    shown != null -> SectionRows(shown, query, model, openRow)
                    screen == null -> TabUnread(model)
                    // The module's new document dropped the section.
                    else -> TabEmptyView(null, icon)
                }
            }
        }
    }
    ModuleTabDialogs(model, snackbar)
}

@Composable
private fun SectionRows(section: TabScreen.Section, query: String, model: ModuleTabModel, openRow: (TabScreen.Row) -> Unit) {
    val rows = remember(section, query) { section.rowsMatching(query) }
    val column = LeadColumn.of(section)
    val card = FamilyHubTheme.colors.surface1
    // While the search filters, how many rows match stands in place of the footer.
    val found = if (query.isBlank() || rows.isEmpty()) {
        null
    } else {
        stringResource(R.string.ios_tabs_search_found, rows.size, section.rows.size)
    }
    val footer = if (query.isBlank()) section.footer else found
    LazyColumn(
        Modifier.fillMaxSize().semantics { testTag = "sectionPage.${section.id}" },
        contentPadding = PaddingValues(start = 16.dp, end = 16.dp, top = 12.dp, bottom = 16.dp),
    ) {
        itemsIndexed(rows, key = { _, row -> row.id }) { index, row ->
            val top = if (index == 0) CARD_CORNER else 0.dp
            val bottom = if (index == rows.lastIndex) CARD_CORNER else 0.dp
            Box(Modifier.clip(RoundedCornerShape(top, top, bottom, bottom)).background(card)) {
                TabRowItem(row, model, column, openRow)
            }
        }
        if (rows.isEmpty()) {
            item {
                Text(
                    stringResource(if (section.rows.isEmpty()) R.string.ios_tabs_empty_title else R.string.ios_tabs_section_search_none),
                    modifier = Modifier.fillMaxWidth().padding(32.dp).semantics { liveRegion = LiveRegionMode.Polite },
                    style = MaterialTheme.typography.titleMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    textAlign = TextAlign.Center,
                )
            }
        }
        if (footer != null) {
            item {
                Text(
                    footer,
                    modifier = Modifier.padding(start = 16.dp, end = 16.dp, top = 8.dp).semantics {
                        testTag = if (found == null) "sectionPage.footer" else "sectionPage.found"
                        if (found != null) liveRegion = LiveRegionMode.Polite
                    },
                    style = MaterialTheme.typography.bodySmall.ownDirection(),
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
        }
    }
}

/** The search over the section's rows; [search] is its name. It takes the focus when [focuses], and says so. */
@Composable
private fun SearchField(query: String, search: String, focuses: Boolean, onFocused: () -> Unit, onChange: (String) -> Unit) {
    val focus = LocalFocusManager.current
    val requester = remember { FocusRequester() }
    LaunchedEffect(focuses) {
        if (focuses) {
            requester.requestFocus()
            onFocused()
        }
    }
    TextField(
        value = query,
        onValueChange = onChange,
        modifier = Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 8.dp).focusRequester(requester).semantics {
            testTag = "section.search"
            // The placeholder goes once something is typed; the field keeps its name.
            hintText = search
        },
        textStyle = MaterialTheme.typography.bodyLarge.ownDirection(),
        placeholder = { Text(search) },
        leadingIcon = { Icon(painterResource(R.drawable.ic_search), contentDescription = null) },
        trailingIcon = if (query.isEmpty()) {
            null
        } else {
            {
                IconButton(onClick = { onChange("") }) {
                    Icon(painterResource(R.drawable.ic_close), contentDescription = stringResource(R.string.android_search_clear))
                }
            }
        },
        singleLine = true,
        shape = CircleShape,
        keyboardOptions = KeyboardOptions(imeAction = ImeAction.Search),
        keyboardActions = KeyboardActions(onSearch = { focus.clearFocus() }),
        colors = TextFieldDefaults.colors(
            focusedContainerColor = FamilyHubTheme.colors.surface1,
            unfocusedContainerColor = FamilyHubTheme.colors.surface1,
            focusedIndicatorColor = Color.Transparent,
            unfocusedIndicatorColor = Color.Transparent,
        ),
    )
}

/** The corner of the card a section's rows are on, as `Section` draws it. */
private val CARD_CORNER = 16.dp
