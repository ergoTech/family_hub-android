package familyhub.app.ui.onboarding

import androidx.activity.compose.BackHandler
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawingPadding
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.KeyboardCapitalization
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.navigation3.runtime.NavEntry
import androidx.navigation3.ui.NavDisplay
import familyhub.app.R
import familyhub.app.model.AddressFlow
import familyhub.app.model.AppModel
import familyhub.app.model.InputProblem
import familyhub.app.model.LinkFlow
import familyhub.app.model.Onboarding
import familyhub.app.model.OnboardingStep
import familyhub.app.theme.FamilyHubTheme
import familyhub.app.ui.demoWords
import familyhub.app.ui.isLargeText
import familyhub.hubkit.client.HubOrigin
import familyhub.hubkit.links.HubLink

/**
 * An onboarding's navigation stack: O1 at its root, or a link's step over the tabs
 * (`fh:ios/FamilyHub/UI/Onboarding/OnboardingStack.swift`).
 */
@Composable
fun OnboardingStack(model: AppModel, onboarding: Onboarding, camera: QrCamera) {
    val steps = onboarding.steps
    // Over the tabs the root's back closes the whole onboarding; on the app's first screen it leaves the app.
    BackHandler(enabled = onboarding.isOverTabs && onboarding.path.isEmpty()) { model.close(onboarding) }
    Box(Modifier.fillMaxSize()) {
        NavDisplay(
            backStack = steps,
            onBack = { onboarding.back() },
            entryProvider = { step -> NavEntry(step) { StepView(model, onboarding, step, camera) } },
        )
        // Android: a pushed step has Up at the top start, and an onboarding over the tabs a cross there (Material's
        // full-screen dialog); iOS has a back chevron and «Close». A step with its own control at the start keeps it.
        val top = steps.last()
        val ownStart = hasOwnStartControl(top)
        if (onboarding.path.isNotEmpty() && !ownStart) {
            IconButton(onClick = { onboarding.back() }, modifier = Modifier.align(Alignment.TopStart).safeDrawingPadding()) {
                Icon(painterResource(R.drawable.ic_back), contentDescription = stringResource(R.string.ios_back))
            }
        } else if (onboarding.isOverTabs && top != OnboardingStep.Scanner) {
            IconButton(
                onClick = { model.close(onboarding) },
                modifier = Modifier.align(if (ownStart) Alignment.TopEnd else Alignment.TopStart).safeDrawingPadding(),
            ) {
                Icon(painterResource(R.drawable.ic_close), contentDescription = stringResource(R.string.common_close))
            }
        }
    }
}

/** The scanner's bar has Up; a link's steps from the second on have their back arrow, and done has none (as on iOS). */
private fun hasOwnStartControl(step: OnboardingStep): Boolean = when (step) {
    OnboardingStep.Scanner -> true
    is OnboardingStep.Link -> step.flow.phase == LinkFlow.Phase.Redeem &&
        (step.flow.index > 0 || step.flow.step == LinkFlow.Step.Done)
    else -> false
}

@Composable
private fun StepView(model: AppModel, onboarding: Onboarding, step: OnboardingStep, camera: QrCamera) {
    when (step) {
        OnboardingStep.Welcome -> Welcome(model, onboarding)
        OnboardingStep.Scanner -> ScannerScreen(model, camera, onCancel = { onboarding.back() })
        is OnboardingStep.Address -> AddressView(step.flow)
        is OnboardingStep.Paste -> PasteLinkView(model, step.hub, step.kind)
        is OnboardingStep.Link -> LinkFlowView(onboarding, step)
        is OnboardingStep.WebOnly -> WebOnlyView(step.url)
        is OnboardingStep.SignIn -> SignInView(step.flow)
    }
}

// O1

