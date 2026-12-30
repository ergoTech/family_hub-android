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
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.text.TextAutoSize
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.ModalBottomSheetProperties
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.SheetValue
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.KeyboardCapitalization
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextDirection
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.window.SecureFlagPolicy
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.LifecycleEventEffect
import familyhub.app.R
import familyhub.app.model.ConfirmSheetModel
import familyhub.app.model.ConfirmSheetModel.DenyOnly
import familyhub.app.model.ConfirmSheetModel.Outcome
import familyhub.app.model.ConfirmSheetModel.Phase
import familyhub.app.model.ConfirmSheetModel.Problem
import familyhub.app.model.ConfirmSheetModel.TrustWarning
import familyhub.app.theme.FamilyHubTheme
import familyhub.app.theme.accentFilledButtonColors
import familyhub.app.ui.onboarding.CameraXQrCamera
import familyhub.app.ui.onboarding.QrCamera
import familyhub.hubkit.confirm.ConfirmReason
import familyhub.hubkit.confirm.MintFacts
import familyhub.hubkit.confirm.ReceiverPin
import familyhub.hubkit.confirm.ReceiverStatus
import familyhub.hubkit.confirm.TrustCheck
import kotlinx.coroutines.delay
import java.time.Instant

/** The tags of the sheet, for tests. */
const val CONFIRM_SHEET_TAG = "confirm.sheet"
const val CONFIRM_CODE_TAG = "confirm.code"
const val CONFIRM_PAIR_CODE_TAG = "confirm.pair.code"

/** From this many seconds left the countdown is red. */
private const val LAST_SECONDS = 15L

/**
 * The confirmation's sheet over the tabs (`fh:ios/FamilyHub/Confirm/ConfirmSheet.swift`, family-hub v1.23.0; what it
 * must show: `fh:docs/PUSH.md`, "On the phone", step 2). A swipe, Back or «Close» leaves the request open; while an answer
 * is on its way nothing closes it. The values of `show` are in no screenshot, recording or list of recent apps, and go when
 * the app leaves the front.
 *
 * @param camera reads a pairing's QR code.
 * @param launch runs the answer in the app's scope: a rotation must not drop it.
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun ConfirmSheet(
    model: ConfirmSheetModel,
    launch: (suspend () -> Unit) -> Unit,
    close: () -> Unit,
    camera: QrCamera = CameraXQrCamera,
) {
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
        // The sheet is a window of its own. Secure from the start, not only once the values are on it.
        properties = ModalBottomSheetProperties(
            securePolicy = if (model.checked?.showSeconds != null) SecureFlagPolicy.SecureOn else SecureFlagPolicy.Inherit,
        ),
    ) {
        ConfirmSheetContent(model, launch, close, camera = camera)
    }
}

/** The sheet's content, on its own for a screenshot. */
@Composable
fun ConfirmSheetContent(
    model: ConfirmSheetModel,
    launch: (suspend () -> Unit) -> Unit,
    close: () -> Unit,
    modifier: Modifier = Modifier,
    camera: QrCamera = CameraXQrCamera,
) {
    val phase = model.phase
    LifecycleEventEffect(Lifecycle.Event.ON_RESUME) { model.enterFront() }
    LifecycleEventEffect(Lifecycle.Event.ON_PAUSE) { model.leaveFront() }
    LaunchedEffect(model, phase is Phase.Done, model.secondsLeft != null) {
        while (model.phase !is Phase.Done && model.secondsLeft != null) {
            model.tick()
            delay(TICK_MS)
        }
    }
    Column(modifier.fillMaxWidth().navigationBarsPadding().testTag(CONFIRM_SHEET_TAG)) {
        when (phase) {
            Phase.Loading -> LoadingView(close)
            Phase.Ready, Phase.Working -> RequestView(model, working = phase == Phase.Working, launch, close, camera)
            Phase.Trusting -> TrustView(model, launch, close)
            is Phase.Showing -> ShownView(model, phase.until)
            is Phase.Done -> {
                if (phase.outcome.isApproval) HapticOnce(phase.outcome) { success() }
                OutcomeView(phase.outcome, model.checked?.receiverName.orEmpty(), close)
            }
            Phase.NotSent -> ProblemView(R.string.confirm_sendfailed, retry = model::tryAgain, close)
            is Phase.Failed -> when (phase.problem) {
                Problem.LOAD -> ProblemView(R.string.confirm_loadfailed, retry = { launch { model.load() } }, close)
                Problem.SEND -> ProblemView(R.string.confirm_sendfailed, retry = null, close)
                Problem.KEYS_GONE -> ProblemView(R.string.confirm_keysgone, retry = null, close)
                Problem.DEVICE -> ProblemView(R.string.confirm_notsent, retry = model::tryAgain, close)
            }
        }
    }
}

