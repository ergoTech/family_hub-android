package familyhub.app.ui.live

import android.view.inputmethod.EditorInfo
import android.view.inputmethod.InputConnection
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.ExperimentalComposeUiApi
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.platform.InterceptPlatformTextInput
import androidx.compose.ui.platform.LocalLayoutDirection
import androidx.compose.ui.platform.PlatformTextInputMethodRequest
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.onClick
import androidx.compose.ui.semantics.role
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.stateDescription
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.TextRange
import androidx.compose.ui.text.buildAnnotatedString
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.KeyboardCapitalization
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.input.TextFieldValue
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.text.withStyle
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.unit.dp
import familyhub.app.R
import familyhub.app.model.LiveDot
import familyhub.app.theme.FamilyHubTheme
import familyhub.app.ui.leftToRight
import familyhub.hubkit.live.LiveAddress
import familyhub.hubkit.live.LiveText
import familyhub.hubkit.live.LiveWire

// The viewer's address bar (`fh:web/src/features/live/AddressBar.tsx`, family-hub v1.22.0): a pill with a lock (https) and
// the page's domain, and the reload beside it. In control a tap turns it into a field with the whole address. In watch the
// domain is only read. The address is the module's words: plain text, its host in ASCII, never a link. A long host is cut
// at its start, so its end, the domain that owns it, always shows.

/** The site's own part of a [domain]: its last two labels, or three under a country's short second level (`bbc.co.uk`). */
internal fun ownDomain(domain: String): String {
    val host = domain.substringBeforeLast(':', domain)
    val labels = host.split('.')
    if (labels.size <= 2 || domain.startsWith("[") || host.all { it.isDigit() || it == '.' }) return domain
    val short = labels.last().length == 2 && labels[labels.size - 2].length <= 3
    return labels.takeLast(if (short) 3 else 2).joinToString(".") + domain.removePrefix(host)
}

