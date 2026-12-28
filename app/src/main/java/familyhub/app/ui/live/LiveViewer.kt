package familyhub.app.ui.live

import android.content.ClipDescription
import android.content.ClipboardManager
import android.content.Context
import android.view.WindowManager
import androidx.activity.compose.BackHandler
import androidx.activity.compose.LocalActivity
import androidx.annotation.DrawableRes
import androidx.annotation.StringRes
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawing
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Button
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.IconToggleButton
import androidx.compose.material3.IconButtonDefaults
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalWindowInfo
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import familyhub.app.R
import familyhub.app.model.ActiveHub
import familyhub.app.model.LiveControlLine
import familyhub.app.model.LiveEnd
import familyhub.app.model.LivePhase
import familyhub.app.model.LiveViewerModel
import familyhub.app.theme.FamilyHubTheme
import familyhub.app.theme.accentFilledButtonColors
import familyhub.app.ui.CappedText
import familyhub.app.ui.HapticOnce
import familyhub.app.ui.onboarding.LocalPasteboard
import familyhub.app.ui.ownDirection
import familyhub.app.ui.rowStart
import familyhub.app.ui.services.ModuleTile
import familyhub.app.ui.services.TileSize
import familyhub.app.ui.success
import familyhub.hubkit.live.LiveInput
import familyhub.hubkit.live.LiveKey
import familyhub.hubkit.live.LiveNotice
import familyhub.hubkit.live.LiveRestartReason
import familyhub.hubkit.live.LiveWire
import kotlinx.coroutines.launch

/**
 * The viewer of a module's live screen, over the whole app (`fh:ios/FamilyHub/UI/Live/LiveViewer.swift`, family-hub
 * v1.22.0; the address bar, the paste and the result lines are the hub web's of the same tag): the top bar, the page's
 * picture in the free area, and under it the words for the person. Nothing the hub or the module sends is markup or a
 * link. Once over, the picture dims and a card says why.
 *
 * While it is on screen the window is secure: no screenshot, no recording, and no picture in the list of recent apps.
 *
 * @param back «Back»: one step in the viewer (`AppModel.backFromLive`). The tabs under it hand theirs over too, as after a
 *   rotation their handlers may come before this one.
 */
@Composable
fun LiveViewer(model: LiveViewerModel, hub: ActiveHub, back: () -> Unit, close: () -> Unit) {
    SecureWindow()
    LaunchedEffect(model.closes) { if (model.closes) close() }
    BackHandler(onBack = back)
    if (model.end == LiveEnd.Done) HapticOnce("live done ${model.target.session}") { success() }

    val context = LocalContext.current
    val store = remember(context) { LiveSettingsStore(context) }
    val settings by store.settings.collectAsState(LiveSettings())
    val scope = rememberCoroutineScope()
    val dark = settings.dark ?: FamilyHubTheme.colors.isDark
    val name = model.target.moduleName ?: hub.moduleScreens?.firstOrNull { it.id == model.target.module }?.label ?: model.target.module
    val paste = rememberPaste(model)

    Surface(Modifier.fillMaxSize(), color = MaterialTheme.colorScheme.background) {
        BoxWithConstraints(Modifier.fillMaxSize()) {
            // A phone on its side: one slim row, so that the picture gets the height.
            val compact = maxHeight < COMPACT_HEIGHT
            val wide = maxWidth >= WIDE
            val density = LocalDensity.current.density
            LaunchedEffect(maxWidth, maxHeight) {
                model.hello = LiveInput.Hello(maxWidth.value.toInt(), maxHeight.value.toInt(), density.toDouble())
            }
            Column(Modifier.fillMaxSize().windowInsetsPadding(WindowInsets.safeDrawing)) {
                TopBar(model, hub, name, compact, wide, dark, { scope.launch { store.setDark(it) } }, close)
                HorizontalDivider()
                FrameArea(model, name, dark, settings.corner, { scope.launch { store.setCorner(it) } }, paste, close, Modifier.weight(1f))
                if (model.keyboard) KeyRow(model, paste) else BottomBar(model, compact)
            }
        }
    }
}

