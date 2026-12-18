package familyhub.app.ui.family

import androidx.annotation.DrawableRes
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import familyhub.app.R
import familyhub.app.model.ActiveHub
import familyhub.app.model.FamilyModel
import familyhub.app.model.RecoveryModel
import familyhub.app.theme.FamilyHubTheme
import familyhub.app.ui.AppFormat
import familyhub.app.ui.onboarding.PrimaryButton
import familyhub.app.ui.onboarding.errorText
import familyhub.hubkit.client.HubError
import familyhub.hubkit.models.CreatedRecoveryLink
import familyhub.hubkit.models.PersonRef
import familyhub.hubkit.models.RecoveryLinkInfo
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import java.time.Instant

/** The key under which F4's model for [personId] survives a rotation ([ActiveHub.kept]). */
fun recoveryPageKey(personId: String) = "recovery:$personId"

/**
 * F4 over F3: what a recovery link does, the button that makes it, then the link (`RecoveryView` of
 * `fh:ios/FamilyHub/UI/Family/RecoveryView.swift`, family-hub v1.11.0). **Never** offers «Open in the app»: the link is
 * for another person.
 *
 * @param live the person's live link when the page opens: a new one replaces it.
 * @param finish closes F4 and F3 (the person is gone, the link was revoked, or «Done»); the people are read again.
 * @param back goes back to F3.
 */
@Composable
fun RecoveryScreen(
    hub: ActiveHub,
    family: FamilyModel,
    id: String,
    name: String,
    live: RecoveryLinkInfo?,
    finish: () -> Unit,
    back: () -> Unit,
) {
    val model = remember(hub, id) { hub.kept(recoveryPageKey(id)) { RecoveryModel(hub, PersonRef(id, name), live = live) } }
    val done = {
        family.invalidate()
        finish()
    }
    LaunchedEffect(model.finished) {
        if (!model.finished) return@LaunchedEffect
        if (model.outcome == RecoveryModel.Outcome.Revoked) family.say(FamilyModel.Flash.RecoveryRevoked)
        done()
    }
    RecoveryContent(model, done, back)
}

/** F4 drawn from [model]; a test or a preview holds the model in the state it wants. */
@Composable
fun RecoveryContent(model: RecoveryModel, finish: () -> Unit, back: () -> Unit, modifier: Modifier = Modifier) {
    PageBack(back)
    when (val phase = model.phase) {
        RecoveryModel.Phase.Explain -> Explain(model, back, modifier)
        is RecoveryModel.Phase.Link -> LinkStep(model, phase.link, finish, back, modifier)
    }
}

@Composable
private fun Explain(model: RecoveryModel, back: () -> Unit, modifier: Modifier) {
    val now by clock()
    val locale = LocalConfiguration.current.locales[0]
    PageScaffold(
        title = stringResource(R.string.recovery_title),
        back = back,
        modifier = modifier,
        buttons = {
            PrimaryButton(
                title = stringResource(if (model.live == null) R.string.recovery_create else R.string.recovery_replace),
                onClick = { model.submitCreate() },
                busy = model.busy,
                enabled = !model.refused,
            )
            if (model.live != null) RevokeButton(enabled = !model.busy) { model.submitRevoke() }
        },
    ) {
        Column(verticalArrangement = Arrangement.spacedBy(16.dp)) {
            Text(stringResource(R.string.recovery_text, model.person.name), style = MaterialTheme.typography.bodyLarge)
            Consequences(model.person.name)
            model.live?.let { live ->
                Text(
                    stringResource(R.string.recovery_live, AppFormat.relative(live.expiresAt, now, locale), live.createdBy.name),
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
            model.error?.let { ErrorLine(it) }
        }
    }
}

/** The consequences, spelled out (the web's `RecoveryConsequences`, issuer side). */
@Composable
private fun Consequences(name: String) {
    val danger = Color(0xFFFF3B30)
    val ok = FamilyHubTheme.colors.successText
    val quiet = MaterialTheme.colorScheme.onSurfaceVariant
    val warning = Color(0xFFFF9F0A)
    val items = listOf(
        Triple(R.drawable.ic_key, danger, stringResource(R.string.recovery_consequence_wipe, name)),
        Triple(R.drawable.ic_check_circle, ok, stringResource(R.string.recovery_consequence_keep)),
        Triple(R.drawable.ic_clock, quiet, stringResource(R.string.recovery_consequence_once)),
        Triple(R.drawable.ic_history, quiet, stringResource(R.string.recovery_consequence_log, name)),
        Triple(R.drawable.ic_hand, warning, stringResource(R.string.recovery_consequence_hand, name)),
    )
    val label = stringResource(R.string.recovery_consequences)
    Column(
        Modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(16.dp))
            .background(FamilyHubTheme.colors.surface3.copy(alpha = 0.5f))
            .padding(16.dp)
            .semantics { contentDescription = label },
        verticalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        items.forEach { (icon, tint, text) -> Consequence(icon, tint, text) }
    }
}

@Composable
private fun Consequence(@DrawableRes icon: Int, tint: Color, text: String) {
    Row(horizontalArrangement = Arrangement.spacedBy(12.dp), verticalAlignment = Alignment.Top) {
        Icon(painterResource(icon), contentDescription = null, modifier = Modifier.size(22.dp), tint = tint)
        Text(text, modifier = Modifier.weight(1f), style = MaterialTheme.typography.bodyMedium)
    }
}

@Composable
private fun RevokeButton(enabled: Boolean, onClick: () -> Unit) {
    OutlinedButton(
        onClick = onClick,
        enabled = enabled,
        modifier = Modifier.fillMaxWidth().heightIn(min = 48.dp),
        colors = ButtonDefaults.outlinedButtonColors(contentColor = MaterialTheme.colorScheme.error),
    ) {
        Text(stringResource(R.string.recovery_revoke))
    }
}

@Composable
private fun ErrorLine(error: HubError) {
    Text(errorText(error.code), style = MaterialTheme.typography.bodySmall, color = FamilyHubTheme.colors.dangerText)
}

@Composable
private fun LinkStep(model: RecoveryModel, link: CreatedRecoveryLink, finish: () -> Unit, back: () -> Unit, modifier: Modifier) {
    val now by clock()
    val name = model.person.name
    PageScaffold(
        title = stringResource(R.string.recovery_title),
        back = back,
        modifier = modifier,
        buttons = {
            RevokeButton(enabled = !model.busy) { model.submitRevoke() }
            PrimaryButton(title = stringResource(R.string.common_done), onClick = finish)
        },
    ) {
        Column(verticalArrangement = Arrangement.spacedBy(20.dp)) {
            Text(
                stringResource(R.string.recovery_ready, name),
                modifier = Modifier.fillMaxWidth(),
                style = MaterialTheme.typography.bodyMedium,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                textAlign = TextAlign.Center,
            )
            OneTimeLinkView(
                url = link.url,
                expiresAt = link.expiresAt,
                now = now,
                shareText = stringResource(R.string.recovery_share_text, name),
                footnote = stringResource(R.string.recovery_footnote, name),
                qrLabel = stringResource(R.string.recovery_qr),
            )
            model.error?.let { ErrorLine(it) }
        }
    }
}

/** The clock of a page with a countdown, every ten seconds. */
@Composable
private fun clock() = produceState(Instant.now()) {
    while (true) {
        delay(CLOCK_TICK_MS)
        value = Instant.now()
    }
}

private const val CLOCK_TICK_MS = 10_000L
