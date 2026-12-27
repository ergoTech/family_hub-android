package familyhub.app.ui.tabs

import android.content.Context
import android.os.Build
import androidx.annotation.StringRes
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.text.selection.SelectionContainer
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.hapticfeedback.HapticFeedback
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.testTag
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import familyhub.app.R
import familyhub.app.model.ModuleTabModel
import familyhub.app.model.TabScreen
import familyhub.app.ui.DialogText
import familyhub.app.ui.LocalDemo
import familyhub.app.ui.copied
import familyhub.app.ui.family.QrCodeView
import familyhub.app.ui.isLargeText
import familyhub.app.ui.leftToRight
import familyhub.app.ui.onboarding.openInBrowser
import familyhub.app.ui.ownDirection
import familyhub.app.ui.readableLines
import familyhub.app.ui.rowStart
import familyhub.app.ui.services.copyToClipboard
import familyhub.hubkit.tabs.TabSearch
import familyhub.hubkit.tabs.TabTone
import java.text.NumberFormat
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.launch

// The generic elements of a module's tab since family-hub v1.18.0 (`fh:docs/CONTRACT.md`, "Tabs": the attention card,
// section search, actions the apps run, the `qr` and `steps` blocks): `AttentionCard.swift`, `SectionHeader.swift` and
// `TabBlockViews.swift` of `fh:ios/FamilyHub/UI/TabElements/`, family-hub v1.22.0. Each is drawn from the contract's
// fields: nothing here knows a module.

/** The most lines of an attention card's title at the usual text sizes (`contract.TabAttention.Title`). */
private const val ATTENTION_LINES = 3

/**
 * What waits for the person: the tone's sign, the module's title, the subtitle that says whose words it quotes, and one
 * full-width button. The header above it is the app's; the card itself is never drawn as the hub's own voice.
 */