private val COMPACT_HEIGHT = 480.dp
private val WIDE = 600.dp

/** The window shows in no screenshot, recording or list of recent apps while this is on screen. */
@Composable
private fun SecureWindow() {
    val window = LocalActivity.current?.window ?: return
    DisposableEffect(window) {
        window.addFlags(WindowManager.LayoutParams.FLAG_SECURE)
        onDispose { window.clearFlags(WindowManager.LayoutParams.FLAG_SECURE) }
    }
}

// The bars

@Composable
private fun TopBar(
    model: LiveViewerModel,
    hub: ActiveHub,
    name: String,
    compact: Boolean,
    wide: Boolean,
    dark: Boolean,
    setDark: (Boolean) -> Unit,
    close: () -> Unit,
) = CappedText {
    val url = model.meta?.url.orEmpty()
    val address = model.phase == LivePhase.Live && url.isNotEmpty()
    val place = if (wide) AddressPlace.Beside else if (compact) AddressPlace.Title else AddressPlace.Under
    Column(Modifier.fillMaxWidth().padding(horizontal = 8.dp, vertical = if (compact) 0.dp else 4.dp)) {
        if (model.editingAddress) {
            LiveAddressEditor(
                url, typed = model.addressDraft, type = { model.addressDraft = it }, go = model::navigate, cancel = { model.editAddress(false) },
                modifier = Modifier.padding(start = 8.dp).heightIn(max = 56.dp),
            )
        } else {
            Row(Modifier.heightIn(min = 48.dp), horizontalArrangement = Arrangement.spacedBy(8.dp), verticalAlignment = Alignment.CenterVertically) {
                // Under a card whose own button closes the viewer, a screen reader meets one «Close», not two.
                val named = if (model.end?.reopens == false) Modifier.clearAndSetSemantics {} else Modifier.testTag("live.close")
                IconButton(close, named) { Icon(painterResource(R.drawable.ic_close), stringResource(R.string.ios_live_close)) }
                if (!address || place != AddressPlace.Title) {
                    ModuleTile(hub, model.target.module, size = TileSize.Row)
                    Title(model, name, Modifier.weight(1f))
                }
                if (address && place != AddressPlace.Under) {
                    Address(model, url, dot = place == AddressPlace.Title, if (place == AddressPlace.Beside) Modifier.widthIn(max = 300.dp) else Modifier.weight(1f))
                }
                if (!model.isOver && !model.watching) {
                    Button(model::done, Modifier.testTag("live.done"), enabled = model.acceptsInput, colors = accentFilledButtonColors()) {
                        Text(stringResource(R.string.ios_live_done), maxLines = 1)
                    }
                }
                val label = stringResource(R.string.ios_live_darkScreen)
                IconToggleButton(
                    dark, setDark, Modifier.testTag("live.darkScreen").semantics { contentDescription = label },
                    colors = IconButtonDefaults.iconToggleButtonColors(
                        checkedContainerColor = FamilyHubTheme.colors.accentTint, checkedContentColor = FamilyHubTheme.colors.accentTinted,
                    ),
                ) { Icon(painterResource(R.drawable.ic_lucide_moon), contentDescription = null) }
            }
        }
        if (address && place == AddressPlace.Under && !model.editingAddress) {
            Address(model, url, dot = false, Modifier.fillMaxWidth().padding(start = 8.dp, end = 8.dp, top = 4.dp, bottom = 4.dp))
        }
        model.notice?.let { NoticeLine(it.notice) }
    }
}

/** Where the address is: a whole domain must read, on a narrow phone too. */
private enum class AddressPlace {
    /** Beside the title, on a screen wide enough for both. */
    Beside,

    /** On a line of its own, upright. */
    Under,

    /** In the title's place: a small window, both narrow and low. */
    Title,
}

@Composable
private fun Address(model: LiveViewerModel, url: String, dot: Boolean, modifier: Modifier) = LiveAddressPill(
    url,
    dot = if (dot) model.dot else null,
    edit = if (model.acceptsInput) ({ model.editAddress(true) }) else null,
    reload = model::reload,
    modifier = modifier,
)

