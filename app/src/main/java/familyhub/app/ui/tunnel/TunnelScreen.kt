package familyhub.app.ui.tunnel

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.selection.toggleable
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilledTonalButton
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
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.disabled
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import familyhub.app.R
import familyhub.app.model.ActiveHub
import familyhub.app.model.TunnelFootnote
import familyhub.app.model.TunnelLook
import familyhub.app.model.TunnelModel
import familyhub.app.model.TunnelWords
import familyhub.app.model.endedBy
import familyhub.app.model.endedByGeneralKillSwitch
import familyhub.app.model.shownEvents
import familyhub.app.theme.FamilyHubTheme
import familyhub.app.ui.AdaptiveListItem
import familyhub.app.ui.AppFormat
import familyhub.app.ui.BarTitle
import familyhub.app.ui.family.AvatarTile
import familyhub.app.ui.family.Chevron
import familyhub.app.ui.family.CompactError
import familyhub.app.ui.family.IconTile
import familyhub.app.ui.family.PageBack
import familyhub.app.ui.family.PlaceholderRows
import familyhub.app.ui.family.Section
import familyhub.app.ui.family.color
import familyhub.app.ui.isLargeText
import familyhub.app.ui.leftToRight
import familyhub.app.ui.onboarding.PrimaryButton
import familyhub.app.ui.onboarding.QrCamera
import familyhub.app.ui.ownDirection
import familyhub.app.ui.readableLines
import familyhub.app.ui.services.ModuleTile
import familyhub.app.ui.services.TileSize
import familyhub.app.ui.tabs.TabBadgeView
import familyhub.hubkit.icons.TileColor
import familyhub.hubkit.models.TunnelEvent
import familyhub.hubkit.models.TunnelModule
import familyhub.hubkit.models.TunnelModuleUpdate
import familyhub.hubkit.models.TunnelProblem
import familyhub.hubkit.models.TunnelRoute
import familyhub.hubkit.models.TunnelScope
import familyhub.hubkit.models.TunnelSession
import familyhub.hubkit.models.TunnelState
import java.time.Instant
import kotlinx.coroutines.launch

/** Where a tap on the tunnel's page goes. */
class TunnelLinks(
    val openModule: (String) -> Unit,
    val openProfile: () -> Unit,
    val openEvents: () -> Unit,
    val openScan: () -> Unit,
    val back: () -> Unit,
)

/**
 * The tunnel card (`TunnelPage` of `fh:ios/FamilyHub/UI/Tunnel/TunnelPage.swift`, family-hub v1.23.0;
 * `fh:docs/DESIGN.md` §8.12): one page for the family owner's «Family internet» and the superadmin's «Hub tunnel». The
 * same sections; the [scope] changes the words, the modules, the routes (hub: a badge in the module's row with the
 * deployer's words; family: a row per session under its module) and the hub's «Family tunnels with errors».
 */
@Composable
fun TunnelScreen(hub: ActiveHub, scope: TunnelScope, camera: QrCamera, links: TunnelLinks, modifier: Modifier = Modifier) {
    val model = remember(hub, scope) { TunnelModel.of(hub, scope) }
    TunnelReads(hub, model)
    TunnelContent(hub, model, camera, links, rememberTunnelNow(), modifier)
}