/** Shorter than a second, so the shown time is never a whole second behind. */
private const val TICK_MS = 250L

private val Outcome.isApproval: Boolean
    get() = this == Outcome.Approved || this == Outcome.Shown || this is Outcome.Sent || this is Outcome.Paired

/** The sheet's name and «Close». */
@Composable
private fun TitleRow(close: () -> Unit, enabled: Boolean = true) {
    Row(Modifier.fillMaxWidth().padding(start = 24.dp, end = 12.dp), verticalAlignment = Alignment.CenterVertically) {
        Text(
            stringResource(R.string.confirm_title),
            modifier = Modifier.weight(1f).semantics { heading() },
            style = MaterialTheme.typography.titleMedium,
        )
        TextButton(onClick = close, enabled = enabled) { Text(stringResource(R.string.confirm_close)) }
    }
}

@Composable
private fun LoadingView(close: () -> Unit) {
    TitleRow(close)
    Box(Modifier.fillMaxWidth().padding(vertical = 64.dp), contentAlignment = Alignment.Center) { CircularProgressIndicator() }
}

/** What scrolls between the title and the buttons. */
@Composable
private fun ColumnScope.Body(content: @Composable ColumnScope.() -> Unit) {
    Column(
        Modifier.weight(1f, fill = false).verticalScroll(rememberScrollState()).padding(horizontal = 24.dp, vertical = 8.dp),
        verticalArrangement = Arrangement.spacedBy(16.dp),
        content = content,
    )
}

/** The request and its decision. Every text of the module is drawn as it is, never as a link. */
@Composable
private fun ColumnScope.RequestView(
    model: ConfirmSheetModel,
    working: Boolean,
    launch: (suspend () -> Unit) -> Unit,
    close: () -> Unit,
    camera: QrCamera,
) {
    val facts = model.facts ?: return
    val checked = model.checked
    val pairing = checked?.trust
    // Of any other request's receiver the trust step warns.
    val warned = pairing != null && model.trustWarning != null
    TitleRow(close, enabled = !working)
    Body {
        // What this phone saves is the phone's own word and goes first; the title is only the module's.
        model.mintFacts?.let { MintView(model, it) }
        Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
            Text(
                stringResource(R.string.confirm_from, facts.moduleLabel),
                style = MaterialTheme.typography.bodyMedium,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
            Text(facts.title, style = MaterialTheme.typography.titleLarge.ownDirection(), fontWeight = FontWeight.SemiBold)
            facts.lines.forEach { Text(it, style = MaterialTheme.typography.bodyLarge.ownDirection()) }
        }
        // A pairing has no code to compare by eye: the app checks the receiver's own.
        if (pairing == null) CodeCard(facts.code, model.secondsLeft)
        if (checked != null && checked.expected.isNotEmpty()) {
            FactList(stringResource(R.string.confirm_checked)) {
                checked.expected.forEach { (key, value) -> Fact(R.drawable.ic_check, model.label(key) ?: key, value) }
            }
        }
        val receiver = facts.receiver
        when {
            pairing != null -> PairingView(model, pairing.name, working, camera)
            checked != null && receiver != null -> CheckedReceiver(receiver.name, model.status)
            receiver != null -> ReceiverRow(receiver.name, receiver.fingerprint)
            checked?.showSeconds != null -> Quiet(stringResource(R.string.confirm_show_info))
        }
        model.denyOnly?.let {
            Quiet(
                stringResource(
                    when (it) {
                        DenyOnly.NO_KEYS -> R.string.confirm_nokeys
                        DenyOnly.UNSUPPORTED -> R.string.android_confirm_unsupported
                        DenyOnly.OTHER_DEVICE -> R.string.confirm_otherdevice
                    },
                ),
                // It may appear after «Approve» was tapped: a screen reader says why the button went.
                Modifier.semantics { liveRegion = LiveRegionMode.Polite },
            )
        }
    }
    Buttons {
        if (working) {
            Box(Modifier.fillMaxWidth().padding(vertical = 8.dp), contentAlignment = Alignment.Center) {
                CircularProgressIndicator()
            }
        } else {
            val approve: @Composable () -> Unit = {
                if (model.canApprove) {
                    YesButton(R.string.confirm_approve, filled = !warned, enabled = model.isApprovable) {
                        launch { model.approve() }
                    }
                }
            }
            val deny: @Composable () -> Unit = { NoButton(R.string.confirm_deny) { launch { model.deny() } } }
            Decision(warned, approve, deny)
        }
    }
}