/** The page's title (before it has one, the module's name) over the state. */
@Composable
private fun Title(model: LiveViewerModel, name: String, modifier: Modifier) = Column(modifier) {
    Text(
        model.meta?.title?.ifEmpty { null } ?: name,
        Modifier.semantics { heading() },
        style = MaterialTheme.typography.titleSmall.ownDirection(), maxLines = 1, overflow = TextOverflow.Ellipsis,
    )
    if (!model.isOver) {
        val live = model.phase == LivePhase.Live
        val color = if (live) FamilyHubTheme.colors.successText else MaterialTheme.colorScheme.onSurfaceVariant
        Row(
            Modifier.testTag("live.state").semantics(mergeDescendants = true) { liveRegion = LiveRegionMode.Polite },
            horizontalArrangement = Arrangement.spacedBy(5.dp), verticalAlignment = Alignment.CenterVertically,
        ) {
            Box(Modifier.size(7.dp).clip(CircleShape).background(color))
            Text(stringResource(if (live) R.string.ios_live_connected else R.string.ios_live_connecting), color = color, style = MaterialTheme.typography.labelMedium, maxLines = 1)
        }
    }
}

/** How the person's paste or address went; a screen reader says it when it comes. */
@Composable
private fun NoticeLine(notice: LiveNotice) {
    val text = when (notice) {
        LiveNotice.AddressRefused -> stringResource(R.string.android_live_notice_refused)
        LiveNotice.NavigateFailed -> stringResource(R.string.android_live_notice_failed)
        LiveNotice.NothingFocused -> stringResource(R.string.android_live_notice_no_field)
        is LiveNotice.PastePartial -> pluralStringResource(R.plurals.android_live_notice_partial, notice.of, notice.n, notice.of)
        LiveNotice.PasteDone -> return
    }
    Line(R.drawable.ic_info, FamilyHubTheme.colors.warningText, text, Modifier.padding(horizontal = 8.dp, vertical = 6.dp).testTag("live.notice"), announced = true)
}

/** An icon and a line of the app's own words, or the module's as plain text. */
@Composable
private fun Line(
    @DrawableRes icon: Int,
    tint: Color,
    text: String,
    modifier: Modifier = Modifier,
    strong: Boolean = false,
    announced: Boolean = false,
    lines: Int = Int.MAX_VALUE,
) = Row(
    modifier.fillMaxWidth().semantics(mergeDescendants = true) { if (announced) liveRegion = LiveRegionMode.Polite },
    horizontalArrangement = Arrangement.spacedBy(10.dp),
) {
    Icon(painterResource(icon), contentDescription = null, Modifier.size(20.dp), tint = tint)
    Text(
        text,
        style = MaterialTheme.typography.bodyMedium.ownDirection(), fontWeight = if (strong) FontWeight.SemiBold else null,
        // A line of English in an Arabic app stays next to its icon.
        textAlign = rowStart(),
        maxLines = lines, overflow = TextOverflow.Ellipsis,
    )
}

/**
 * Under the picture: that the program behind the screen restarted, then the watch strip with «Take control», or the
 * module's words and the app's line of who controls the page. Nothing to say, or the screen over: no bar.
 */