/** The page drawn from [model]; [TunnelScreen] reads, and a test holds the model in the state it wants. */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
internal fun TunnelContent(
    hub: ActiveHub,
    model: TunnelModel,
    camera: QrCamera,
    links: TunnelLinks,
    now: Instant,
    modifier: Modifier = Modifier,
) {
    val scope = rememberCoroutineScope()
    val snackbar = remember { SnackbarHostState() }
    var pulling by remember { mutableStateOf(false) }
    val upload = rememberTunnelUpload(model, camera, links.openScan)
    PageBack(links.back)
    Scaffold(
        modifier = modifier,
        topBar = {
            TopAppBar(
                title = { BarTitle(stringResource(model.scope.title)) },
                navigationIcon = {
                    IconButton(onClick = links.back) {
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
            Column(Modifier.fillMaxSize().verticalScroll(rememberScrollState()).navigationBarsPadding().padding(bottom = 16.dp)) {
                val state = model.state
                val loadError = model.loadError
                when {
                    state != null -> Card(hub, model, state, upload, links, now)
                    loadError != null -> Section { CompactError(loadError, retry = { scope.launch { model.load() } }) }
                    else -> Section { PlaceholderRows() }
                }
            }
        }
    }
    TunnelMessages(model, snackbar)
}

@Composable
private fun Card(hub: ActiveHub, model: TunnelModel, state: TunnelState, upload: TunnelUpload, links: TunnelLinks, now: Instant) {
    val family = state.scope == TunnelScope.Family
    if (!state.available) {
        // Only its card, without the intro.
        NoticeCard(
            title = stringResource(R.string.tunnel_unavailable_title),
            text = stringResource(R.string.tunnel_unavailable_text),
            words = state.reason.takeIf { !family && it.isNotEmpty() },
        )
        return
    }
    Text(
        stringResource(if (family) R.string.tunnel_family_intro else R.string.tunnel_hub_intro),
        modifier = Modifier.padding(start = 32.dp, end = 32.dp, top = 8.dp),
        style = MaterialTheme.typography.bodyMedium,
        color = MaterialTheme.colorScheme.onSurfaceVariant,
    )
    val words = rememberTunnelWords()
    if (state.profile == null) {
        UploadCard(words, model.problems, model.uploading, upload)
        return
    }
    StatusCard(words, model, state, upload, links.openProfile, now)
    ModulesSection(hub, words, model, state, links.openModule)
    GeneralSection(words, model, state)
    EventsSection(words, state, links.openEvents, now)
    if (!family && state.broken.isNotEmpty()) BrokenSection(words, model, state)
}

// The upload and notice cards

/** The router on a neutral tile, over the words of an empty card. */
@Composable
private fun NeutralTile() {
    Box(
        Modifier.size(56.dp).clip(RoundedCornerShape(14.dp)).background(FamilyHubTheme.colors.surface3),
        contentAlignment = Alignment.Center,
    ) {
        Icon(
            painterResource(R.drawable.ic_router), contentDescription = null, modifier = Modifier.size(28.dp),
            tint = MaterialTheme.colorScheme.onSurfaceVariant,
        )
    }
}

@Composable
private fun CardTitle(title: String, text: String) {
    NeutralTile()
    Text(
        title,
        modifier = Modifier.padding(top = 12.dp).semantics { heading() },
        style = MaterialTheme.typography.titleMedium,
        textAlign = TextAlign.Center,
    )
    Text(
        text,
        modifier = Modifier.padding(top = 4.dp),
        style = MaterialTheme.typography.bodyMedium,
        color = MaterialTheme.colorScheme.onSurfaceVariant,
        textAlign = TextAlign.Center,
    )
}

/** «Tunnels aren't available»; the hub's card adds the deployer's reason. */
@Composable
private fun NoticeCard(title: String, text: String, words: String?) {
    Section {
        Column(
            Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 24.dp).testTag("tunnel.unavailable"),
            horizontalAlignment = Alignment.CenterHorizontally,
        ) {
            CardTitle(title, text)
            if (words != null) DeployerWords(words, Modifier.padding(top = 6.dp))
        }
    }
}

/** The deployer's own words, for the superadmin: English, from a machine. */
@Composable
private fun DeployerWords(words: String, modifier: Modifier = Modifier) {
    Text(
        words,
        modifier = modifier,
        style = MaterialTheme.typography.bodySmall.leftToRight(),
        color = MaterialTheme.colorScheme.onSurfaceVariant,
        fontFamily = FontFamily.Monospace,
    )
}

/**
 * The empty state's only card: what to do on the router, and the upload. After a refused upload the problems come first
 * and the button under them is the quieter «Upload another profile».
 */
@Composable
private fun UploadCard(words: TunnelWords, problems: List<TunnelProblem>?, busy: Boolean, upload: TunnelUpload) {
    var choosing by remember { mutableStateOf(false) }
    Section(footer = stringResource(R.string.tunnel_empty_footnote)) {
        Column(Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 24.dp), horizontalAlignment = Alignment.CenterHorizontally) {
            CardTitle(stringResource(R.string.tunnel_empty_title), stringResource(R.string.tunnel_empty_text))
            if (problems != null) ProblemsBox(words, problems, Modifier.padding(top = 16.dp))
            Box(Modifier.fillMaxWidth().padding(top = 16.dp)) {
                val button = Modifier.testTag("tunnel.upload")
                if (problems == null) {
                    PrimaryButton(
                        stringResource(R.string.tunnel_upload), onClick = { choosing = true }, modifier = button,
                        icon = R.drawable.ic_upload, busy = busy,
                    )
                } else {
                    FilledTonalButton(
                        onClick = { if (!busy) choosing = true },
                        // Drawn as it was, with its progress; a screen reader hears that it does nothing now.
                        modifier = button.fillMaxWidth().heightIn(min = 52.dp).semantics { if (busy) disabled() },
                    ) {
                        if (busy) SmallProgress() else Icon(painterResource(R.drawable.ic_upload), null, Modifier.size(20.dp))
                        Text(
                            stringResource(R.string.tunnel_upload_another),
                            modifier = Modifier.padding(start = 8.dp),
                            style = MaterialTheme.typography.titleMedium,
                        )
                    }
                }
                TunnelUploadMenu(choosing, dismiss = { choosing = false }, upload)
            }
        }
    }
}

@Composable
private fun SmallProgress() = CircularProgressIndicator(Modifier.size(20.dp), strokeWidth = 2.dp)

/**
 * A refused upload's problems: the reasons in the red box, said aloud when it appears, then what the hub only noted of the
 * profile, under a header of its own and outside the box, so that neither the eye nor TalkBack takes a note for a reason.
 */
@Composable
private fun ProblemsBox(words: TunnelWords, problems: List<TunnelProblem>, modifier: Modifier = Modifier) {
    Column(modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(12.dp)) {
        Refusals(words.refusals(problems))
        val notes = words.notes(problems)
        if (notes.isNotEmpty()) {
            Column(
                Modifier.fillMaxWidth().testTag("tunnel.problems.notes").semantics(mergeDescendants = true) {}.padding(horizontal = 14.dp),
                verticalArrangement = Arrangement.spacedBy(4.dp),
            ) {
                val color = FamilyHubTheme.colors.label2
                val style = MaterialTheme.typography.bodyMedium
                Text(stringResource(R.string.tunnel_profile_notes), style = style, fontWeight = FontWeight.SemiBold, color = color)
                notes.forEach { Text(it, style = style, color = color) }
            }
        }
    }
}

/** The title with its glyph, and a line per reason. */
@Composable
private fun Refusals(reasons: List<String>) {
    val colors = FamilyHubTheme.colors
    Column(
        Modifier
            .fillMaxWidth()
            .testTag("tunnel.problems")
            .semantics(mergeDescendants = true) { liveRegion = LiveRegionMode.Polite }
            .clip(RoundedCornerShape(12.dp))
            .background(colors.danger.copy(alpha = if (colors.isDark) 0.16f else 0.08f))
            .padding(14.dp),
        verticalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalAlignment = Alignment.CenterVertically) {
            Icon(painterResource(R.drawable.ic_warning), contentDescription = null, Modifier.size(18.dp), tint = colors.dangerText)
            Text(
                stringResource(R.string.tunnel_problems_title),
                style = MaterialTheme.typography.bodyMedium,
                fontWeight = FontWeight.SemiBold,
                color = colors.dangerText,
            )
        }
        reasons.forEach { Text(it, style = MaterialTheme.typography.bodyMedium) }
    }
}

