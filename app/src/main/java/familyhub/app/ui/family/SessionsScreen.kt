package familyhub.app.ui.family

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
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
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TopAppBar
import androidx.compose.material3.pulltorefresh.PullToRefreshBox
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.buildAnnotatedString
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.withStyle
import androidx.compose.ui.unit.dp
import familyhub.app.R
import familyhub.app.model.ActionDroppedException
import familyhub.app.model.ActiveHub
import familyhub.app.model.SessionsModel
import familyhub.app.theme.FamilyHubTheme
import familyhub.app.ui.AdaptiveListItem
import familyhub.app.ui.AppFormat
import familyhub.app.ui.BarTitle
import familyhub.app.ui.DialogText
import familyhub.app.ui.warning
import familyhub.hubkit.client.HubError
import familyhub.hubkit.client.HubErrorCode
import familyhub.hubkit.icons.TileColor
import familyhub.hubkit.models.SessionInfo
import familyhub.hubkit.models.SessionKind
import java.time.Instant
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch

/**
 * F8 «Where you're signed in»: this device first, then the others by recent use, each with «Sign out»
 * (`SessionsView` of `fh:ios/FamilyHub/UI/Family/SessionsView.swift`, family-hub v1.11.0). Reads the sessions when it
 * opens, on a pull and whenever the hub answers again.
 *
 * @param onChange something the Family tab's root counts changed: it reads again when it is back.
 */
@Composable
fun SessionsScreen(hub: ActiveHub, onChange: () -> Unit, back: () -> Unit, modifier: Modifier = Modifier) {
    val model = remember(hub) { SessionsModel(hub) }
    LaunchedEffect(model, hub.refreshEpoch) { model.load() }
    SessionsContent(model, onChange, back, modifier)
}

/** F8 drawn from [model]; [SessionsScreen] reads, and a test or a preview holds the model in the state it wants. */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun SessionsContent(model: SessionsModel, onChange: () -> Unit, back: () -> Unit, modifier: Modifier = Modifier) {
    val scope = rememberCoroutineScope()
    val snackbar = remember { SnackbarHostState() }
    val haptic = LocalHapticFeedback.current
    val now by produceState(Instant.now()) {
        while (true) {
            delay(CLOCK_TICK_MS)
            value = Instant.now()
        }
    }
    val locale = LocalConfiguration.current.locales[0]
    // The session the question is about, by its id: it stays across a rotation.
    var endingId: String? by rememberSaveable { mutableStateOf(null) }
    var confirmsOthers by rememberSaveable { mutableStateOf(false) }
    var busy by remember { mutableStateOf(false) }
    var pulling by remember { mutableStateOf(false) }
    var error: Throwable? by remember { mutableStateOf(null) }
    val ending = model.sessions?.firstOrNull { it.id == endingId }
    val endingTitle = ending?.let { sessionTitle(it) }
    val signedOutOthers = stringResource(R.string.sessions_done)
    val signedOutOne = endingTitle?.let { stringResource(R.string.sessions_signout_done, it) }
    PageBack(back)
    Scaffold(
        modifier = modifier,
        topBar = {
            TopAppBar(
                title = { BarTitle(stringResource(R.string.sessions_list_title)) },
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
                        model.load()
                    } finally {
                        pulling = false
                    }
                }
            },
            modifier = Modifier.padding(padding).fillMaxSize(),
        ) {
            Column(Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(bottom = 16.dp)) {
                val sessions = model.sessions
                val loadError = model.loadError
                when {
                    sessions != null -> {
                        Section(footer = stringResource(R.string.sessions_list_footer)) {
                            sessions.forEach { SessionRow(it, now, locale, onSignOut = { endingId = it.id }) }
                        }
                        if (model.hasOthers) {
                            Section(footer = stringResource(R.string.sessions_revoke_footer)) {
                                SignOutOthersRow(busy) { confirmsOthers = true }
                            }
                        }
                    }
                    loadError != null -> Section { CompactError(loadError, retry = { scope.launch { model.load() } }) }
                    else -> Section { PlaceholderRows() }
                }
            }
        }
    }
    if (ending != null) {
        AlertDialog(
            onDismissRequest = { endingId = null },
            title = { Text(stringResource(R.string.sessions_signout_confirm, endingTitle.orEmpty())) },
            text = { DialogText(stringResource(R.string.sessions_signout_text)) },
            confirmButton = {
                TextButton(onClick = {
                    endingId = null
                    scope.launch {
                        try {
                            model.signOut(ending)
                            // Before the snackbar, which suspends until it goes: leaving the page must not lose this.
                            onChange()
                            haptic.warning()
                            signedOutOne?.let { snackbar.showSnackbar(it) }
                        } catch (_: ActionDroppedException) {
                            // Cancelled or no longer wanted: nothing to say.
                        } catch (e: CancellationException) {
                            throw e
                        } catch (e: HubError) {
                            // Ended meanwhile: the list was read again.
                            if (e.code != HubErrorCode.NotFound) error = e
                        } catch (e: Exception) {
                            error = e
                        }
                    }
                }) { Text(stringResource(R.string.sessions_signout), color = FamilyHubTheme.colors.dangerText) }
            },
            dismissButton = { TextButton(onClick = { endingId = null }) { Text(stringResource(R.string.common_cancel)) } },
        )
    }
    if (confirmsOthers) {
        AlertDialog(
            onDismissRequest = { confirmsOthers = false },
            title = { Text(stringResource(R.string.sessions_confirm)) },
            text = { DialogText(stringResource(R.string.sessions_confirm_text)) },
            confirmButton = {
                TextButton(onClick = {
                    confirmsOthers = false
                    scope.launch {
                        busy = true
                        try {
                            model.signOutOthers()
                            onChange()
                            haptic.warning()
                            snackbar.showSnackbar(signedOutOthers)
                        } catch (_: ActionDroppedException) {
                            // Cancelled or no longer wanted: nothing to say.
                        } catch (e: CancellationException) {
                            throw e
                        } catch (e: Exception) {
                            error = e
                        } finally {
                            busy = false
                        }
                    }
                }) { Text(stringResource(R.string.sessions_confirm_action), color = FamilyHubTheme.colors.dangerText) }
            },
            dismissButton = { TextButton(onClick = { confirmsOthers = false }) { Text(stringResource(R.string.common_cancel)) } },
        )
    }
    error?.let { ErrorDialog(it, dismiss = { error = null }) }
}