@Composable
private fun BottomBar(model: LiveViewerModel, compact: Boolean) {
    val words = model.words
    val line = model.controlLine
    if (model.isOver || (model.restart == null && !model.watching && words == null && line == null)) return
    val colors = FamilyHubTheme.colors
    val lines = if (compact) 2 else Int.MAX_VALUE
    HorizontalDivider()
    Column(
        Modifier
            .fillMaxWidth()
            // Large text must leave the picture its place.
            .heightIn(max = if (compact) 96.dp else 240.dp)
            .verticalScroll(rememberScrollState())
            .padding(horizontal = 16.dp, vertical = if (compact) 6.dp else 12.dp),
        verticalArrangement = Arrangement.spacedBy(if (compact) 6.dp else 12.dp),
    ) {
        model.restart?.let {
            val text = when (it) {
                LiveRestartReason.Memory -> R.string.ios_live_restart_memory
                LiveRestartReason.Crash -> R.string.ios_live_restart_crash
            }
            Line(R.drawable.ic_refresh, colors.warningText, stringResource(text), Modifier.testTag("live.restart"), announced = true, lines = lines)
        }
        if (model.watching) {
            if (compact) {
                Row(horizontalArrangement = Arrangement.spacedBy(12.dp), verticalAlignment = Alignment.CenterVertically) {
                    Watching(lines, Modifier.weight(1f))
                    Take(model, Modifier)
                }
            } else {
                Watching(lines, Modifier)
                Take(model, Modifier.fillMaxWidth())
            }
        } else {
            when (line) {
                LiveControlLine.Handoff ->
                    Line(R.drawable.ic_chat, colors.warningText, stringResource(R.string.ios_live_handoff), Modifier.testTag("live.line"), strong = true, announced = true, lines = lines)
                LiveControlLine.YouControl ->
                    Line(R.drawable.ic_info, colors.accentTinted, stringResource(R.string.ios_live_youControl), Modifier.testTag("live.line"), announced = true, lines = lines)
                null -> Unit
            }
            if (words != null && !(compact && line != null)) {
                Line(R.drawable.ic_chat, colors.warningText, words, Modifier.testTag("live.words"), lines = lines)
            }
        }
    }
}

@Composable
private fun Watching(lines: Int, modifier: Modifier) = Line(
    R.drawable.ic_visibility, FamilyHubTheme.colors.accentTinted, stringResource(R.string.ios_live_watching),
    modifier.testTag("live.watching"), strong = true, announced = true, lines = lines,
)

@Composable
private fun Take(model: LiveViewerModel, modifier: Modifier) {
    Button(model::take, modifier.testTag("live.take"), enabled = model.canTake, colors = accentFilledButtonColors()) {
        if (model.taking) CircularProgressIndicator(Modifier.padding(end = 8.dp).size(18.dp), strokeWidth = 2.dp)
        Text(stringResource(R.string.ios_live_take), maxLines = 1)
    }
}

/** The row on the phone's keyboard: the page's next field, the clipboard, and the keyboard away. */
@Composable
private fun KeyRow(model: LiveViewerModel, paste: (() -> Unit)?) {
    HorizontalDivider()
    CappedText {
        Row(
            Modifier.fillMaxWidth().padding(horizontal = 8.dp),
            horizontalArrangement = Arrangement.SpaceBetween, verticalAlignment = Alignment.CenterVertically,
        ) {
            KeyButton(R.drawable.ic_keyboard_tab, R.string.ios_live_keys_tab, "live.keys.tab") { model.press(LiveKey.Tab) }
            KeyButton(R.drawable.ic_paste, R.string.android_live_paste, "live.keys.paste", enabled = paste != null) { paste?.invoke() }
            KeyButton(R.drawable.ic_expand_more, R.string.ios_live_keys_hide, "live.keys.hide", onClick = model::hideKeyboard)
        }
    }
}

@Composable
private fun KeyButton(@DrawableRes icon: Int, @StringRes label: Int, tag: String, enabled: Boolean = true, onClick: () -> Unit) {
    FilledTonalButton(onClick, Modifier.testTag(tag), enabled = enabled) {
        Icon(painterResource(icon), contentDescription = null, Modifier.padding(end = 6.dp).size(18.dp))
        Text(stringResource(label), maxLines = 1)
    }
}

/**
 * «Paste»: reads the clipboard on the tap only; null while it holds no text, which its description says without the text
 * being read.
 */
