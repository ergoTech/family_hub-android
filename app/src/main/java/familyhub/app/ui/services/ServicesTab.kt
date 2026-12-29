package familyhub.app.ui.services

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Button
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.LocalTextStyle
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Scaffold
import androidx.compose.material3.SnackbarHost
import androidx.compose.material3.SnackbarHostState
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
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import familyhub.app.R
import familyhub.app.model.ActiveHub
import familyhub.app.model.ModuleIconStore
import familyhub.app.model.ServiceCard
import familyhub.app.model.ServicesEmpty
import familyhub.app.model.ServicesModel
import familyhub.app.theme.FamilyHubTheme
import familyhub.app.ui.AdaptiveListItem
import familyhub.app.ui.BarTitle
import familyhub.app.ui.family.CompactError
import familyhub.app.ui.family.ErrorDialog
import familyhub.app.ui.family.PlaceholderRows
import familyhub.app.ui.family.Section
import familyhub.app.ui.ownDirection
import familyhub.app.ui.readableLines
import familyhub.app.ui.success
import familyhub.app.ui.warning
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.launch

/**
 * The Services tab's root (C1): the family's services as rows (tile, name, description, status), each opening its page
 * (C2); the services the person can only leave; the empty and error states; pull to refresh
 * (`fh:ios/FamilyHub/UI/Services/ServicesTab.swift`, family-hub v1.11.0); under them, for a person with at least two of
 * them, the "all in one" connector (v1.17.1). The shell keeps the [model] across the tab's screens; the root reads the hub
 * when it is shown and when the hub answers again.
 */
@Composable
fun ServicesRoot(
    hub: ActiveHub,
    model: ServicesModel,
    open: (String) -> Unit,
    openBundle: () -> Unit,
    install: () -> Unit,
    modifier: Modifier = Modifier,
) {
    LaunchedEffect(model, hub.refreshEpoch) { model.load() }
    ServicesScreen(hub, model, open, install, modifier, openBundle)
}

/** C1 drawn from [model]; [ServicesRoot] reads, and a test or a preview holds the model in the state it wants. */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun ServicesScreen(
    hub: ActiveHub,
    model: ServicesModel,
    open: (String) -> Unit,
    install: () -> Unit,
    modifier: Modifier = Modifier,
    openBundle: () -> Unit = {},
) {
    val scope = rememberCoroutineScope()
    val snackbar = remember { SnackbarHostState() }
    var pulling by remember { mutableStateOf(false) }
    FlashSnackbar(model, snackbar)
    Scaffold(
        modifier = modifier,
        topBar = { TopAppBar(title = { BarTitle(stringResource(R.string.connect_title)) }) },
        snackbarHost = { SnackbarHost(snackbar) },
    ) { padding ->
        PullToRefreshBox(
            isRefreshing = pulling,
            onRefresh = {
                pulling = true
                scope.launch {
                    try {
                        model.refresh(hub)
                    } finally {
                        pulling = false
                    }
                }
            },
            modifier = Modifier.padding(padding).fillMaxSize(),
        ) {
            ServicesContent(hub, model, open, openBundle, install, retry = { scope.launch { model.load(force = true) } })
        }
    }
    model.error?.let { ErrorDialog(it, dismiss = { model.error = null }) }
}

/** Reads the services and the icons again, and the tab bar after them (`ServicesList.refresh`). */
private suspend fun ServicesModel.refresh(hub: ActiveHub) {
    coroutineScope {
        launch { load(force = true) }
        launch { ModuleIconStore.of(hub).loadList(force = true) }
    }
    hub.refreshBadges()
}

