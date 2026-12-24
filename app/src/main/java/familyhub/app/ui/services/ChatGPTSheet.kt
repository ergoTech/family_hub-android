package familyhub.app.ui.services

import android.content.Context
import android.content.Intent
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.RowScope
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Text
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.stateDescription
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.rememberTextMeasurer
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.unit.dp
import familyhub.app.R
import familyhub.app.model.ActiveHub
import familyhub.app.model.AssistantConnector
import familyhub.app.model.ChatGPTSheetModel
import familyhub.app.theme.FamilyHubTheme
import familyhub.app.ui.CappedText
import familyhub.app.ui.LocalDemo
import familyhub.app.ui.copied
import familyhub.app.ui.leftToRight
import familyhub.app.ui.onboarding.PrimaryButton
import java.text.NumberFormat
import kotlinx.coroutines.delay

/**
 * ChatGPT's sheet (C4; `fh:ios/FamilyHub/UI/Services/ChatGPTSheet.swift`, family-hub v1.17.1): one sentence on why, three
 * numbered steps with the service's address under the second (Copy and Share), and Done. «chatgpt.com» is plain text: a
 * link would open the ChatGPT app, which cannot add a connector. Closing it in any way is
 * [AssistantConnector.chatGPTSheetClosed].
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun ChatGPTSheet(hub: ActiveHub, connector: AssistantConnector, sheet: ChatGPTSheetModel) {
    // The app's scope: the page may be left right after the sheet, and its connections are still read.
    val close: () -> Unit = { hub.launch { connector.chatGPTSheetClosed() } }
    ModalBottomSheet(onDismissRequest = close, sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true)) {
        ChatGPTSteps(sheet, close)
    }
}

/** What the sheet holds, apart from its window: the screenshot tests draw it as a page. */
@Composable
internal fun ChatGPTSteps(sheet: ChatGPTSheetModel, close: () -> Unit) {
    Column(Modifier.navigationBarsPadding().padding(horizontal = 24.dp)) {
        Column(
            Modifier.weight(1f, fill = false).verticalScroll(rememberScrollState()).padding(bottom = 16.dp),
            verticalArrangement = Arrangement.spacedBy(20.dp),
        ) {
            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Text(
                    stringResource(R.string.connect_chatgpt_sheet_title),
                    modifier = Modifier.semantics { heading() },
                    style = MaterialTheme.typography.titleLarge,
                )
                Text(
                    stringResource(R.string.connect_chatgpt_sheet_lead),
                    style = MaterialTheme.typography.bodyMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
            Step(1, stringResource(R.string.connect_chatgpt_sheet_step1))
            val name = sheet.name
            if (name == null) {
                Step(2, stringResource(R.string.connect_chatgpt_sheet_step2)) { AddressBox(sheet) }
            } else {
                val language = LocalConfiguration.current.locales[0].toLanguageTag()
                Step(2, stringResource(R.string.ios_bundle_chatgpt_step2, ServicesFormat.quote(name, language))) { AddressBox(sheet) }
            }
            Step(3, stringResource(R.string.connect_chatgpt_sheet_step3))
        }
        PrimaryButton(title = stringResource(R.string.common_done), onClick = close, modifier = Modifier.padding(bottom = 12.dp))
    }
}

/** A numbered step: the number's badge (not read by TalkBack, the order says it) and the words, then [extra]. */
@Composable
private fun Step(number: Int, text: String, extra: @Composable () -> Unit = {}) {
    Row(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
        CappedText(BADGE_TEXT_SCALE) {
            Box(
                Modifier
                    .size(24.dp * LocalDensity.current.fontScale.coerceAtLeast(1f))
                    .background(FamilyHubTheme.colors.accentFill, CircleShape)
                    .clearAndSetSemantics {},
                contentAlignment = Alignment.Center,
            ) {
                Text(
                    NumberFormat.getIntegerInstance(LocalConfiguration.current.locales[0]).format(number),
                    style = MaterialTheme.typography.labelLarge,
                    fontWeight = FontWeight.Bold,
                    color = Color.White,
                )
            }
        }
        Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(12.dp)) {
            Text(text, style = MaterialTheme.typography.bodyLarge)
            extra()
        }
    }
}

/**
 * The address under the second step: monospaced, left to right whatever the language, with Copy and Share. Over it the
 * connector's name with a copy button of its own, when ChatGPT has to be told one.
 */