private const val CLOCK_TICK_MS = 60_000L

/**
 * «Family Hub AI on Android», «Chrome on Mac»; without a client «App on Android» / «Browser on Mac». The hub's English
 * `label` is never shown.
 */
@Composable
fun sessionTitle(session: SessionInfo): String {
    val client = session.client?.takeIf { it.isNotEmpty() }
        ?: stringResource(if (session.kind == SessionKind.App) R.string.sessions_kind_app else R.string.sessions_kind_browser)
    val platform = session.platform?.takeIf { it.isNotEmpty() } ?: return client
    return stringResource(R.string.sessions_label, client, platform)
}

/** The tile of a session by its platform: a phone, a computer or the web. */
fun sessionIcon(session: SessionInfo): Int = when (session.platform) {
    "iPhone", "Android", "iPad" -> R.drawable.ic_phone
    "Mac", "Windows", "Linux", "ChromeOS" -> R.drawable.ic_laptop
    else -> if (session.kind == SessionKind.App) R.drawable.ic_phone else R.drawable.ic_globe
}

@Composable
private fun SessionRow(session: SessionInfo, now: Instant, locale: java.util.Locale, onSignOut: () -> Unit) {
    val title = sessionTitle(session)
    val since = stringResource(R.string.sessions_since, AppFormat.day(session.createdAt, locale))
    AdaptiveListItem(
        headlineContent = { Text(title) },
        supportingContent = {
            if (session.current) {
                // «This device · since Dec 7»: the first words in the accent colour, the rest secondary.
                val accent = MaterialTheme.colorScheme.primary
                val secondary = MaterialTheme.colorScheme.onSurfaceVariant
                Text(
                    buildAnnotatedString {
                        withStyle(SpanStyle(color = accent, fontWeight = FontWeight.SemiBold)) {
                            append(stringResource(R.string.sessions_this))
                        }
                        withStyle(SpanStyle(color = secondary)) { append(" · $since") }
                    },
                )
            } else {
                Text(
                    AppFormat.join(stringResource(R.string.sessions_seen, AppFormat.relative(session.lastSeenAt, now, locale)), since),
                )
            }
        },
        leadingContent = {
            IconTile(sessionIcon(session), (if (session.kind == SessionKind.App) TileColor.Blue else TileColor.Gray).color())
        },
        // This device's session is the app's own: «Sign out» in F1 ends it.
        trailingContent = if (session.current) null else {
            {
                val label = stringResource(R.string.sessions_signout_label, title)
                TextButton(onClick = onSignOut, modifier = Modifier.semanticsLabel(label)) {
                    Text(stringResource(R.string.sessions_signout), color = FamilyHubTheme.colors.dangerText)
                }
            }
        },
    )
}

@Composable
private fun SignOutOthersRow(busy: Boolean, onClick: () -> Unit) {
    ListItem(
        headlineContent = {
            Box(Modifier.fillMaxWidth(), contentAlignment = Alignment.Center) {
                if (busy) {
                    CircularProgressIndicator(Modifier.size(20.dp), strokeWidth = 2.dp)
                } else {
                    Text(
                        stringResource(R.string.sessions_revoke),
                        color = FamilyHubTheme.colors.dangerText,
                        textAlign = TextAlign.Center,
                    )
                }
            }
        },
        modifier = Modifier.fillMaxWidth().clickableUnless(busy, onClick),
        colors = ListItemDefaults.colors(containerColor = Color.Transparent),
    )
}