@Composable
internal fun AttentionCard(attention: TabScreen.Attention, act: () -> Unit) {
    Column(Modifier.fillMaxWidth().padding(16.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
        val texts = @Composable { modifier: Modifier ->
            Column(modifier, verticalArrangement = Arrangement.spacedBy(4.dp)) {
                Text(
                    attention.title,
                    modifier = Modifier.semantics { testTag = "attention.title" },
                    textAlign = rowStart(),
                    style = MaterialTheme.typography.bodyLarge.ownDirection(),
                    maxLines = readableLines(ATTENTION_LINES),
                    overflow = TextOverflow.Ellipsis,
                )
                attention.subtitle?.let {
                    Text(
                        withDotsKept(it),
                        textAlign = rowStart(),
                        style = MaterialTheme.typography.bodyMedium.ownDirection(),
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
            }
        }
        val sign = @Composable { StatusSymbol(if (attention.tone == TabTone.Danger) DANGER_SIGN else "attention", attention.tone.color(), 24.dp.scaled()) }
        val merged = Modifier.fillMaxWidth().semantics(mergeDescendants = true) { }
        if (isLargeText()) {
            Column(merged, verticalArrangement = Arrangement.spacedBy(8.dp)) {
                sign()
                texts(Modifier)
            }
        } else {
            Row(merged, horizontalArrangement = Arrangement.spacedBy(16.dp)) {
                sign()
                texts(Modifier.weight(1f))
            }
        }
        FilledTonalButton(
            onClick = act,
            modifier = Modifier.fillMaxWidth().semantics { testTag = "attention.action" },
            contentPadding = PaddingValues(horizontal = 16.dp, vertical = 12.dp),
        ) {
            attention.action.icon?.let {
                Icon(
                    painterResource(TabIconRes.orNeutral(it)), contentDescription = null,
                    modifier = Modifier.padding(end = 8.dp).size(18.dp.scaled()),
                )
            }
            Text(attention.action.title, textAlign = TextAlign.Center)
        }
    }
}

/** The magnifier in a section's header: opens the section's own page with its search focused. */
@Composable
internal fun SearchButton(section: String, search: TabSearch, open: () -> Unit) {
    IconButton(onClick = open, modifier = Modifier.semantics { testTag = "sectionSearch.$section" }) {
        Icon(
            painterResource(R.drawable.ic_search),
            contentDescription = search.placeholder ?: stringResource(R.string.ios_tabs_search),
            tint = MaterialTheme.colorScheme.primary,
        )
    }
}

/**
 * A code to type, copy or scan. A phone cannot scan its own screen, so the code comes first ([caption], else [text]) and
 * the QR code only when it is asked for, for another device's camera. «Copy» copies [text], what a scan gives.
 */
@Composable
internal fun QrBlock(text: String, caption: String?, snackbar: SnackbarHostState) {
    val copy = rememberCopy(snackbar)
    var shown by rememberSaveable(text) { mutableStateOf(false) }
    Column(
        Modifier.fillMaxWidth().padding(16.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.spacedBy(16.dp),
    ) {
        if (shown) QrCodeView(text, stringResource(R.string.ios_tabs_qr_label), Modifier.semantics { testTag = "qr.image" })
        SelectionContainer(Modifier.semantics { testTag = "qr.code" }) {
            CodeText(caption ?: text, MaterialTheme.typography.titleLarge, textAlign = TextAlign.Center)
        }
        FlowRow(
            horizontalArrangement = Arrangement.spacedBy(8.dp, Alignment.CenterHorizontally),
            verticalArrangement = Arrangement.spacedBy(8.dp),
            itemVerticalAlignment = Alignment.CenterVertically,
        ) {
            BlockButton(R.string.ios_tabs_qr_copy, "qr.copy") { copy(text) }
            if (!shown) BlockButton(R.string.ios_tabs_qr_show, "qr.show") { shown = true }
        }
    }
}

@Composable
private fun BlockButton(@StringRes title: Int, tag: String, onClick: () -> Unit) {
    FilledTonalButton(onClick = onClick, modifier = Modifier.semantics { testTag = tag }) {
        Text(stringResource(title), textAlign = TextAlign.Center)
    }
}

/** A key or a code: every character apart from the others, and left to right in any language. */
@Composable
internal fun CodeText(code: String, style: TextStyle, color: Color = Color.Unspecified, textAlign: TextAlign = rowStart()) {
    Text(code, color = color, textAlign = textAlign, style = style.leftToRight(), fontFamily = FontFamily.Monospace)
}

/** Numbered steps, each number in a circle before its words. */
@Composable
internal fun StepsBlock(steps: List<String>) {
    val numbers = NumberFormat.getIntegerInstance(LocalConfiguration.current.locales[0])
    Column(Modifier.fillMaxWidth().padding(16.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
        steps.forEachIndexed { index, step ->
            Row(
                Modifier.fillMaxWidth().semantics(mergeDescendants = true) { },
                horizontalArrangement = Arrangement.spacedBy(12.dp),
            ) {
                Box(
                    Modifier.size(24.dp.scaled()).background(MaterialTheme.colorScheme.secondaryContainer, CircleShape),
                    contentAlignment = Alignment.Center,
                ) {
                    Text(
                        numbers.format(index + 1),
                        style = MaterialTheme.typography.labelMedium,
                        fontWeight = FontWeight.SemiBold,
                        color = MaterialTheme.colorScheme.onSecondaryContainer,
                        maxLines = 1,
                        softWrap = false,
                    )
                }
                Text(
                    step,
                    modifier = Modifier.weight(1f),
                    textAlign = rowStart(),
                    style = MaterialTheme.typography.bodyLarge.ownDirection(),
                )
            }
        }
    }
}

/**
 * What the tab's links, copies and live screens show, on the screen of the tab in front: the host of a link before it
 * opens, the offer of a live screen's web page, and the clipboard or the browser itself.
 */
@Composable
internal fun ModuleTabLinks(model: ModuleTabModel, snackbar: SnackbarHostState) {
    val context = LocalContext.current
    val demo = LocalDemo.current
    val copy = rememberCopy(snackbar)
    // In the demo nothing leaves the app: it says so.
    val open = { url: String -> if (demo != null) demo.explainDemo(R.string.demo_cant_link) else openInBrowser(context, url) }
    val handover = model.handover
    LaunchedEffect(handover) {
        if (handover == null || !model.consumeHandover(handover)) return@LaunchedEffect
        when (handover) {
            is ModuleTabModel.Handover.Copy -> copy(handover.text)
            is ModuleTabModel.Handover.Open -> open(handover.url)
        }
    }
    model.linking?.let { link ->
        OpenDialog(
            stringResource(R.string.ios_tabs_link_title), stringResource(R.string.ios_tabs_link_message, link.host),
            dismiss = { model.linking = null }, open = { open(link.url) },
        )
    }
    model.liveOffer?.let { offer ->
        OpenDialog(
            stringResource(R.string.android_live_web_title), stringResource(R.string.android_live_web_text, offer.host),
            dismiss = { model.liveOffer = null }, open = { open(offer.url) },
        )
    }
}

@Composable
private fun OpenDialog(title: String, text: String, dismiss: () -> Unit, open: () -> Unit) {
    AlertDialog(
        onDismissRequest = dismiss,
        title = { Text(title) },
        text = { DialogText(text) },
        confirmButton = {
            TextButton(
                onClick = {
                    dismiss()
                    open()
                },
            ) { Text(stringResource(R.string.ios_tabs_link_open)) }
        },
        dismissButton = { TextButton(onClick = dismiss) { Text(stringResource(R.string.common_cancel)) } },
    )
}

/** Copies a text of the module; says «Copied» where the system does not (before Android 13). */
@Composable
private fun rememberCopy(snackbar: SnackbarHostState): (String) -> Unit {
    val context: Context = LocalContext.current
    val haptic: HapticFeedback = LocalHapticFeedback.current
    val scope: CoroutineScope = rememberCoroutineScope()
    val copied = stringResource(R.string.ios_tabs_copied)
    return { text ->
        // A module copies a pairing code or a link that opens to whoever holds it: the system's preview hides it.
        copyToClipboard(context, label = "", value = text, sensitive = true)
        haptic.copied()
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.TIRAMISU) scope.launch { snackbar.showSnackbar(copied) }
    }
}
