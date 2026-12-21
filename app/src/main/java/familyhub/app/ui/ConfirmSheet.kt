package familyhub.app.ui

import androidx.annotation.DrawableRes
import androidx.annotation.StringRes
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicText
import androidx.compose.foundation.text.TextAutoSize
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.SheetValue
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextDirection
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import familyhub.app.R
import familyhub.app.model.ConfirmSheetModel
import familyhub.app.model.ConfirmSheetModel.Outcome
import familyhub.app.model.ConfirmSheetModel.Phase
import familyhub.app.theme.FamilyHubTheme
import familyhub.app.theme.accentFilledButtonColors
import familyhub.hubkit.confirm.PendingConfirm
import kotlinx.coroutines.delay

/** The tags of the sheet, for tests. */
const val CONFIRM_SHEET_TAG = "confirm.sheet"
const val CONFIRM_CODE_TAG = "confirm.code"

/** From this many seconds left the countdown is red. */
private const val LAST_SECONDS = 15L

/**
 * The confirmation's sheet over the tabs (`fh:ios/FamilyHub/Confirm/ConfirmSheet.swift`, family-hub v1.16.0; what it
 * must show: `fh:docs/PUSH.md`, "On the phone", step 2). A swipe, Back or «Close» leaves the request open; while an answer
 * is on its way nothing closes it.
 *
 * @param launch runs the answer in the app's scope: a rotation must not drop it.
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun ConfirmSheet(model: ConfirmSheetModel, launch: (suspend () -> Unit) -> Unit, close: () -> Unit) {
    val working = model.phase == Phase.Working
    val sheetState = rememberModalBottomSheetState(
        skipPartiallyExpanded = true,
        confirmValueChange = { it != SheetValue.Hidden || model.phase != Phase.Working },
    )
    // A button tapped while the sheet was already sliding away: a sheet that got hidden before the answer ended comes back
    // to show how it ended.
    var hiddenAtWork by remember { mutableStateOf(false) }
    LaunchedEffect(hiddenAtWork, working) {
        if (hiddenAtWork && !working) {
            sheetState.show()
            // Last: it is the effect's key, and a change of it before would cancel the way back.
            hiddenAtWork = false
        }
    }
    ModalBottomSheet(
        onDismissRequest = { if (model.phase == Phase.Working) hiddenAtWork = true else close() },
        sheetState = sheetState,
    ) {
        ConfirmSheetContent(model, launch, close)
    }
}

/** The sheet's content, on its own for a screenshot. */
@Composable
fun ConfirmSheetContent(
    model: ConfirmSheetModel,
    launch: (suspend () -> Unit) -> Unit,
    close: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val phase = model.phase
    LaunchedEffect(model, phase is Phase.Done) {
        while (model.phase !is Phase.Done && model.secondsLeft != null) {
            model.tick()
            delay(TICK_MS)
        }
    }
    Column(modifier.fillMaxWidth().navigationBarsPadding().testTag(CONFIRM_SHEET_TAG)) {
        when (phase) {
            Phase.Ready, Phase.Working -> RequestView(model, working = phase == Phase.Working, launch, close)
            is Phase.Done -> OutcomeView(phase.outcome, close)
            Phase.NotSent -> EndView(R.drawable.ic_warning, FamilyHubTheme.colors.warningText, R.string.confirm_sendfailed) {
                Button(model::tryAgain, Modifier.wideButton(), colors = accentFilledButtonColors()) {
                    Text(stringResource(R.string.confirm_retry))
                }
                OutlinedButton(close, Modifier.wideButton()) { Text(stringResource(R.string.confirm_close)) }
            }
        }
    }
}

/** Shorter than a second, so the shown time is never a whole second behind. */
private const val TICK_MS = 250L