/** @param edit null in watch: the address is only read, and cannot be reloaded. */
@Composable
internal fun LiveAddressPill(
    url: String,
    dot: LiveDot?,
    edit: (() -> Unit)?,
    reload: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val address = remember(url) { LiveText.address(url) }
    val colors = FamilyHubTheme.colors
    val label = stringResource(R.string.android_live_address)
    val state = dot?.let { stringResource(it.words) }
    // The whole pill reads left to right, as an address does.
    CompositionLocalProvider(LocalLayoutDirection provides LayoutDirection.Ltr) {
        Row(
            modifier.heightIn(min = 48.dp).clip(CircleShape).background(colors.surface3),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Row(
                Modifier
                    .weight(1f)
                    .heightIn(min = 48.dp)
                    .testTag("live.address")
                    .then(if (edit != null) Modifier.clickable(onClick = edit) else Modifier)
                    .clearAndSetSemantics {
                        contentDescription = "$label: ${shown(address)}"
                        state?.let { stateDescription = it }
                        if (edit != null) {
                            role = Role.Button
                            onClick {
                                edit()
                                true
                            }
                        }
                    }
                    .padding(start = 14.dp, end = if (edit == null) 14.dp else 4.dp),
                horizontalArrangement = Arrangement.spacedBy(6.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                if (dot != null) {
                    val color = when (dot) {
                        LiveDot.Live -> colors.successText
                        LiveDot.Handoff -> colors.warningText
                        LiveDot.Waiting -> colors.gray
                    }
                    Box(Modifier.size(8.dp).clip(CircleShape).background(color))
                }
                if (address.isSecure) {
                    Icon(painterResource(R.drawable.ic_lock), contentDescription = null, Modifier.size(16.dp), tint = colors.label2)
                }
                Text(
                    styled(address),
                    color = colors.label,
                    style = MaterialTheme.typography.bodyMedium.leftToRight(),
                    maxLines = 1,
                    // An address without a host the app can name shows its start: its end is whatever the page wrote there.
                    overflow = if (address.domain.isEmpty()) TextOverflow.Ellipsis else TextOverflow.StartEllipsis,
                )
            }
            if (edit != null) {
                IconButton(reload, Modifier.testTag("live.reload")) {
                    Icon(painterResource(R.drawable.ic_refresh), contentDescription = stringResource(R.string.android_live_reload), tint = colors.label)
                }
            }
        }
    }
}

private val LiveDot.words: Int
    get() = when (this) {
        LiveDot.Live -> R.string.ios_live_connected
        LiveDot.Handoff -> R.string.ios_live_handoff
        LiveDot.Waiting -> R.string.ios_live_connecting
    }

private fun shown(address: LiveAddress): String = address.domain.ifEmpty { address.text }

@Composable
private fun styled(address: LiveAddress): AnnotatedString {
    val quiet = SpanStyle(color = FamilyHubTheme.colors.label2)
    val text = shown(address)
    val own = if (address.domain.isEmpty()) text else ownDomain(text)
    return buildAnnotatedString {
        withStyle(quiet) { append(text.removeSuffix(own)) }
        append(own)
    }
}

/**
 * The pill while it is edited: the whole address selected; the keyboard's «Go» sends it, «Cancel» does not.
 *
 * @param typed what the person typed before this was made again (a rotation); [type] is told of each change.
 */
@OptIn(ExperimentalComposeUiApi::class)
@Composable
internal fun LiveAddressEditor(url: String, typed: String?, type: (String) -> Unit, go: (String) -> Unit, cancel: () -> Unit, modifier: Modifier = Modifier) {
    val colors = FamilyHubTheme.colors
    val label = stringResource(R.string.android_live_address)
    // Not saved with the screen's state: that is written to disk.
    var draft by remember {
        val text = LiveText.address(url).let { if (it.domain.isEmpty()) url else it.text }.take(LiveWire.MAX_ADDRESS)
        mutableStateOf(if (typed == null) TextFieldValue(text, TextRange(0, text.length)) else TextFieldValue(typed, TextRange(typed.length)))
    }
    fun change(to: TextFieldValue) {
        if (to.text.length > LiveWire.MAX_ADDRESS) return
        if (to.text != draft.text) type(to.text)
        draft = to
    }
    val focus = remember { FocusRequester() }
    LaunchedEffect(Unit) { focus.requestFocus() }
    Row(modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
        CompositionLocalProvider(LocalLayoutDirection provides LayoutDirection.Ltr) {
            Row(
                Modifier
                    .weight(1f)
                    .heightIn(min = 48.dp)
                    .clip(CircleShape)
                    .background(colors.surface3)
                    .border(2.dp, colors.accent, CircleShape)
                    .padding(start = 16.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                WithoutKeyboardLearning {
                    BasicTextField(
                        value = draft,
                        onValueChange = ::change,
                        modifier = Modifier
                            .weight(1f)
                            .focusRequester(focus)
                            .testTag("live.address.field")
                            .semantics { contentDescription = label },
                        textStyle = MaterialTheme.typography.bodyLarge.leftToRight().copy(color = colors.label),
                        keyboardOptions = KeyboardOptions(
                            capitalization = KeyboardCapitalization.None,
                            autoCorrectEnabled = false,
                            keyboardType = KeyboardType.Uri,
                            imeAction = ImeAction.Go,
                        ),
                        keyboardActions = KeyboardActions(onGo = { go(draft.text) }),
                        singleLine = true,
                        cursorBrush = SolidColor(colors.accent),
                    )
                }
                if (draft.text.isNotEmpty()) {
                    IconButton({ change(TextFieldValue("")) }) {
                        Icon(
                            painterResource(R.drawable.ic_close), contentDescription = stringResource(R.string.android_live_address_clear),
                            Modifier.size(18.dp), tint = colors.label2,
                        )
                    }
                }
            }
        }
        TextButton(cancel, Modifier.fillMaxHeight().testTag("live.address.cancel")) { Text(stringResource(R.string.common_cancel), maxLines = 1) }
    }
}

/** The keyboard learns nothing from the fields inside: an address may hold a one-time link. */
@OptIn(ExperimentalComposeUiApi::class)
@Composable
private fun WithoutKeyboardLearning(content: @Composable () -> Unit) {
    InterceptPlatformTextInput(
        interceptor = { request, next ->
            next.startInputMethod(object : PlatformTextInputMethodRequest {
                override fun createInputConnection(outAttributes: EditorInfo): InputConnection = request.createInputConnection(outAttributes).also {
                    outAttributes.imeOptions = outAttributes.imeOptions or EditorInfo.IME_FLAG_NO_PERSONALIZED_LEARNING
                }
            })
        },
        content = content,
    )
}