@Composable
private fun AddressBox(sheet: ChatGPTSheetModel) {
    val context = LocalContext.current
    val haptic = LocalHapticFeedback.current
    val label = stringResource(R.string.connect_address)
    LaunchedEffect(sheet.copies) {
        if (sheet.copied != null) {
            delay(COPIED_MS)
            sheet.resetCopied()
        }
    }
    Column(
        Modifier.fillMaxWidth().clip(RoundedCornerShape(12.dp)).background(FamilyHubTheme.colors.surface3).padding(12.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        sheet.name?.let { name ->
            NameRow(name, copied = sheet.copied == name) {
                sheet.copy(name)
                haptic.copied()
            }
            HorizontalDivider()
            FieldCaption(label)
        }
        Text(
            breakableAddress(sheet.address),
            // Not selectable: the text on screen holds the invisible break marks, Copy gives the address itself.
            modifier = Modifier.semantics {
                contentDescription = label
                stateDescription = sheet.address
            },
            style = MaterialTheme.typography.bodyMedium.leftToRight(),
            fontFamily = FontFamily.Monospace,
        )
        // Nothing of the demo leaves the device, and its address leads nowhere: no Share there.
        val shares = LocalDemo.current == null
        // The default grey is a step too close to the box's background to read.
        val colors = ButtonDefaults.outlinedButtonColors(contentColor = MaterialTheme.colorScheme.onSurface)
        val done = sheet.copied == sheet.address
        val copy = stringResource(R.string.common_copy)
        val copied = stringResource(R.string.common_copied)
        val share = stringResource(R.string.connect_chatgpt_sheet_share)
        val buttons: @Composable (Modifier) -> Unit = { modifier ->
            OutlinedButton(
                onClick = {
                    sheet.copy(sheet.address)
                    haptic.copied()
                },
                // «Copied» is said when it replaces «Copy», which TalkBack does not see; «Copy» coming back is not.
                modifier = modifier.semantics { if (done) liveRegion = LiveRegionMode.Polite },
                colors = colors,
                contentPadding = ButtonDefaults.ButtonWithIconContentPadding,
            ) { ButtonLabel(if (done) R.drawable.ic_check else R.drawable.ic_copy, if (done) copied else copy) }
            if (shares) {
                OutlinedButton(
                    onClick = { share(context, sheet.address) },
                    modifier = modifier,
                    colors = colors,
                    contentPadding = ButtonDefaults.ButtonWithIconContentPadding,
                ) { ButtonLabel(R.drawable.ic_share, share) }
            }
        }
        // Side by side when every label fits on one line, «Copied» too (the buttons do not move after a tap), else one
        // under the other.
        BoxWithConstraints {
            if (labelsFit(listOf(copy, copied, share), (maxWidth - BUTTON_GAP) / 2)) {
                Row(horizontalArrangement = Arrangement.spacedBy(BUTTON_GAP)) { buttons(Modifier.weight(1f)) }
            } else {
                Column(verticalArrangement = Arrangement.spacedBy(8.dp)) { buttons(Modifier.fillMaxWidth()) }
            }
        }
    }
}

/** The connector's name, to type or paste into ChatGPT's «Name», with its copy button. */
@Composable
private fun NameRow(name: String, copied: Boolean, copy: () -> Unit) {
    val caption = stringResource(R.string.ios_bundle_chatgpt_name)
    // The address has a «Copy» of its own: TalkBack hears which of the two this is.
    val label = if (copied) stringResource(R.string.common_copied) else stringResource(R.string.common_copy) + ", " + caption
    Column {
        FieldCaption(caption)
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalAlignment = Alignment.CenterVertically) {
            Text(
                name,
                modifier = Modifier.weight(1f),
                style = MaterialTheme.typography.bodyMedium.leftToRight(),
                fontFamily = FontFamily.Monospace,
            )
            IconButton(onClick = copy, modifier = Modifier.semantics { if (copied) liveRegion = LiveRegionMode.Polite }) {
                Icon(painterResource(if (copied) R.drawable.ic_check else R.drawable.ic_copy), contentDescription = label)
            }
        }
    }
}

/** What a value in the box is; not in the grey of other captions, which is a step too close to the box's background. */
@Composable
private fun FieldCaption(text: String) {
    Text(text, style = MaterialTheme.typography.bodySmall)
}

/** Whether each of [labels] fits on one line of a [ButtonLabel] in a button this wide. */
@Composable
private fun labelsFit(labels: List<String>, button: Dp): Boolean {
    val measurer = rememberTextMeasurer()
    val style = MaterialTheme.typography.labelLarge
    val padding = ButtonDefaults.ButtonWithIconContentPadding
    val sides = padding.calculateLeftPadding(LayoutDirection.Ltr) + padding.calculateRightPadding(LayoutDirection.Ltr)
    val room = with(LocalDensity.current) { (button - sides - BUTTON_ICON - BUTTON_ICON_GAP).toPx() }
    return labels.all { measurer.measure(it, style, softWrap = false).size.width <= room }
}

@Composable
private fun RowScope.ButtonLabel(icon: Int, text: String) {
    Icon(painterResource(icon), contentDescription = null, modifier = Modifier.size(BUTTON_ICON))
    Text(text, modifier = Modifier.padding(start = BUTTON_ICON_GAP))
}

private const val COPIED_MS = 2_000L
private val BUTTON_ICON = 18.dp
private val BUTTON_ICON_GAP = 8.dp
private val BUTTON_GAP = 12.dp

/** The most a step's number grows, its circle with it. */
private const val BADGE_TEXT_SCALE = 1.5f

/** The system's chooser for the address as plain text, so it pastes as it is. */
private fun share(context: Context, address: String) {
    val send = Intent(Intent.ACTION_SEND).setType("text/plain").putExtra(Intent.EXTRA_TEXT, address)
    context.startActivity(Intent.createChooser(send, null))
}

/**
 * One break rule for an address: it may wrap after any `/` but the last, so the last segment never hangs alone
 * («…/mcp/» and «school»).
 */
internal fun breakableAddress(url: String): String {
    val last = url.lastIndexOf('/')
    if (last < 0) return url
    return url.take(last).replace("/", "/" + ZERO_WIDTH_SPACE) + "/" + WORD_JOINER + url.substring(last + 1)
}
