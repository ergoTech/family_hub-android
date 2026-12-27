package familyhub.app.ui.onboarding

import androidx.activity.compose.BackHandler
import androidx.annotation.DrawableRes
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawingPadding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.autofill.ContentType
import androidx.compose.ui.draw.clip
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.contentType
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.KeyboardCapitalization
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import familyhub.app.R
import familyhub.app.model.LinkFlow
import familyhub.app.model.LinkFlow.Phase
import familyhub.app.model.LinkFlow.Step
import familyhub.app.model.LinkProblem
import familyhub.app.model.Onboarding
import familyhub.app.model.OnboardingStep
import familyhub.app.theme.FamilyHubTheme
import familyhub.app.ui.DialogText
import familyhub.app.ui.HapticOnce
import familyhub.app.ui.success
import familyhub.hubkit.discovery.DiscoveryVerdict
import familyhub.hubkit.models.InviteKind

/**
 * O3, then O4, O5 or O6: the link is checked, then its steps run one screen at a time with dots and a back arrow
 * (`fh:ios/FamilyHub/UI/Onboarding/LinkFlowView.swift`, family-hub v1.11.0).
 */
@Composable
fun LinkFlowView(onboarding: Onboarding, step: OnboardingStep.Link) {
    val flow = step.flow
    val close = { onboarding.drop(step) }
    // Inside the steps, back is the previous step; on done it opens the services, as the button does.
    BackHandler(enabled = flow.phase == Phase.Redeem && (flow.index > 0 || flow.step == Step.Done)) {
        if (!flow.goBack()) flow.finish()
    }
    when (val phase = flow.phase) {
        Phase.Checking -> Checking(flow.origin.string, stringResource(R.string.onboarding_checking))
        Phase.ConfirmHub -> ConfirmHub(flow, close)
        is Phase.ConfirmReplace -> ConfirmReplace(flow, phase.personName, close)
        is Phase.Problem -> HubProblemView(
            problem = phase.problem,
            origin = flow.origin.string,
            retry = if (retryable(phase.problem)) flow::retry else null,
            retryEnabled = !flow.rateLimit.isBlocked,
            close = close,
        )
        Phase.Redeem -> Box(Modifier.fillMaxSize()) {
            Steps(flow)
            if (flow.step != Step.Done) TopBar(flow) else HapticOnce(flow.step) { success() }
        }
    }
    flow.samePerson?.let { name ->
        AlertDialog(
            onDismissRequest = flow::dismissSamePerson,
            text = { DialogText(stringResource(R.string.ios_link_same_person, name)) },
            confirmButton = { TextButton(onClick = flow::dismissSamePerson) { Text(stringResource(R.string.common_ok)) } },
        )
    }
}

/**
 * The problems a retry can change (`LinkFlowView.retryable`). Android: app connect that did not finish is one too, since
 * the flow knows whether the link was used and opens the right page ([LinkFlow]).
 */
private fun retryable(problem: LinkProblem): Boolean = when (problem) {
    is LinkProblem.Offline, is LinkProblem.RateLimited, is LinkProblem.Failed -> true
    LinkProblem.StartAgain, LinkProblem.AttestFailed, LinkProblem.NoScreenLock -> true
    is LinkProblem.Verdict -> problem.verdict is DiscoveryVerdict.HubTooOld
    else -> false
}

/** A spinner over a line of words and the hub's address. */
@Composable
internal fun Checking(origin: String, text: String?) {
    Column(
        Modifier.fillMaxSize().safeDrawingPadding().padding(24.dp),
        verticalArrangement = Arrangement.spacedBy(16.dp, Alignment.CenterVertically),
        horizontalAlignment = Alignment.CenterHorizontally,
    ) {
        CircularProgressIndicator()
        if (text != null) Text(text, color = MaterialTheme.colorScheme.onSurfaceVariant, textAlign = TextAlign.Center)
        HubAddressLine(origin)
    }
}