/** Under a warning the refusal comes first, and the approval is not the filled button. */
@Composable
private fun Decision(warned: Boolean, yes: @Composable () -> Unit, no: @Composable () -> Unit) {
    if (warned) no()
    yes()
    if (!warned) no()
}

@Composable
private fun YesButton(@StringRes title: Int, filled: Boolean, enabled: Boolean = true, onClick: () -> Unit) {
    if (filled) {
        Button(onClick, Modifier.wideButton(), enabled = enabled, colors = accentFilledButtonColors()) { Text(stringResource(title)) }
    } else {
        // Not the filled one under a warning, but not one that looks disabled either.
        OutlinedButton(
            onClick = onClick,
            modifier = Modifier.wideButton(),
            enabled = enabled,
            colors = ButtonDefaults.outlinedButtonColors(contentColor = MaterialTheme.colorScheme.primary),
        ) { Text(stringResource(title)) }
    }
}

@Composable
private fun NoButton(@StringRes title: Int, onClick: () -> Unit) {
    OutlinedButton(
        onClick = onClick,
        modifier = Modifier.wideButton(),
        colors = ButtonDefaults.outlinedButtonColors(contentColor = FamilyHubTheme.colors.dangerText),
    ) { Text(stringResource(title)) }
}

@Composable
private fun Quiet(text: String, modifier: Modifier = Modifier) {
    Text(text, modifier, style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
}

/** A heading over rows of a name and a value. */
@Composable
private fun FactList(title: String, rows: @Composable ColumnScope.() -> Unit) {
    Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
        Text(
            title,
            modifier = Modifier.semantics { heading() },
            style = MaterialTheme.typography.titleSmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
        rows()
    }
}

/** One under another, so a long value is read in full. */
@Composable
private fun Fact(@DrawableRes icon: Int, name: String, value: String) {
    Row(
        Modifier.fillMaxWidth().semantics(mergeDescendants = true) {},
        horizontalArrangement = Arrangement.spacedBy(12.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Icon(painterResource(icon), contentDescription = null, tint = MaterialTheme.colorScheme.onSurfaceVariant)
        Column {
            Text(
                name,
                style = MaterialTheme.typography.bodySmall.ownDirection(),
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
            Text(value, style = MaterialTheme.typography.bodyLarge.ownDirection())
        }
    }
}

/**
 * What a mint saves on this phone: the site first, then every given value in full, so that a password a lying hub put among
 * them would show, then what the phone makes, by its length only.
 */
@Composable
private fun MintView(model: ConfirmSheetModel, facts: MintFacts) {
    FactList(stringResource(R.string.confirm_mint_header)) {
        facts.given.forEach { given ->
            val name = model.label(given.key)
                ?: if (given.isWebsite) stringResource(R.string.confirm_mint_website) else MintFacts.plainKey(given.key)
            Fact(if (given.isWebsite) R.drawable.ic_lucide_globe else R.drawable.ic_lock, name, given.shown)
        }
        facts.made.forEach { made ->
            Fact(
                R.drawable.ic_key,
                model.label(made.key) ?: MintFacts.plainKey(made.key),
                pluralStringResource(R.plurals.android_confirm_mint_made, made.length, made.length),
            )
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
            if (secondsLeft != null) Countdown(secondsLeft)
        }
    }
}

@Composable
private fun Countdown(secondsLeft: Long) {
    Text(
        stringResource(R.string.confirm_expires, AppFormat.countdown(secondsLeft, LocalConfiguration.current.locales[0])),
        style = MaterialTheme.typography.bodySmall.copy(fontFeatureSettings = "tnum"),
        color = if (secondsLeft <= LAST_SECONDS) FamilyHubTheme.colors.dangerText else MaterialTheme.colorScheme.onSurfaceVariant,
    )
}

/** Whom the request is for: the name, the fingerprint of its key and where it [standing] with this phone. */
@Composable
private fun ReceiverRow(name: String, fingerprint: String?, standing: Pair<String, Color>? = null) {
    Row(
        Modifier.fillMaxWidth().semantics(mergeDescendants = true) {},
        horizontalArrangement = Arrangement.spacedBy(12.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Icon(painterResource(R.drawable.ic_laptop), contentDescription = null, tint = MaterialTheme.colorScheme.onSurfaceVariant)
        Column {
            Text(name, style = MaterialTheme.typography.titleSmall.ownDirection())
            if (fingerprint != null) {
                Text(
                    stringResource(R.string.confirm_fingerprint),
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
                Fingerprint(fingerprint)
            }
            standing?.let { (text, color) -> Text(text, style = MaterialTheme.typography.bodySmall, color = color) }
        }
    }
}

@Composable
private fun Fingerprint(text: String, style: TextStyle = MaterialTheme.typography.bodyMedium) {
    Text(text, style = style.copy(textDirection = TextDirection.Ltr), fontFamily = FontFamily.Monospace)
}

@Composable
private fun CheckedReceiver(name: String, status: ReceiverStatus) {
    val colors = FamilyHubTheme.colors
    val (fingerprint, standing) = when (status) {
        ReceiverStatus.None -> null to null
        is ReceiverStatus.New -> status.fingerprint to (stringResource(R.string.confirm_receiver_new) to colors.warningText)
        is ReceiverStatus.Pinned ->
            status.fingerprint to (stringResource(R.string.confirm_receiver_pinned, day(status.since)) to colors.successText)
        is ReceiverStatus.Changed -> status.offered to (stringResource(R.string.confirm_changed_title) to colors.dangerText)
        ReceiverStatus.BadKey -> null to (stringResource(R.string.confirm_badkey) to colors.dangerText)
        ReceiverStatus.Unknown -> null to (stringResource(R.string.confirm_receiver_unknown) to colors.warningText)
    }
    FactList(stringResource(R.string.confirm_receiver)) { ReceiverRow(name, fingerprint, standing) }
}

@Composable
private fun day(time: Instant): String = AppFormat.day(time, LocalConfiguration.current.locales[0])

/**
 * A pairing's receiver: its name, what it will get, and how its key compares with the code the person entered on this phone:
 * in the form that began the pairing, or here. There is never a code to compare by eye.
 */
@Composable
private fun PairingView(model: ConfirmSheetModel, name: String, working: Boolean, camera: QrCamera) {
    val check = model.trustCheck
    FactList(stringResource(R.string.confirm_pair_header)) {
        ReceiverRow(name, fingerprint = null)
        Quiet(stringResource(R.string.confirm_pair_receives, name, model.facts?.moduleLabel.orEmpty()))
        if (model.codeOnSheet && check != null) CodeEntry(model, name, enabled = !working, camera)
        when {
            check is TrustCheck.Matches ->
                Said(R.drawable.ic_check_circle, FamilyHubTheme.colors.successText, stringResource(R.string.confirm_pair_match))
            check is TrustCheck.Mismatch && !model.codeOnSheet -> Said(
                R.drawable.ic_warning,
                FamilyHubTheme.colors.dangerText,
                stringResource(R.string.confirm_pair_mismatch_title),
                stringResource(R.string.confirm_pair_mismatch_text),
            )
            model.isWrongEntry ->
                Said(R.drawable.ic_warning, FamilyHubTheme.colors.dangerText, stringResource(R.string.confirm_pair_wrong, name))
        }
        if (model.status == ReceiverStatus.Unknown) {
            Text(
                stringResource(R.string.confirm_receiver_unknown),
                style = MaterialTheme.typography.bodySmall,
                color = FamilyHubTheme.colors.warningText,
            )
        }
        model.secondsLeft?.let { Countdown(it) }
    }
    model.trustWarning?.let { WarningCard(it, model.facts?.moduleLabel.orEmpty(), R.string.confirm_pair_repair) }
    TrustedList(model.trusted, model.facts?.moduleLabel.orEmpty())
}

/** One sentence with its sign, read out when it appears. */
@Composable
private fun Said(@DrawableRes icon: Int, color: Color, title: String, text: String? = null) {
    Row(
        Modifier.fillMaxWidth().semantics(mergeDescendants = true) { liveRegion = LiveRegionMode.Polite },
        horizontalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        Icon(painterResource(icon), contentDescription = null, tint = color)
        Column {
            Text(title, style = MaterialTheme.typography.titleSmall, color = color)
            text?.let { Text(it, style = MaterialTheme.typography.bodyMedium, color = color) }
        }
    }
}

/** The receiver's code, scanned from its QR code or typed. */
@Composable
private fun CodeEntry(model: ConfirmSheetModel, name: String, enabled: Boolean, camera: QrCamera) {
    var scanning by rememberSaveable { mutableStateOf(false) }
    val context = LocalContext.current
    Text(stringResource(R.string.confirm_pair_enter, name), style = MaterialTheme.typography.bodyMedium)
    if (remember(camera, context) { camera.isAvailable(context) }) {
        OutlinedButton(onClick = { scanning = true }, modifier = Modifier.wideButton(), enabled = enabled) {
            Icon(painterResource(R.drawable.ic_qr_scan), contentDescription = null, modifier = Modifier.size(18.dp))
            Text(stringResource(R.string.confirm_pair_scan), modifier = Modifier.padding(start = 8.dp))
        }
    }
    OutlinedTextField(
        value = model.enteredCode,
        onValueChange = { model.enteredCode = it },
        modifier = Modifier.fillMaxWidth().testTag(CONFIRM_PAIR_CODE_TAG),
        enabled = enabled,
        label = { Text(stringResource(R.string.confirm_pair_type)) },
        textStyle = MaterialTheme.typography.bodyLarge.copy(fontFamily = FontFamily.Monospace, textDirection = TextDirection.Ltr),
        keyboardOptions = KeyboardOptions(
            capitalization = KeyboardCapitalization.Characters,
            autoCorrectEnabled = false,
            keyboardType = KeyboardType.Ascii,
            imeAction = ImeAction.Done,
        ),
        singleLine = true,
        isError = model.isWrongEntry,
    )
    if (scanning) {
        ConfirmScanDialog(camera, close = { scanning = false }) { code ->
            model.enteredCode = code
            scanning = false
        }
    }
}

/**
 * The trust step for a receiver this phone has not seen: compare the fingerprint, then trust it (and approve) or not
 * (denied). It warns when the module already sends to another one, loudest when that has the same name.
 */
@Composable
private fun ColumnScope.TrustView(model: ConfirmSheetModel, launch: (suspend () -> Unit) -> Unit, close: () -> Unit) {
    val warning = model.trustWarning
    val module = model.facts?.moduleLabel.orEmpty()
    TitleRow(close)
    Body {
        Column(
            Modifier.fillMaxWidth(),
            horizontalAlignment = Alignment.CenterHorizontally,
            verticalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            Icon(
                painterResource(if (warning == null) R.drawable.ic_laptop else R.drawable.ic_warning),
                contentDescription = null,
                modifier = Modifier.size(48.dp),
                tint = if (warning == null) MaterialTheme.colorScheme.primary else FamilyHubTheme.colors.dangerText,
            )
            Text(
                stringResource(R.string.confirm_trust_title, model.checked?.receiverName.orEmpty()),
                modifier = Modifier.semantics { heading() },
                style = MaterialTheme.typography.titleLarge,
                fontWeight = FontWeight.SemiBold,
                textAlign = TextAlign.Center,
            )
            (model.status as? ReceiverStatus.New)?.let { new ->
                Column(horizontalAlignment = Alignment.CenterHorizontally) {
                    Text(
                        stringResource(R.string.confirm_fingerprint),
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                    Fingerprint(new.fingerprint, MaterialTheme.typography.titleLarge.copy(textAlign = TextAlign.Center))
                }
            }
        }
        if (warning != null) WarningCard(warning, module, R.string.confirm_trust_repair)
        Quiet(stringResource(R.string.confirm_trust_text))
        TrustedList(model.trusted, module)
        model.secondsLeft?.let { Countdown(it) }
    }
    Buttons {
        Decision(
            warned = warning != null,
            yes = { YesButton(R.string.confirm_trust_yes, filled = warning == null) { launch { model.trust() } } },
            no = { NoButton(R.string.confirm_trust_no) { launch { model.distrust() } } },
        )
    }
}

/** The module already sends to a trusted receiver, and what one that was set up again looks like ([repair]). */
@Composable
private fun WarningCard(warning: TrustWarning, module: String, @StringRes repair: Int) {
    val danger = FamilyHubTheme.colors.dangerText
    Surface(Modifier.fillMaxWidth(), shape = RoundedCornerShape(16.dp), color = danger.copy(alpha = 0.12f)) {
        Column(
            Modifier.padding(16.dp).semantics(mergeDescendants = true) {},
            verticalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            Row(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                Icon(painterResource(R.drawable.ic_warning), contentDescription = null, tint = danger)
                Text(
                    when (warning) {
                        is TrustWarning.SameName -> stringResource(R.string.confirm_trust_samename_title)
                        TrustWarning.Another -> stringResource(R.string.confirm_trust_another_title, module)
                    },
                    style = MaterialTheme.typography.titleSmall,
                    color = danger,
                )
            }
            if (warning is TrustWarning.SameName) {
                val pin = warning.pin
                Text(
                    stringResource(R.string.confirm_trust_samename_text, module, pin.name, day(pin.pinnedAt), pin.fingerprint),
                    style = MaterialTheme.typography.bodyMedium,
                )
            }
            Text(stringResource(repair), style = MaterialTheme.typography.bodyMedium)
        }
    }
}

/** The receivers this phone already trusts for the module. */
@Composable
private fun TrustedList(pins: List<ReceiverPin>, module: String) {
    if (pins.isEmpty()) return
    FactList(stringResource(R.string.confirm_trust_trusted, module)) {
        pins.forEach {
            ReceiverRow(
                it.name, it.fingerprint,
                stringResource(R.string.confirm_receivers_since, day(it.pinnedAt)) to MaterialTheme.colorScheme.onSurfaceVariant,
            )
        }
    }
}

/** The opened values, for a few seconds. */
@Composable
private fun ColumnScope.ShownView(model: ConfirmSheetModel, until: Instant) {
    var left by remember(until) { mutableLongStateOf(model.secondsUntil(until)) }
    LaunchedEffect(until) {
        while (true) {
            left = model.secondsUntil(until)
            delay(TICK_MS)
        }
    }
    Body {
        FactList(stringResource(R.string.confirm_show_title)) {
            model.shown.forEach { item ->
                Column(Modifier.fillMaxWidth().semantics(mergeDescendants = true) {}) {
                    Text(
                        item.label,
                        style = MaterialTheme.typography.bodySmall.ownDirection(),
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                    Text(item.value, style = MaterialTheme.typography.titleMedium.ownDirection(), fontFamily = FontFamily.Monospace)
                }
            }
        }
        Quiet(AppFormat.countdown(left, LocalConfiguration.current.locales[0]))
    }
    Buttons { YesButton(R.string.confirm_show_hide, filled = true, onClick = model::hideShown) }
}

/** How it ended. */
@Composable
private fun ColumnScope.OutcomeView(outcome: Outcome, receiver: String, close: () -> Unit) {
    val quiet = MaterialTheme.colorScheme.onSurfaceVariant
    val colors = FamilyHubTheme.colors
    val (icon, color, text) = when (outcome) {
        Outcome.Approved, Outcome.Shown, is Outcome.Sent, is Outcome.Paired ->
            Triple(R.drawable.ic_check_circle, colors.successText, R.string.confirm_done_approved)
        Outcome.Denied -> Triple(R.drawable.ic_close, quiet, R.string.confirm_done_denied)
        Outcome.Expired -> Triple(R.drawable.ic_clock, quiet, R.string.confirm_expired)
        Outcome.Forged -> Triple(R.drawable.ic_warning, colors.dangerText, R.string.confirm_done_forged_title)
        is Outcome.Refused -> when (outcome.reason) {
            ConfirmReason.RECEIVER_CHANGED -> Triple(R.drawable.ic_warning, colors.dangerText, R.string.confirm_changed_title)
            ConfirmReason.RECEIVER_KEY -> Triple(R.drawable.ic_warning, colors.warningText, R.string.confirm_badkey)
            ConfirmReason.MISMATCH -> Triple(R.drawable.ic_warning, colors.warningText, R.string.confirm_done_mismatch)
            ConfirmReason.TOO_LARGE -> Triple(R.drawable.ic_warning, colors.warningText, R.string.confirm_done_toolarge)
            ConfirmReason.RULES -> Triple(R.drawable.ic_warning, colors.warningText, R.string.confirm_done_rules)
            ConfirmReason.OPEN, ConfirmReason.UNTRUSTED ->
                Triple(R.drawable.ic_warning, colors.warningText, R.string.confirm_done_open)
        }
        is Outcome.Decided -> when (outcome.state) {
            "approved" -> Triple(R.drawable.ic_check, quiet, R.string.confirm_decided_approved)
            "denied" -> Triple(R.drawable.ic_close, quiet, R.string.confirm_decided_denied)
            else -> Triple(R.drawable.ic_clock, quiet, R.string.confirm_settled)
        }
    }
    val more = when (outcome) {
        is Outcome.Sent -> stringResource(R.string.confirm_done_sent, outcome.receiver)
        is Outcome.Paired -> stringResource(R.string.confirm_done_paired, outcome.receiver)
        Outcome.Forged -> stringResource(R.string.confirm_done_forged_text)
        Outcome.Refused(ConfirmReason.RECEIVER_CHANGED) -> stringResource(R.string.confirm_changed_text, receiver)
        else -> null
    }
    EndView(icon, color, text, more) {
        Button(close, Modifier.wideButton(), colors = accentFilledButtonColors()) { Text(stringResource(R.string.confirm_close)) }
    }
}

/** What went wrong, with «Try Again» where that can help. */
@Composable
private fun ColumnScope.ProblemView(@StringRes text: Int, retry: (() -> Unit)?, close: () -> Unit) {
    EndView(R.drawable.ic_warning, FamilyHubTheme.colors.warningText, text) {
        if (retry != null) YesButton(R.string.confirm_retry, filled = true, onClick = retry)
        OutlinedButton(close, Modifier.wideButton()) { Text(stringResource(R.string.confirm_close)) }
    }
}

/** An icon, one sentence and [more] about it, read out by a screen reader when it replaces the request, over [buttons]. */
@Composable
private fun ColumnScope.EndView(
    @DrawableRes icon: Int,
    color: Color,
    @StringRes text: Int,
    more: String? = null,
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
        more?.let {
            Text(
                it,
                style = MaterialTheme.typography.bodyMedium,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                textAlign = TextAlign.Center,
            )
        }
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

private fun Modifier.wideButton(): Modifier = fillMaxWidth().heightIn(min = 52.dp)