/** O1: the welcome screen. */
@Composable
private fun Welcome(model: AppModel, onboarding: Onboarding) {
    // Hubs this device holds a key for and has not saved (`knownHubs`), and those whose key is lost.
    val known = remember(model, model.hubs) {
        val saved = model.hubs.map { it.origin }.toSet()
        model.env.knownHubs().filter { it.string !in saved }
    }
    val lost = remember(model, known) { if (known.isEmpty()) emptySet() else model.env.lostKeyHubs() }
    OnboardingPage(
        content = {
            HaloIcon(size = 88.dp, icon = R.drawable.ic_hub)
            OnboardingHeading(title = stringResource(R.string.app_name), text = stringResource(R.string.ios_welcome_text))
            if (known.isNotEmpty()) KnownHubs(known, lost, onboarding)
        },
        buttons = {
            onboarding.problem?.let { ProblemText(it) }
            PrimaryButton(
                title = stringResource(R.string.ios_scan_title),
                icon = R.drawable.ic_qr_scan,
                onClick = { onboarding.openScanner() },
            )
            val paste: @Composable (Modifier) -> Unit = { modifier ->
                PasteButton(
                    modifier = modifier,
                    onPasted = { text -> model.paste(text, expected = null).also { onboarding.problem = it } },
                )
            }
            val signIn: @Composable (Modifier) -> Unit = { modifier ->
                TextButton(onClick = { onboarding.enterAddress() }, modifier = modifier) {
                    Text(stringResource(R.string.ios_welcome_signin), textAlign = TextAlign.Center)
                }
            }
            if (isLargeText()) {
                paste(Modifier.fillMaxWidth())
                signIn(Modifier.fillMaxWidth())
            } else {
                Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(12.dp), verticalAlignment = Alignment.CenterVertically) {
                    paste(Modifier.weight(1f))
                    signIn(Modifier.weight(1f))
                }
            }
            // The real ways in come first; the demo is for anyone who has no hub (and Google Play's review).
            if (!onboarding.isOverTabs) {
                val context = LocalContext.current
                TextButton(onClick = { model.enterDemo(demoWords(context)) }) {
                    Text(stringResource(R.string.demo_start), textAlign = TextAlign.Center)
                }
            }
            Text(
                stringResource(R.string.ios_welcome_footnote),
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                textAlign = TextAlign.Center,
            )
        },
    )
}

/**
 * «Your hubs»: one row per hub whose key this device holds. A hub whose every key is [lost] says so on its row
 * (Android only: the screen lock was removed); its row still opens the sign-in, which tells how to connect again.
 */