// The status card

@Composable
private fun StatusCard(
    words: TunnelWords,
    model: TunnelModel,
    state: TunnelState,
    upload: TunnelUpload,
    openProfile: () -> Unit,
    now: Instant,
) {
    val look = words.look(state) ?: return
    Section {
        // A replacement the hub refused: iOS says nothing here, the web does.
        model.problems?.let { ProblemsBox(words, it, Modifier.padding(start = 16.dp, end = 16.dp, top = 16.dp)) }
        StatusRow(look, model)
        if (look.replaces) TunnelReplaceRow(model.uploading, upload)
        AdaptiveListItem(
            headlineContent = { Text(stringResource(R.string.tunnel_profile_row)) },
            supportingContent = {
                Text(
                    state.profile?.endpointHost.orEmpty(),
                    style = MaterialTheme.typography.bodyMedium.leftToRight(),
                    fontFamily = FontFamily.Monospace,
                    maxLines = readableLines(1),
                    overflow = TextOverflow.MiddleEllipsis,
                )
            },
            modifier = Modifier.testTag("tunnel.profile").clickable(role = Role.Button, onClick = openProfile),
            leadingContent = { IconTile(R.drawable.ic_lucide_file_text, TileColor.Gray.color()) },
            trailingContent = { Chevron() },
        )
    }
    val footnote = words.footnote(state, now)
    if (!footnote.isEmpty) Footnote(footnote)
}