/** The request and its decision. Every text of the module is drawn as it is, never as a link. */
@Composable
private fun ColumnScope.RequestView(
    model: ConfirmSheetModel,
    working: Boolean,
    launch: (suspend () -> Unit) -> Unit,
    close: () -> Unit,
) {
    val request = model.request
    Row(Modifier.fillMaxWidth().padding(start = 24.dp, end = 12.dp), verticalAlignment = Alignment.CenterVertically) {
        Text(
            stringResource(R.string.confirm_title),
            modifier = Modifier.weight(1f).semantics { heading() },
            style = MaterialTheme.typography.titleMedium,
        )
        TextButton(onClick = close, enabled = !working) { Text(stringResource(R.string.confirm_close)) }
    }
    Column(
        Modifier.weight(1f, fill = false).verticalScroll(rememberScrollState()).padding(horizontal = 24.dp, vertical = 8.dp),
        verticalArrangement = Arrangement.spacedBy(16.dp),
    ) {
        Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
            Text(
                stringResource(R.string.confirm_from, request.moduleLabel),
                style = MaterialTheme.typography.bodyMedium,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
            Text(request.title, style = MaterialTheme.typography.titleLarge.ownDirection(), fontWeight = FontWeight.SemiBold)
            request.lines.forEach { Text(it, style = MaterialTheme.typography.bodyLarge.ownDirection()) }
        }
        CodeCard(request.code, model.secondsLeft)
        request.receiver?.let { ReceiverRow(it) }
        if (!model.canApprove) {
            Text(
                stringResource(R.string.android_confirm_on_iphone),
                // It may appear after «Approve» was tapped: a screen reader says why the button went.
                modifier = Modifier.semantics { liveRegion = LiveRegionMode.Polite },
                style = MaterialTheme.typography.bodyMedium,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
        }
    }
    Buttons {
        if (working) {
            Box(Modifier.fillMaxWidth().padding(vertical = 8.dp), contentAlignment = Alignment.Center) {
                CircularProgressIndicator()
            }
        } else {
            if (model.canApprove) {
                Button({ launch { model.approve() } }, Modifier.wideButton(), colors = accentFilledButtonColors()) {
                    Text(stringResource(R.string.confirm_approve))
                }
            }
            OutlinedButton(
                onClick = { launch { model.deny() } },
                modifier = Modifier.wideButton(),
                colors = ButtonDefaults.outlinedButtonColors(contentColor = FamilyHubTheme.colors.dangerText),
            ) { Text(stringResource(R.string.confirm_deny)) }
        }
    }
}

/** The code the person compares with the one they were shown, large and on one line, and the time left. */
@Composable
private fun CodeCard(code: String, secondsLeft: Long?) {
    val quiet = MaterialTheme.colorScheme.onSurfaceVariant
    Surface(Modifier.fillMaxWidth(), shape = RoundedCornerShape(16.dp), color = FamilyHubTheme.colors.surface3.copy(alpha = 0.5f)) {
        Column(
            Modifier.padding(horizontal = 16.dp, vertical = 14.dp),
            horizontalAlignment = Alignment.CenterHorizontally,
            verticalArrangement = Arrangement.spacedBy(6.dp),
        ) {
            Text(stringResource(R.string.confirm_code), style = MaterialTheme.typography.bodySmall, color = quiet)
            BasicText(
                code,
                modifier = Modifier.testTag(CONFIRM_CODE_TAG),
                style = TextStyle(
                    color = MaterialTheme.colorScheme.onSurface,
                    fontFamily = FontFamily.Monospace,
                    fontWeight = FontWeight.Bold,
                    letterSpacing = 6.sp,
                    textAlign = TextAlign.Center,
                    // Latin letters and digits, in this order in a right-to-left language too.
                    textDirection = TextDirection.Ltr,
                ),
                maxLines = 1,
                softWrap = false,
                autoSize = TextAutoSize.StepBased(minFontSize = 16.sp, maxFontSize = 44.sp),
            )
            Text(
                stringResource(R.string.confirm_code_hint),
                style = MaterialTheme.typography.bodySmall,
                color = quiet,
                textAlign = TextAlign.Center,
            )
            if (secondsLeft != null) {
                Text(
                    stringResource(R.string.confirm_expires, AppFormat.countdown(secondsLeft, LocalConfiguration.current.locales[0])),
                    style = MaterialTheme.typography.bodySmall.copy(fontFeatureSettings = "tnum"),
                    color = if (secondsLeft <= LAST_SECONDS) FamilyHubTheme.colors.dangerText else quiet,
                )
            }
        }
    }
}

/** Whom the request is for, or whom it pairs: the name and the fingerprint of its key. */
@Composable
private fun ReceiverRow(receiver: PendingConfirm.Receiver) {
    Row(
        Modifier.fillMaxWidth().semantics(mergeDescendants = true) {},
        horizontalArrangement = Arrangement.spacedBy(12.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Icon(painterResource(R.drawable.ic_laptop), contentDescription = null, tint = MaterialTheme.colorScheme.onSurfaceVariant)
        Column {
            Text(receiver.name, style = MaterialTheme.typography.titleSmall.ownDirection())
            Text(
                stringResource(R.string.confirm_fingerprint),
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
            Text(
                receiver.fingerprint,
                style = MaterialTheme.typography.bodyMedium.copy(textDirection = TextDirection.Ltr),
                fontFamily = FontFamily.Monospace,
            )
        }
    }
}

/** How it ended. */
@Composable
private fun ColumnScope.OutcomeView(outcome: Outcome, close: () -> Unit) {
    val quiet = MaterialTheme.colorScheme.onSurfaceVariant
    val (icon, color, text) = when (outcome) {
        Outcome.Approved -> Triple(R.drawable.ic_check_circle, FamilyHubTheme.colors.successText, R.string.confirm_done_approved)
        Outcome.Denied -> Triple(R.drawable.ic_close, quiet, R.string.confirm_done_denied)
        Outcome.Expired -> Triple(R.drawable.ic_clock, quiet, R.string.confirm_expired)
        is Outcome.Decided -> when (outcome.state) {
            "approved" -> Triple(R.drawable.ic_check, quiet, R.string.confirm_decided_approved)
            "denied" -> Triple(R.drawable.ic_close, quiet, R.string.confirm_decided_denied)
            else -> Triple(R.drawable.ic_clock, quiet, R.string.confirm_settled)
        }
    }
    EndView(icon, color, text) {
        Button(close, Modifier.wideButton(), colors = accentFilledButtonColors()) { Text(stringResource(R.string.confirm_close)) }
    }
}

/** An icon and one sentence, read out by a screen reader when it replaces the request, over [buttons]. */
@Composable
private fun ColumnScope.EndView(
    @DrawableRes icon: Int,
    color: Color,
    @StringRes text: Int,
    buttons: @Composable ColumnScope.() -> Unit,
) {
    Column(
        Modifier
            .weight(1f, fill = false)
            .verticalScroll(rememberScrollState())
            .fillMaxWidth()
            .padding(horizontal = 24.dp, vertical = 32.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.spacedBy(16.dp),
    ) {
        Icon(painterResource(icon), contentDescription = null, modifier = Modifier.size(56.dp), tint = color)
        Text(
            stringResource(text),
            modifier = Modifier.semantics { liveRegion = LiveRegionMode.Polite },
            style = MaterialTheme.typography.titleLarge,
            textAlign = TextAlign.Center,
        )
    }
    Buttons(buttons)
}

@Composable
private fun Buttons(content: @Composable ColumnScope.() -> Unit) {
    Column(
        Modifier.fillMaxWidth().padding(horizontal = 24.dp, vertical = 12.dp),
        verticalArrangement = Arrangement.spacedBy(8.dp),
        content = content,
    )
}

/** The module writes in its own language: an English line in an Arabic app still reads left to right. */
private fun TextStyle.ownDirection(): TextStyle = copy(textDirection = TextDirection.Content)

private fun Modifier.wideButton(): Modifier = fillMaxWidth().heightIn(min = 52.dp)