/** The address check of a hub that is not saved here: its name from discovery and its address, then «Continue». */
@Composable
private fun ConfirmHub(flow: LinkFlow, close: () -> Unit) {
    OnboardingPage(
        content = {
            HaloIcon(size = 72.dp, icon = R.drawable.ic_hub)
            OnboardingHeading(
                flow.document?.name ?: stringResource(R.string.app_name),
                stringResource(R.string.ios_link_confirm_text),
            )
            HubAddressLine(flow.origin.string)
        },
        buttons = {
            PrimaryButton(title = stringResource(R.string.ios_link_confirm_continue), onClick = flow::confirmHub)
            TextButton(onClick = close) { Text(stringResource(R.string.common_cancel)) }
        },
    )
}

/** This device is signed in to the hub as someone: the link would sign them out here first. */
@Composable
private fun ConfirmReplace(flow: LinkFlow, personName: String, close: () -> Unit) {
    OnboardingPage(
        content = {
            HaloIcon(size = 72.dp, icon = R.drawable.ic_hub)
            OnboardingHeading(
                stringResource(R.string.ios_link_replace_title, flow.origin.string, personName),
                stringResource(R.string.ios_link_replace_text),
            )
        },
        buttons = {
            PrimaryButton(title = stringResource(R.string.ios_link_replace_action), onClick = flow::confirmReplace)
            TextButton(onClick = close) { Text(stringResource(R.string.common_cancel)) }
        },
    )
}

/** The back arrow (from the second step on) and the dots. */
@Composable
private fun TopBar(flow: LinkFlow) {
    Box(Modifier.fillMaxWidth().safeDrawingPadding().height(48.dp)) {
        if (flow.index > 0) {
            IconButton(onClick = { flow.goBack() }, modifier = Modifier.align(Alignment.CenterStart)) {
                Icon(painterResource(R.drawable.ic_back), contentDescription = stringResource(R.string.ios_back))
            }
        }
        val (current, total) = flow.progress
        ProgressDots(current, total, Modifier.align(Alignment.Center))
    }
}

/** One dot per step, the current one filled (`ProgressDots`). */
@Composable
private fun ProgressDots(current: Int, total: Int, modifier: Modifier = Modifier) {
    val label = stringResource(R.string.onboarding_step, current, total)
    Row(modifier.semantics { contentDescription = label }, horizontalArrangement = Arrangement.spacedBy(6.dp)) {
        for (n in 1..total) {
            Box(
                Modifier.size(7.dp).clip(CircleShape).background(
                    if (n == current) FamilyHubTheme.colors.accent else FamilyHubTheme.colors.surface3,
                ),
            )
        }
    }
}

@Composable
private fun Steps(flow: LinkFlow) {
    when (flow.step) {
        Step.Welcome -> Welcome(flow)
        Step.Name -> NameStep(flow)
        Step.Family -> FamilyStep(flow)
        Step.Passkey -> PasskeyStep(flow)
        Step.Done -> DoneStep(flow)
    }
}

// O3: the welcome step