@Composable
private fun StatusRow(look: TunnelLook, model: TunnelModel) {
    AdaptiveListItem(
        headlineContent = {
            Text(look.title, Modifier.semantics { liveRegion = LiveRegionMode.Polite }, fontWeight = FontWeight.SemiBold)
        },
        supportingContent = {
            Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
                Text(AppFormat.join(*look.parts.toTypedArray()))
                look.deployerWords?.let { DeployerWords(it) }
            }
        },
        modifier = Modifier.testTag("tunnel.status"),
        leadingContent = { IconTile(if (look.isError) R.drawable.ic_warning else R.drawable.ic_router, look.tone.shapeColor()) },
        trailingContent = when {
            look.busy -> {
                { SmallProgress() }
            }
            look.checks -> {
                {
                    TextButton(onClick = model::check, modifier = Modifier.testTag("tunnel.check"), enabled = !model.checking) {
                        if (model.checking) SmallProgress() else Text(stringResource(R.string.tunnel_check))
                    }
                }
            }
            else -> null
        },
    )
}

/** «Replace profile»: it opens the upload menu. */
@Composable
internal fun TunnelReplaceRow(busy: Boolean, upload: TunnelUpload) {
    var choosing by remember { mutableStateOf(false) }
    Box {
        ListItem(
            headlineContent = { Text(stringResource(R.string.tunnel_replace), color = MaterialTheme.colorScheme.primary) },
            modifier = Modifier.testTag("tunnel.replace").clickable(enabled = !busy, role = Role.Button) { choosing = true },
            // The tile's width, so the words line up with the rows around.
            leadingContent = {
                Box(Modifier.size(32.dp), contentAlignment = Alignment.Center) {
                    if (busy) {
                        SmallProgress()
                    } else {
                        Icon(painterResource(R.drawable.ic_upload), contentDescription = null, tint = MaterialTheme.colorScheme.primary)
                    }
                }
            },
            colors = ListItemDefaults.colors(containerColor = Color.Transparent),
        )
        TunnelUploadMenu(choosing, dismiss = { choosing = false }, upload)
    }
}