@Composable
private fun rememberPaste(model: LiveViewerModel): (() -> Unit)? {
    val scripted = LocalPasteboard.current
    if (scripted != null) return { scripted.read()?.let(model::paste) }
    val context = LocalContext.current
    val clipboard = remember(context) { context.getSystemService(Context.CLIPBOARD_SERVICE) as ClipboardManager }
    fun holdsText() = clipboard.primaryClipDescription?.let {
        it.hasMimeType("text/*") || it.hasMimeType(ClipDescription.MIMETYPE_UNKNOWN)
    } == true
    // The system answers only an app in front, so it is asked again when the window gets the focus.
    val focused = LocalWindowInfo.current.isWindowFocused
    var text by remember { mutableStateOf(false) }
    DisposableEffect(clipboard, focused) {
        text = holdsText()
        val changed = ClipboardManager.OnPrimaryClipChangedListener { text = holdsText() }
        clipboard.addPrimaryClipChangedListener(changed)
        onDispose { clipboard.removePrimaryClipChangedListener(changed) }
    }
    if (!text) return null
    return {
        // The text as it is; an item that is only a link to another app's content is not opened.
        clipboard.primaryClip?.takeIf { it.itemCount > 0 }?.getItemAt(0)?.text?.toString()?.let(model::paste)
    }
}

// The picture

/**
 * The free area between the bars, or over the keyboard: the picture; before it «Connecting…»; once over, the dim and the
 * card. In control the stick and its buttons float in a corner.
 */
@Composable
private fun FrameArea(
    model: LiveViewerModel,
    name: String,
    dark: Boolean,
    corner: LiveCorner,
    setCorner: (LiveCorner) -> Unit,
    paste: (() -> Unit)?,
    close: () -> Unit,
    modifier: Modifier,
) = Box(modifier.fillMaxWidth(), contentAlignment = Alignment.Center) {
    val state = remember(model) { LivePictureState() }
    val frame = model.frame
    if (frame != null) {
        LivePicture(
            frame, model.size, state,
            zoomable = model.zoomable, sendsInput = model.acceptsInput, dark = dark, title = model.meta?.title.orEmpty(),
            field = if (model.keyboard) model.focus?.rect else null, fieldCount = model.focusCount, agentTap = model.agentTap,
            onAgentRing = { tap -> (tap.id > model.agentTapSeen).also { if (it) model.agentTapSeen = tap.id } },
            onTap = model::tap,
            onScroll = { at, by -> model.scroll(at.x.toDouble(), at.y.toDouble(), by.x.toDouble(), by.y.toDouble()) },
            onMiss = model::tapBeside,
        )
    } else {
        FrameBox(model, FamilyHubTheme.colors.surface1) {
            if (!model.isOver) {
                Column(horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.spacedBy(12.dp)) {
                    CircularProgressIndicator()
                    Text(stringResource(R.string.ios_live_connecting), color = MaterialTheme.colorScheme.onSurfaceVariant)
                }
            }
        }
    }
    LiveKeyField(
        up = model.keyboard, focus = model.focus, onText = model::type, onKey = model::press, onPaste = { paste?.invoke() }, onHide = model::hideKeyboard,
        modifier = Modifier.align(Alignment.TopStart).size(1.dp),
    )
    if (model.showsStick) {
        LiveScrollStick(
            corner, setCorner,
            scroll = { nx, ny ->
                val at = state.centre
                model.scroll(at.x.toDouble(), at.y.toDouble(), nx.toDouble() * LiveWire.WHEEL_NOTCH, ny.toDouble() * LiveWire.WHEEL_NOTCH)
            },
            showKeyboard = model::showKeyboard,
            paste = paste,
        )
    }
    model.end?.let { end ->
        if (frame != null) FrameBox(model, Color.Black.copy(alpha = if (FamilyHubTheme.colors.isDark) 0.85f else 0.55f)) {}
        EndCard(end, name, model::reopen, close)
    }
}

/** A box where the whole picture is: before the first one, and over the last. */
@Composable
private fun FrameBox(model: LiveViewerModel, color: Color, content: @Composable () -> Unit) {
    Box(
        Modifier
            .padding(PICTURE_MARGIN)
            .aspectRatio(model.size.aspect.toFloat().coerceIn(0.1f, 10f))
            .clip(RoundedCornerShape(PICTURE_CORNER))
            .background(color)
            .border(Dp.Hairline, FamilyHubTheme.colors.separator, RoundedCornerShape(PICTURE_CORNER)),
        contentAlignment = Alignment.Center,
    ) { content() }
}