@Composable
private fun KnownHubs(known: List<HubOrigin>, lost: Set<HubOrigin>, onboarding: Onboarding) {
    Column(Modifier.fillMaxWidth().padding(top = 8.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
        Text(
            // Material's list subheader: sentence case (iOS's grouped list sets it in capitals).
            stringResource(R.string.ios_welcome_found),
            modifier = Modifier.semantics { heading() },
            style = MaterialTheme.typography.labelMedium,
            fontWeight = FontWeight.SemiBold,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
        known.forEach { origin ->
            HubRow(
                name = origin.host,
                origin = origin.string,
                problem = if (origin in lost) stringResource(R.string.android_key_lost) else null,
                modifier = Modifier
                    .clip(RoundedCornerShape(16.dp))
                    .background(FamilyHubTheme.colors.surface1)
                    .clickable(role = Role.Button) { onboarding.signIn(origin) },
            )
        }
    }
}

/**
 * «Paste»: reads the clipboard when it is tapped and never before, passes the text on, and empties the clipboard when
 * the text was a link that opened. [onPasted] answers null for that, else why not.
 */
@Composable
private fun PasteButton(onPasted: (String) -> InputProblem?, modifier: Modifier = Modifier, primary: Boolean = false) {
    val pasteboard = rememberPasteboard()
    val onClick = {
        val text = pasteboard.read().orEmpty()
        if (onPasted(text) == null) pasteboard.clear()
    }
    if (primary) {
        PrimaryButton(title = stringResource(R.string.android_paste), onClick = onClick, modifier = modifier)
    } else {
        Button(
            onClick = onClick,
            modifier = modifier,
            colors = ButtonDefaults.filledTonalButtonColors(),
        ) { Text(stringResource(R.string.android_paste)) }
    }
}

// O1a

/**
 * O1a: the hub's address, typed. «Continue» opens O7 for it; a pasted `/join` link opens as O1's paste does. When a
 * `familyhub://open?hub=…&kind=connect` link prefilled it, the screen asks the person to confirm that address.
 */
@Composable
private fun AddressView(flow: AddressFlow) {
    val focus = remember { FocusRequester() }
    // A link's address is shown to be read, not edited: no keyboard over it until the person taps the field.
    LaunchedEffect(flow) {
        if (!flow.asksToConfirmLink) focus.requestFocus()
    }
    val linked = flow.asksToConfirmLink
    OnboardingPage(
        content = {
            HaloIcon(size = 72.dp, icon = R.drawable.ic_globe)
            if (linked) {
                OnboardingHeading(stringResource(R.string.ios_address_linked_title), stringResource(R.string.ios_address_linked_text))
            } else {
                OnboardingHeading(stringResource(R.string.ios_address_title), stringResource(R.string.ios_address_text))
            }
            OutlinedTextField(
                value = flow.text,
                onValueChange = { flow.text = it },
                modifier = Modifier.fillMaxWidth().focusRequester(focus),
                label = { Text(stringResource(R.string.ios_address_field)) },
                placeholder = { Text("family.example.com") },
                textStyle = if (linked) {
                    TextStyle(fontFamily = FontFamily.Monospace, fontWeight = FontWeight.SemiBold)
                } else {
                    TextStyle.Default
                },
                singleLine = true,
                keyboardOptions = KeyboardOptions(
                    capitalization = KeyboardCapitalization.None,
                    autoCorrectEnabled = false,
                    keyboardType = KeyboardType.Uri,
                    imeAction = ImeAction.Go,
                ),
                keyboardActions = KeyboardActions(onGo = { flow.goOn() }),
            )
            flow.problem?.let { ProblemText(it) }
        },
        buttons = {
            PrimaryButton(
                title = stringResource(R.string.ios_address_continue),
                onClick = { flow.goOn() },
                enabled = flow.canGoOn,
            )
        },
    )
}

// O2b

/** O2b: paste the link the person copied on a hub's page (after `familyhub://open?hub=…`). Only a link of that hub is taken. */
@Composable
private fun PasteLinkView(model: AppModel, hub: HubOrigin, kind: HubLink.Kind?) {
    var problem: InputProblem? by remember(hub) { mutableStateOf(null) }
    val title = when (kind) {
        HubLink.Kind.INVITE -> R.string.ios_paste_title_invite
        HubLink.Kind.DEVICE -> R.string.ios_paste_title_device
        HubLink.Kind.RECOVERY -> R.string.ios_paste_title_recovery
        HubLink.Kind.CONNECT, null -> R.string.ios_paste_title
    }
    OnboardingPage(
        content = {
            HaloIcon(size = 72.dp, icon = R.drawable.ic_hub)
            OnboardingHeading(stringResource(title), stringResource(R.string.ios_paste_text))
            HubAddressLine(hub.string)
        },
        buttons = {
            problem?.let { ProblemText(it) }
            PasteButton(
                primary = true,
                onPasted = { text -> model.paste(text, expected = hub).also { problem = it } },
            )
        },
    )
}

// O9

/** O9: a setup link is web only; the browser gets it unchanged. */
@Composable
private fun WebOnlyView(url: String) {
    val context = LocalContext.current
    OnboardingPage(
        content = {
            HaloIcon(size = 72.dp, icon = R.drawable.ic_globe)
            OnboardingHeading(stringResource(R.string.ios_link_setup_title), stringResource(R.string.ios_link_setup_text))
        },
        buttons = {
            PrimaryButton(title = stringResource(R.string.ios_link_open_safari), onClick = { openInBrowser(context, url) })
        },
    )
}
