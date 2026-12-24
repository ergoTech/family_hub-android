package familyhub.app.ui.admin

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.KeyboardCapitalization
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import familyhub.app.R
import familyhub.app.model.ActiveHub
import familyhub.app.model.AdminStore
import familyhub.app.model.CreateFamilyModel
import familyhub.app.model.quoted
import familyhub.app.theme.FamilyHubTheme
import familyhub.app.ui.AppFormat
import familyhub.app.ui.family.AppLanguage
import familyhub.app.ui.family.ErrorDialog
import familyhub.app.ui.family.OneTimeLinkView
import familyhub.app.ui.family.PageBack
import familyhub.app.ui.family.PageScaffold
import familyhub.app.ui.isLargeText
import familyhub.app.ui.onboarding.PrimaryButton
import familyhub.hubkit.models.AdminAccountCreated
import kotlinx.coroutines.delay
import java.time.Instant

/** The key under which A2's model survives a rotation ([ActiveHub.kept]). */
const val CREATE_FAMILY_PAGE_KEY = "admin-create-family"

/**
 * A2: a new family, then its owner's one-time link with the QR code (`CreateFamilySheet` of
 * `fh:ios/FamilyHub/UI/Admin/AdminFamilies.swift`, family-hub v1.16.0). While the request runs and once the link is on
 * screen only «Done» leaves, as the iOS sheet cannot be swiped away: nothing can make this link again.
 */
@Composable
fun CreateFamilyScreen(hub: ActiveHub, store: AdminStore, close: () -> Unit) {
    val model = remember(hub) { hub.kept(CREATE_FAMILY_PAGE_KEY) { CreateFamilyModel(hub, store) } }
    val back = { if (!model.locked) close() }
    PageBack(back)
    val created = model.created
    if (created == null) NamesStep(model, back) else LinkStep(created, model.madeFor, close)
    model.error?.let { ErrorDialog(it, dismiss = { model.error = null }) }
}

@Composable
private fun NamesStep(model: CreateFamilyModel, back: () -> Unit) {
    val nameFocus = remember { FocusRequester() }
    val ownerFocus = remember { FocusRequester() }
    LaunchedEffect(Unit) { nameFocus.requestFocus() }
    PageScaffold(
        title = stringResource(R.string.admin_family_create),
        back = back,
        buttons = {
            PrimaryButton(title = stringResource(R.string.admin_family_create_button), onClick = model::submit, busy = model.busy)
        },
    ) {
        OutlinedTextField(
            value = model.name,
            onValueChange = model::editName,
            modifier = Modifier.fillMaxWidth().focusRequester(nameFocus),
            label = { Text(stringResource(R.string.admin_family_name)) },
            // The page opens with this field focused; at the large sizes the example takes two lines, over which the cursor
            // of a one-line field is drawn, so the label stands alone there.
            placeholder = if (isLargeText()) null else {
                { Text(stringResource(R.string.onboarding_family_placeholder)) }
            },
            singleLine = true,
            isError = model.nameMissing,
            keyboardOptions = KeyboardOptions(capitalization = KeyboardCapitalization.Words, imeAction = ImeAction.Next),
            keyboardActions = KeyboardActions(onNext = { ownerFocus.requestFocus() }),
            supportingText = if (model.nameMissing) {
                { Text(stringResource(R.string.form_required), color = FamilyHubTheme.colors.dangerText) }
            } else {
                null
            },
        )
        OutlinedTextField(
            value = model.owner,
            onValueChange = model::editOwner,
            modifier = Modifier.fillMaxWidth().focusRequester(ownerFocus),
            label = { Text(stringResource(R.string.admin_family_owner)) },
            singleLine = true,
            isError = model.ownerMissing,
            keyboardOptions = KeyboardOptions(capitalization = KeyboardCapitalization.Words, imeAction = ImeAction.Done),
            keyboardActions = KeyboardActions(onDone = { model.submit() }),
            supportingText = {
                if (model.ownerMissing) {
                    Text(stringResource(R.string.form_required), color = FamilyHubTheme.colors.dangerText)
                } else {
                    Text(stringResource(R.string.admin_family_owner_hint))
                }
            },
        )
    }
}

@Composable
private fun LinkStep(created: AdminAccountCreated, owner: String, done: () -> Unit) {
    val now by produceState(Instant.now()) {
        while (true) {
            delay(CLOCK_TICK_MS)
            value = Instant.now()
        }
    }
    val context = LocalContext.current
    val tags = remember { AppLanguage.tags(context) }
    val locale = AppLanguage.resolve(tags, LocalConfiguration.current.locales)
    val family = quoted(created.account.name, locale)
    PageScaffold(
        title = stringResource(R.string.admin_family_create),
        back = {},
        arrow = false,
        buttons = { PrimaryButton(title = stringResource(R.string.common_done), onClick = done) },
    ) {
        Column(verticalArrangement = Arrangement.spacedBy(20.dp)) {
            Text(
                stringResource(R.string.admin_family_created, family, owner),
                modifier = Modifier.fillMaxWidth(),
                style = MaterialTheme.typography.bodyMedium,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                textAlign = TextAlign.Center,
            )
            OneTimeLinkView(
                url = created.invite.url,
                expiresAt = created.invite.expiresAt,
                now = now,
                shareText = stringResource(R.string.admin_family_share_text, family),
                footnote = stringResource(R.string.invite_footnote, AppFormat.dateTime(created.invite.expiresAt, locale)),
                qrLabel = stringResource(R.string.invite_qr),
                showsCountdown = false,
            )
        }
    }
}

private const val CLOCK_TICK_MS = 10_000L