@Composable
private fun Welcome(flow: LinkFlow) {
    val info = flow.info
    val family = flow.family
    val person = info?.name.orEmpty()
    OnboardingPage(
        content = {
            when {
                flow.kind == InviteKind.Recovery -> {
                    HaloIcon(size = 72.dp, icon = R.drawable.ic_key, tint = FamilyHubTheme.colors.warningText)
                    OnboardingHeading(
                        stringResource(R.string.onboarding_welcome_recovery_title),
                        stringResource(R.string.onboarding_welcome_who, person, family),
                    )
                    info?.issuedBy?.let { by ->
                        Text(
                            stringResource(R.string.onboarding_welcome_recovery_by, by),
                            style = MaterialTheme.typography.bodyMedium,
                            fontWeight = FontWeight.SemiBold,
                        )
                    }
                    Consequences(person)
                }
                flow.kind == InviteKind.Device -> {
                    HaloIcon(size = 88.dp, icon = R.drawable.ic_hub)
                    OnboardingHeading(
                        stringResource(R.string.onboarding_welcome_device_title),
                        stringResource(R.string.onboarding_welcome_device_text),
                    )
                    Text(
                        stringResource(R.string.onboarding_welcome_who, person, family),
                        style = MaterialTheme.typography.bodyMedium,
                        fontWeight = FontWeight.SemiBold,
                        textAlign = TextAlign.Center,
                    )
                }
                flow.kind == InviteKind.Owner && info?.coOwner == true -> {
                    HaloIcon(size = 88.dp, icon = R.drawable.ic_hub)
                    OnboardingHeading(
                        stringResource(R.string.onboarding_welcome_co_owner_title, family),
                        stringResource(R.string.onboarding_welcome_co_owner_text),
                    )
                }
                flow.kind == InviteKind.Owner -> {
                    HaloIcon(size = 88.dp, icon = R.drawable.ic_hub)
                    OnboardingHeading(
                        stringResource(R.string.onboarding_welcome_owner_title, family),
                        stringResource(R.string.onboarding_welcome_owner_text),
                    )
                }
                else -> {
                    HaloIcon(size = 88.dp, icon = R.drawable.ic_hub)
                    OnboardingHeading(
                        stringResource(R.string.onboarding_welcome_member_title, family),
                        stringResource(R.string.onboarding_welcome_member_text),
                    )
                }
            }
            HubAddressLine(flow.origin.string)
        },
        buttons = {
            PrimaryButton(
                title = stringResource(if (flow.kind == InviteKind.Recovery) R.string.common_next else R.string.onboarding_start),
                onClick = flow::goOn,
            )
        },
    )
}

/** What a recovery link does, before it is redeemed. */
@Composable
private fun Consequences(person: String) {
    Column(
        Modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(20.dp))
            .background(FamilyHubTheme.colors.surface1)
            .padding(16.dp),
        verticalArrangement = Arrangement.spacedBy(10.dp),
    ) {
        Text(stringResource(R.string.recovery_consequences), style = MaterialTheme.typography.titleSmall)
        Consequence(R.drawable.ic_warning, stringResource(R.string.recovery_consequence_wipe, person))
        Consequence(R.drawable.ic_check_circle, stringResource(R.string.recovery_consequence_keep))
        Consequence(R.drawable.ic_clock, stringResource(R.string.recovery_consequence_log, person))
        Consequence(R.drawable.ic_key, stringResource(R.string.recovery_consequence_notyou, person))
    }
}

@Composable
private fun Consequence(@DrawableRes icon: Int, text: String) {
    Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
        Icon(
            painterResource(icon),
            contentDescription = null,
            modifier = Modifier.size(20.dp),
            tint = FamilyHubTheme.colors.warningText,
        )
        Text(text, style = MaterialTheme.typography.bodyMedium)
    }
}

// O4: the name and the family

@Composable
private fun NameStep(flow: LinkFlow) {
    OnboardingPage(
        content = {
            OnboardingHeading(stringResource(R.string.onboarding_name_title), stringResource(R.string.onboarding_name_text))
            NameField(
                value = flow.name,
                onChange = { flow.name = it.take(LinkFlow.NAME_LIMIT) },
                label = stringResource(R.string.onboarding_name_label),
                placeholder = stringResource(R.string.onboarding_name_placeholder),
                contentType = ContentType.PersonFirstName,
                onDone = flow::goOn,
            )
            HubAddressLine(flow.origin.string)
        },
        buttons = {
            PrimaryButton(title = stringResource(R.string.common_next), onClick = flow::goOn, enabled = flow.canGoOn)
        },
    )
}