@Composable
private fun ServicesContent(
    hub: ActiveHub,
    model: ServicesModel,
    open: (String) -> Unit,
    openBundle: () -> Unit,
    install: () -> Unit,
    retry: () -> Unit,
) {
    val account = model.account
    val error = model.loadError
    when {
        account == null && error != null -> Column(Modifier.fillMaxSize().verticalScroll(rememberScrollState())) {
            CompactError(error, retry)
        }
        account == null -> Column(Modifier.fillMaxSize().verticalScroll(rememberScrollState())) { PlaceholderRows() }
        model.cards.isEmpty() -> ServicesEmptyView(model.empty, install)
        else -> Column(Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(bottom = 16.dp)) {
            Text(
                if (model.showsBundle) {
                    // The connector's name never breaks across lines.
                    stringResource(R.string.ios_bundle_intro, stringResource(R.string.ios_bundle_title).replace(' ', Typography.nbsp))
                } else {
                    stringResource(R.string.connect_intro)
                },
                modifier = Modifier.padding(horizontal = 32.dp, vertical = 8.dp),
                style = MaterialTheme.typography.bodyMedium,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
            Section {
                model.cards.forEach { card -> ServiceRow(hub, card, model, onClick = { open(card.id) }) }
            }
            if (model.showsBundle) BundleSection(openBundle)
        }
    }
}

/** C1's empty state: the words by who looks, and the superadmin's «Install a module». */
@Composable
fun ServicesEmptyView(empty: ServicesEmpty, install: () -> Unit, modifier: Modifier = Modifier) {
    Column(
        modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(horizontal = 32.dp, vertical = 80.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        Icon(
            painterResource(R.drawable.ic_tab_services),
            contentDescription = null,
            tint = MaterialTheme.colorScheme.onSurfaceVariant,
            modifier = Modifier.padding(bottom = 4.dp),
        )
        Text(stringResource(R.string.connect_empty_title), style = MaterialTheme.typography.titleLarge, textAlign = TextAlign.Center)
        Text(
            stringResource(empty.text),
            style = MaterialTheme.typography.bodyMedium,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
            textAlign = TextAlign.Center,
        )
        if (empty == ServicesEmpty.Admin) {
            Button(onClick = install) { Text(stringResource(R.string.connect_empty_install)) }
        }
    }
}

/**
 * A service's row: its tile (dimmed when off), name, description and why it is unwell, and its status capsule; a service
 * the person can only leave says why it is there, without a status.
 */
@Composable
fun ServiceRow(hub: ActiveHub, card: ServiceCard, model: ServicesModel, onClick: () -> Unit) {
    val look = model.look(card)
    val detail = model.detail(card)
    AdaptiveListItem(
        headlineContent = { Text(card.name(hub.language()), style = MaterialTheme.typography.titleMedium) },
        supportingContent = {
            Column {
                val leaving = card.leaving
                if (card.isBare && leaving != null) {
                    Text(stringResource(if (leaving.hidden) R.string.connect_leaving_hidden else R.string.connect_leaving_off))
                } else if (card.description.isNotEmpty()) {
                    Text(
                        card.description,
                        style = LocalTextStyle.current.ownDirection(),
                        maxLines = readableLines(1),
                        overflow = TextOverflow.Ellipsis,
                    )
                }
                if (detail != null) Text(detail, color = FamilyHubTheme.colors.warningText, style = MaterialTheme.typography.bodySmall)
            }
        },
        leadingContent = { ModuleTile(hub, card.id, dimmed = !card.enabled) },
        trailingContent = look?.let { { StatusCapsule(it) } },
        modifier = Modifier.fillMaxWidth().clickable(role = Role.Button, onClick = onClick),
    )
}

/**
 * Says what the last action did (a revoked connection, a sign-out) once, and takes it from the model. [leavesPage]: the
 * page that shows this is about to go (a bare card's page after the sign-out), so the news is left for the list under it.
 */
@Composable
fun FlashSnackbar(model: ServicesModel, snackbar: SnackbarHostState, leavesPage: (ServicesModel.Flash) -> Boolean = { false }) {
    val scope = rememberCoroutineScope()
    val haptic = LocalHapticFeedback.current
    val flash = model.flash?.takeUnless(leavesPage)
    val text = when (flash) {
        is ServicesModel.Flash.Revoked -> stringResource(R.string.connect_revoked, flash.name)
        is ServicesModel.Flash.SiteRevoked -> stringResource(R.string.connect_site_revoked, flash.name)
        is ServicesModel.Flash.SignedOut -> stringResource(R.string.setup_signout_done, flash.name)
        ServicesModel.Flash.SetupSaved -> stringResource(R.string.setup_saved)
        is ServicesModel.Flash.SetupReset -> stringResource(R.string.setup_reset_done, flash.name)
        null -> null
    }
    LaunchedEffect(flash) {
        if (flash != null && text != null) {
            model.consumeFlash(flash)
            when (flash) {
                is ServicesModel.Flash.Revoked, is ServicesModel.Flash.SiteRevoked, is ServicesModel.Flash.SignedOut ->
                    haptic.warning()
                ServicesModel.Flash.SetupSaved, is ServicesModel.Flash.SetupReset -> haptic.success()
            }
            // Not in this effect: consuming the flash changes its key, which would cancel the snackbar at once.
            scope.launch { snackbar.showSnackbar(text) }
        }
    }
}