/** When the router answered or what to check; the hub's warnings under it. */
@Composable
private fun Footnote(footnote: TunnelFootnote) {
    Column(
        Modifier.fillMaxWidth().padding(start = 32.dp, end = 32.dp, top = 8.dp).testTag("tunnel.footnote").semantics(mergeDescendants = true) {},
        verticalArrangement = Arrangement.spacedBy(4.dp),
    ) {
        footnote.lines.forEach {
            Text(
                AppFormat.join(*it.toTypedArray()),
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
        }
        if (footnote.warning.isNotEmpty()) {
            val color = FamilyHubTheme.colors.warningText
            Row(horizontalArrangement = Arrangement.spacedBy(4.dp)) {
                Icon(painterResource(R.drawable.ic_warning), contentDescription = null, Modifier.size(16.dp), tint = color)
                Text(AppFormat.join(*footnote.warning.toTypedArray()), style = MaterialTheme.typography.bodySmall, color = color)
            }
        }
    }
}

// «Through the tunnel»

@Composable
private fun ModulesSection(hub: ActiveHub, words: TunnelWords, model: TunnelModel, state: TunnelState, open: (String) -> Unit) {
    if (state.modules.isEmpty()) return
    val family = state.scope == TunnelScope.Family
    // The module the question is about and the tick it waits for.
    var asking by rememberSaveable { mutableStateOf<String?>(null) }
    var askingOn by rememberSaveable { mutableStateOf(false) }
    val send = { row: TunnelModule, on: Boolean -> model.setModule(row, TunnelModuleUpdate(on, row.killSwitch, row.lan)) }
    Section(
        header = stringResource(R.string.tunnel_modules_header),
        footer = stringResource(if (family) R.string.tunnel_modules_footer_family else R.string.tunnel_modules_footer_hub),
    ) {
        state.modules.forEach { row ->
            ModuleRow(
                hub, words, row,
                shownRoute = !family && row.on,
                saving = row.id in model.saving,
                open = { open(row.id) },
                toggle = { on ->
                    if (row.endedBy(TunnelModuleUpdate(on, row.killSwitch, row.lan)).isEmpty()) {
                        send(row, on)
                    } else {
                        asking = row.id
                        askingOn = on
                    }
                },
            )
            if (family && row.on) row.sessions.forEach { SessionRow(words, it) }
        }
    }
    val asked = state.modules.firstOrNull { it.id == asking } ?: return
    if (asked.sessions.isEmpty()) return NothingToEnd { asking = null }
    EndSessionsDialog(
        words.endSessions(asked.sessions),
        confirm = {
            asking = null
            // With what the hub says of the row now; another device may have turned it already.
            if (asked.on != askingOn) send(asked, askingOn)
        },
        cancel = { asking = null },
    )
}

/**
 * A module's row: its tile, its name, the summary with «own settings», and on the hub the route with the deployer's
 * words; «…» and the switch at the end. A tap on the words opens the module's page too. At the large sizes the controls
 * go under the words.
 */
@Composable
private fun ModuleRow(
    hub: ActiveHub,
    words: TunnelWords,
    row: TunnelModule,
    shownRoute: Boolean,
    saving: Boolean,
    open: () -> Unit,
    toggle: (Boolean) -> Unit,
) {
    val texts = @Composable { modifier: Modifier ->
        Row(
            modifier.clickable(role = Role.Button, onClick = open).padding(start = 16.dp, end = 8.dp, top = 10.dp, bottom = 10.dp),
            horizontalArrangement = Arrangement.spacedBy(16.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Box(Modifier.size(32.dp), contentAlignment = Alignment.Center) { ModuleTile(hub, row.id, size = TileSize.Row) }
            ModuleTexts(words, row, shownRoute)
        }
    }
    val controls = @Composable {
        val name = words.name(row)
        IconButton(onClick = open, modifier = Modifier.testTag("tunnel.more.${row.id}")) {
            Icon(painterResource(R.drawable.ic_more), contentDescription = stringResource(R.string.tunnel_more_label, name))
        }
        // The switch's own size either way, so the row does not move while the hub answers.
        Box(Modifier.size(width = 52.dp, height = 48.dp), contentAlignment = Alignment.Center) {
            if (saving) {
                SmallProgress()
            } else {
                Switch(
                    checked = row.on,
                    onCheckedChange = toggle,
                    modifier = Modifier.testTag("tunnel.module.${row.id}").semantics { contentDescription = name },
                    enabled = row.eligible || row.on,
                )
            }
        }
    }
    if (isLargeText()) {
        Column(Modifier.fillMaxWidth()) {
            texts(Modifier.fillMaxWidth())
            Row(
                Modifier.fillMaxWidth().padding(end = 16.dp, bottom = 8.dp),
                horizontalArrangement = Arrangement.End,
                verticalAlignment = Alignment.CenterVertically,
            ) { controls() }
        }
    } else {
        Row(Modifier.fillMaxWidth().padding(end = 16.dp), verticalAlignment = Alignment.CenterVertically) {
            texts(Modifier.weight(1f))
            controls()
        }
    }
}

@Composable
private fun ModuleTexts(words: TunnelWords, row: TunnelModule, shownRoute: Boolean) {
    Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
        Text(words.name(row), style = MaterialTheme.typography.bodyLarge.ownDirection())
        val summary = words.summary(row)
        if (summary.isNotEmpty()) {
            FlowRow(
                horizontalArrangement = Arrangement.spacedBy(6.dp),
                verticalArrangement = Arrangement.spacedBy(4.dp),
                itemVerticalAlignment = Alignment.CenterVertically,
            ) {
                Text(
                    AppFormat.join(*summary.toTypedArray()),
                    style = MaterialTheme.typography.bodyMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
                words.badge(row)?.let { TabBadgeView(it) }
            }
        }
        if (shownRoute) {
            val route = row.route
            TabBadgeView(words.route(route), wraps = true)
            if (route != null && route.state == TunnelRoute.State.Error && route.error.isNotEmpty()) DeployerWords(route.error)
        }
    }
}

/** A person's session through the family's tunnel, under its module: their circle, the name, the route. */
@Composable
private fun SessionRow(words: TunnelWords, session: TunnelSession) {
    ListItem(
        headlineContent = { Text(session.name.ifEmpty { "—" }) },
        supportingContent = { TabBadgeView(words.route(session.route), Modifier.padding(top = 4.dp), wraps = true) },
        modifier = Modifier.semantics(mergeDescendants = true) {},
        leadingContent = { AvatarTile(session.person, session.name, session.color) },
        colors = ListItemDefaults.colors(containerColor = Color.Transparent),
    )
}

// «For all services»

@Composable
private fun GeneralSection(words: TunnelWords, model: TunnelModel, state: TunnelState) {
    val family = state.scope == TunnelScope.Family
    // The value the question waits for.
    var asking by rememberSaveable { mutableStateOf<Boolean?>(null) }
    Section(header = stringResource(if (family) R.string.tunnel_general_header_family else R.string.tunnel_general_header_hub)) {
        TunnelSwitchRow(
            title = stringResource(R.string.tunnel_kill_switch),
            text = stringResource(if (family) R.string.tunnel_kill_switch_text_family else R.string.tunnel_kill_switch_text_hub),
            checked = state.killSwitch,
            saving = model.savingKillSwitch,
            modifier = Modifier.testTag("tunnel.killswitch"),
        ) { on -> if (state.endedByGeneralKillSwitch(on).isEmpty()) model.setKillSwitch(on) else asking = on }
    }
    asking?.let { on ->
        val ended = state.endedByGeneralKillSwitch(on)
        if (ended.isEmpty()) return NothingToEnd { asking = null }
        EndSessionsDialog(
            words.endSessions(ended),
            confirm = {
                asking = null
                model.setKillSwitch(on)
            },
            cancel = { asking = null },
        )
    }
}

/** A switch with what it does under its name; the whole row toggles. A spinner in its place while the hub answers. */
@Composable
internal fun TunnelSwitchRow(
    title: String,
    text: String,
    checked: Boolean,
    saving: Boolean,
    modifier: Modifier = Modifier,
    onChange: (Boolean) -> Unit,
) {
    ListItem(
        headlineContent = { Text(title) },
        supportingContent = { Text(text) },
        modifier = modifier.toggleable(value = checked, enabled = !saving, role = Role.Switch, onValueChange = onChange),
        trailingContent = {
            Box(Modifier.size(width = 52.dp, height = 32.dp), contentAlignment = Alignment.Center) {
                if (saving) SmallProgress() else Switch(checked = checked, onCheckedChange = null)
            }
        },
        colors = ListItemDefaults.colors(containerColor = Color.Transparent),
    )
}

// «Events»

/** The last three events and «All events (N)». */
@Composable
private fun EventsSection(words: TunnelWords, state: TunnelState, openAll: () -> Unit, now: Instant) {
    val events = state.shownEvents
    if (events.isEmpty()) return
    Section(header = stringResource(R.string.tunnel_events_header)) {
        events.take(SHOWN_EVENTS).forEach { TunnelEventRow(words, it, now) }
        if (events.size > SHOWN_EVENTS) {
            AdaptiveListItem(
                headlineContent = { Text(stringResource(R.string.tunnel_events_all, events.size)) },
                modifier = Modifier.testTag("tunnel.events.all").clickable(role = Role.Button, onClick = openAll),
                leadingContent = { Box(Modifier.size(32.dp)) },
                trailingContent = { Chevron() },
            )
        }
    }
}

private const val SHOWN_EVENTS = 3

/** An event: its glyph (works green, down orange, the profile grey), the words and the time under them. */
@Composable
internal fun TunnelEventRow(words: TunnelWords, event: TunnelEvent, now: Instant) {
    val (icon, color) = when (event.kind) {
        TunnelEvent.Kind.Restored -> R.drawable.ic_check_circle to TileColor.Green.color()
        TunnelEvent.Kind.DownBlocked, TunnelEvent.Kind.DownDirect -> R.drawable.ic_warning to TileColor.Orange.color()
        else -> R.drawable.ic_lucide_file_text to MaterialTheme.colorScheme.onSurfaceVariant
    }
    ListItem(
        headlineContent = { Text(words.event(event.kind).orEmpty()) },
        supportingContent = event.at?.let { { Text(words.eventTime(it, now)) } },
        modifier = Modifier.semantics(mergeDescendants = true) {},
        leadingContent = {
            Box(Modifier.size(32.dp), contentAlignment = Alignment.Center) {
                Icon(painterResource(icon), contentDescription = null, modifier = Modifier.size(24.dp), tint = color)
            }
        },
        colors = ListItemDefaults.colors(containerColor = Color.Transparent),
    )
}

// The hub: families' broken tunnels

/** The family's code, the error under it, and «Remove» (step-up): the profile is never read. */
@Composable
private fun BrokenSection(words: TunnelWords, model: TunnelModel, state: TunnelState) {
    Section(header = stringResource(R.string.tunnel_broken_header), footer = stringResource(R.string.tunnel_broken_footer)) {
        state.broken.forEach { item ->
            AdaptiveListItem(
                headlineContent = {
                    Text(item.account, style = MaterialTheme.typography.bodyLarge.leftToRight(), fontFamily = FontFamily.Monospace)
                },
                supportingContent = { Text(words.broken(item.error)) },
                trailingContent = {
                    TextButton(
                        onClick = { model.removeBroken(item.account) },
                        modifier = Modifier.testTag("tunnel.broken.${item.account}"),
                        enabled = item.account !in model.removingBroken,
                    ) {
                        if (item.account in model.removingBroken) {
                            SmallProgress()
                        } else {
                            Text(stringResource(R.string.tunnel_broken_remove), color = FamilyHubTheme.colors.dangerText)
                        }
                    }
                },
            )
        }
    }
}