/** Why the screen is over, with one way on: open it again where that can help, else close the viewer. */
@Composable
private fun EndCard(end: LiveEnd, name: String, reopen: () -> Unit, close: () -> Unit) {
    val colors = FamilyHubTheme.colors
    val look = EndLook.of(end)
    Surface(
        Modifier.padding(16.dp).widthIn(max = 360.dp).testTag("live.end"),
        shape = RoundedCornerShape(20.dp), color = colors.surface2, shadowElevation = 6.dp,
    ) {
        Column(
            Modifier.verticalScroll(rememberScrollState()).padding(horizontal = 20.dp, vertical = 16.dp),
            verticalArrangement = Arrangement.spacedBy(6.dp), horizontalAlignment = Alignment.CenterHorizontally,
        ) {
            val tint = when (end) {
                LiveEnd.Done -> colors.successText
                LiveEnd.Unavailable -> colors.warningText
                else -> colors.label2
            }
            Icon(painterResource(look.icon), contentDescription = null, Modifier.size(32.dp), tint = tint)
            Column(
                Modifier.semantics(mergeDescendants = true) { liveRegion = LiveRegionMode.Polite },
                verticalArrangement = Arrangement.spacedBy(6.dp), horizontalAlignment = Alignment.CenterHorizontally,
            ) {
                val title = if (end == LiveEnd.Unavailable) stringResource(look.title, name) else stringResource(look.title)
                Text(title, style = MaterialTheme.typography.titleMedium, textAlign = TextAlign.Center)
                Text(stringResource(look.text), color = MaterialTheme.colorScheme.onSurfaceVariant, style = MaterialTheme.typography.bodyMedium, textAlign = TextAlign.Center)
            }
            val act = if (end.reopens) reopen else close
            val button = Modifier.padding(top = 6.dp).testTag("live.end.action")
            // Taking the screen back from the other device is the one the card is for.
            if (end == LiveEnd.Replaced) {
                Button(act, button, colors = accentFilledButtonColors()) { Text(stringResource(look.button)) }
            } else {
                FilledTonalButton(act, button) { Text(stringResource(look.button)) }
            }
        }
    }
}

/** What the card of an end shows. */
internal class EndLook private constructor(
    @param:DrawableRes val icon: Int,
    @param:StringRes val title: Int,
    @param:StringRes val text: Int,
    @param:StringRes val button: Int = R.string.ios_live_close,
) {
    companion object {
        fun of(end: LiveEnd): EndLook = when (end) {
            LiveEnd.Replaced -> EndLook(R.drawable.ic_devices, R.string.ios_live_replaced_title, R.string.ios_live_replaced_text, R.string.ios_live_openHere)
            LiveEnd.Done -> EndLook(R.drawable.ic_check_circle, R.string.ios_live_done_title, R.string.ios_live_done_text)
            LiveEnd.Expired -> EndLook(R.drawable.ic_clock, R.string.ios_live_expired_title, R.string.ios_live_expired_text)
            LiveEnd.Ended -> EndLook(R.drawable.ic_stop_circle, R.string.ios_live_ended_title, R.string.ios_live_ended_text)
            LiveEnd.EndedIdle -> EndLook(R.drawable.ic_pause_circle, R.string.ios_live_ended_title, R.string.ios_live_ended_idle)
            LiveEnd.Gone -> EndLook(R.drawable.ic_stop_circle, R.string.ios_live_ended_title, R.string.ios_live_ended_gone)
            LiveEnd.Idle -> EndLook(R.drawable.ic_pause_circle, R.string.ios_live_idle_title, R.string.ios_live_idle_text, R.string.ios_live_openAgain)
            LiveEnd.NoAccess -> EndLook(R.drawable.ic_lock, R.string.ios_live_noAccess, R.string.ios_live_noAccess_text)
            LiveEnd.Unavailable -> EndLook(R.drawable.ic_warning, R.string.ios_live_unavailable, R.string.ios_live_unavailable_text, R.string.ios_live_retry)
        }
    }
}