@Composable
private fun FamilyStep(flow: LinkFlow) {
    OnboardingPage(
        content = {
            OnboardingHeading(stringResource(R.string.onboarding_family_title), stringResource(R.string.onboarding_family_text))
            NameField(
                value = flow.familyName,
                onChange = { flow.familyName = it.take(LinkFlow.NAME_LIMIT) },
                label = stringResource(R.string.onboarding_family_label),
                placeholder = stringResource(R.string.onboarding_family_placeholder),
                contentType = ContentType.PersonLastName,
                onDone = flow::goOn,
            )
            if (flow.trimmedFamily.isNotEmpty()) {
                Text(
                    stringResource(R.string.onboarding_family_preview, flow.trimmedFamily),
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
            HubAddressLine(flow.origin.string)
        },
        buttons = {
            PrimaryButton(title = stringResource(R.string.common_next), onClick = flow::goOn, enabled = flow.canGoOn)
        },
    )
}

@Composable
private fun NameField(
    value: String,
    onChange: (String) -> Unit,
    label: String,
    placeholder: String,
    contentType: ContentType,
    onDone: () -> Unit,
) {
    OutlinedTextField(
        value = value,
        onValueChange = onChange,
        // Autofill offers the person's own names, as iOS's `.givenName` and `.familyName` content types do.
        modifier = Modifier.fillMaxWidth().semantics { this.contentType = contentType },
        label = { Text(label) },
        placeholder = { Text(placeholder) },
        singleLine = true,
        keyboardOptions = KeyboardOptions(capitalization = KeyboardCapitalization.Words, imeAction = ImeAction.Next),
        keyboardActions = KeyboardActions(onNext = { onDone() }),
    )
}

// O5: the passkey

@Composable
private fun PasskeyStep(flow: LinkFlow) {
    val reason = stringResource(R.string.ios_reason_register, flow.origin.string)
    OnboardingPage(
        content = {
            HaloIcon(size = 72.dp, icon = R.drawable.ic_lock)
            OnboardingHeading(
                stringResource(R.string.onboarding_passkey_title_passkey),
                stringResource(
                    if (flow.kind == InviteKind.Recovery) R.string.onboarding_passkey_text_recovery else R.string.android_passkey_text_app,
                ),
            )
            HubAddressLine(flow.origin.string)
        },
        buttons = {
            flow.note?.let { note ->
                Text(
                    when (note) {
                        LinkFlow.Note.Cancelled -> stringResource(R.string.onboarding_passkey_cancelled)
                        LinkFlow.Note.Exists -> stringResource(R.string.onboarding_passkey_exists)
                        LinkFlow.Note.Failed -> stringResource(R.string.onboarding_passkey_failed)
                        LinkFlow.Note.NoScreenLock -> stringResource(R.string.android_no_screen_lock)
                        LinkFlow.Note.NotAsked -> stringResource(R.string.stepup_failed)
                        is LinkFlow.Note.Error -> errorText(note.code)
                    },
                    style = MaterialTheme.typography.bodySmall,
                    color = if (note == LinkFlow.Note.Cancelled) {
                        MaterialTheme.colorScheme.onSurfaceVariant
                    } else {
                        FamilyHubTheme.colors.dangerText
                    },
                    textAlign = TextAlign.Center,
                )
                if (note == LinkFlow.Note.NoScreenLock) ScreenLockButton()
            }
            PrimaryButton(
                title = stringResource(R.string.onboarding_passkey_button),
                onClick = { flow.createPasskey(reason) },
                icon = R.drawable.ic_lock,
                enabled = !flow.rateLimit.isBlocked,
                busy = flow.busy,
            )
        },
    )
}

// O6: done

@Composable
private fun DoneStep(flow: LinkFlow) {
    val signedIn = flow.signedIn
    val family = signedIn?.account?.name ?: flow.family
    val text = when {
        flow.kind == InviteKind.Device -> R.string.onboarding_done_device
        flow.kind == InviteKind.Recovery -> R.string.onboarding_done_recovery
        flow.kind == InviteKind.Owner && flow.info?.coOwner == true -> R.string.onboarding_done_co_owner
        flow.kind == InviteKind.Owner -> R.string.onboarding_done_owner
        else -> R.string.onboarding_done_member
    }
    OnboardingPage(
        content = {
            HaloIcon(size = 72.dp, icon = R.drawable.ic_check_circle, tint = FamilyHubTheme.colors.successText)
            OnboardingHeading(
                stringResource(R.string.onboarding_done_title, signedIn?.person?.name ?: flow.trimmedName),
                stringResource(text, family),
            )
            HubAddressLine(flow.origin.string)
        },
        buttons = {
            PrimaryButton(title = stringResource(R.string.onboarding_done_button), onClick = flow::finish)
        },
    )
}
