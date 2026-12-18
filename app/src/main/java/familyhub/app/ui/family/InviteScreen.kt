package familyhub.app.ui.family

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.KeyboardCapitalization
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import familyhub.app.R
import familyhub.app.model.ActiveHub
import familyhub.app.model.FamilyModel
import familyhub.app.model.InviteError
import familyhub.app.model.InviteModel
import familyhub.app.model.takeCharacters
import familyhub.app.theme.FamilyHubTheme
import familyhub.app.ui.onboarding.PrimaryButton
import familyhub.app.ui.onboarding.errorText
import familyhub.hubkit.models.CreatedLink
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import java.time.Instant

/** The key under which F2's model survives a rotation ([ActiveHub.kept]). */
const val INVITE_PAGE_KEY = "invite"

/**
 * F2: invite a person (`InviteSheet` of `fh:ios/FamilyHub/UI/Family/InviteSheet.swift`, family-hub v1.11.0): the name,
 * then the one-time link with its QR code. [close] leaves the page; the people are read again when a link was made.
 */
@Composable
fun InviteScreen(hub: ActiveHub, family: FamilyModel, close: () -> Unit) {
    val model = remember(hub) { hub.kept(INVITE_PAGE_KEY) { InviteModel(hub) } }
    val leave = {
        if (model.created != null) family.invalidate()
        close()
    }
    InviteContent(hub, model, leave)
}

/** F2 drawn from [model]; a test or a preview holds the model in the state it wants. */
@Composable
fun InviteContent(hub: ActiveHub, model: InviteModel, close: () -> Unit, modifier: Modifier = Modifier) {
    val link = model.created
    PageBack(close)
    if (link == null) {
        NameStep(model, close, modifier)
    } else {
        LinkStep(hub, model, link, close, modifier)
    }
}

@Composable
private fun NameStep(model: InviteModel, close: () -> Unit, modifier: Modifier) {
    val focus = remember { FocusRequester() }
    LaunchedEffect(Unit) { focus.requestFocus() }
    PageScaffold(
        title = stringResource(R.string.invite_title),
        back = close,
        modifier = modifier,
        buttons = {
            PrimaryButton(
                title = stringResource(R.string.invite_create),
                onClick = { model.submit() },
                busy = model.busy,
            )
        },
    ) {
        val error = model.error
        OutlinedTextField(
            value = model.name,
            onValueChange = { model.name = it.takeCharacters(InviteModel.MAX_LENGTH) },
            modifier = Modifier.fillMaxWidth().focusRequester(focus),
            label = { Text(stringResource(R.string.invite_name)) },
            singleLine = true,
            isError = error != null,
            keyboardOptions = KeyboardOptions(capitalization = KeyboardCapitalization.Words, imeAction = ImeAction.Done),
            keyboardActions = KeyboardActions(onDone = { model.submit() }),
            supportingText = {
                if (error != null) {
                    Text(inviteErrorText(error), color = FamilyHubTheme.colors.dangerText)
                } else {
                    Text(stringResource(R.string.invite_name_hint))
                }
            },
        )
    }
}

@Composable
private fun inviteErrorText(error: InviteError): String = when (error) {
    InviteError.Required -> stringResource(R.string.form_required)
    is InviteError.Refused -> errorText(error.code)
}

@Composable
private fun LinkStep(hub: ActiveHub, model: InviteModel, link: CreatedLink, close: () -> Unit, modifier: Modifier) {
    val now by produceState(Instant.now()) {
        while (true) {
            delay(CLOCK_TICK_MS)
            value = Instant.now()
        }
    }
    val locale = androidx.compose.ui.platform.LocalConfiguration.current.locales[0]
    PageScaffold(
        title = stringResource(R.string.invite_title),
        back = close,
        modifier = modifier,
        buttons = { PrimaryButton(title = stringResource(R.string.common_done), onClick = close) },
    ) {
        Column(verticalArrangement = Arrangement.spacedBy(20.dp)) {
            Text(
                stringResource(R.string.invite_ready, model.madeFor),
                modifier = Modifier.fillMaxWidth(),
                style = MaterialTheme.typography.bodyMedium,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                textAlign = TextAlign.Center,
            )
            OneTimeLinkView(
                url = link.url,
                expiresAt = link.expiresAt,
                now = now,
                shareText = stringResource(R.string.invite_share_text, hub.me?.account?.name.orEmpty()),
                footnote = stringResource(R.string.invite_footnote, familyhub.app.ui.AppFormat.dateTime(link.expiresAt, locale)),
                qrLabel = stringResource(R.string.invite_qr),
                showsCountdown = false,
                modifier = Modifier.padding(bottom = 8.dp),
            )
        }
    }
}

private const val CLOCK_TICK_MS = 10_000L
