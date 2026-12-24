package familyhub.app.ui.admin

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.LocalTextStyle
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.input.KeyboardCapitalization
import androidx.compose.ui.unit.dp
import familyhub.app.R
import familyhub.app.model.ActiveHub
import familyhub.app.model.AdminStore
import familyhub.app.model.FamilySheetModel
import familyhub.app.model.RecoveryModel
import familyhub.app.ui.AdaptiveListItem
import familyhub.app.ui.AppFormat
import familyhub.app.ui.family.AppLanguage
import familyhub.app.ui.family.AvatarTile
import familyhub.app.ui.family.CompactError
import familyhub.app.ui.family.ErrorDialog
import familyhub.app.ui.family.PageBack
import familyhub.app.ui.family.PageScaffold
import familyhub.app.ui.family.PlaceholderRows
import familyhub.app.ui.family.RecoveryContent
import familyhub.app.ui.family.Section
import familyhub.app.ui.family.semanticsLabel
import familyhub.app.ui.ownDirection
import familyhub.app.ui.warning
import familyhub.hubkit.models.AdminAccount
import familyhub.hubkit.models.AdminOwner
import familyhub.hubkit.models.PersonRef
import familyhub.hubkit.models.RecoveryLinkInfo
import familyhub.hubkit.models.RecoveryState
import kotlinx.coroutines.launch
import java.text.NumberFormat
import java.time.Instant
import java.util.Locale

/** The key under which A3's model for [accountId] survives a rotation ([ActiveHub.kept]). */
fun familySheetKey(accountId: String) = "admin-family:$accountId"

/** The key of an owner's recovery page: not F4's, which may be open for the same person in the Family tab. */
fun ownerRecoveryKey(personId: String) = "admin-recovery:$personId"

private fun AdminOwner.liveRecovery(): RecoveryLinkInfo? = (recovery as? RecoveryState.Allowed)?.link

/**
 * A3: a family's counts, its owners with «Restore access», and the deletion with the name typed (`FamilySheet` of
 * `fh:ios/FamilyHub/UI/Admin/AdminFamilies.swift`, family-hub v1.16.0). Closes itself when the family is gone.
 */
@Composable
fun FamilySheetScreen(
    hub: ActiveHub,
    store: AdminStore,
    accountId: String,
    openRecovery: (AdminOwner) -> Unit,
    close: () -> Unit,
) {
    val model = remember(hub, accountId) { hub.kept(familySheetKey(accountId)) { FamilySheetModel(hub, store, accountId) } }
    val account = model.account
    // The page stays drawn while it leaves after the deletion.
    var last by remember { mutableStateOf(account) }
    if (account != null) last = account
    LaunchedEffect(store) { if (store.accounts == null) store.refreshAccounts() }
    val gone = store.accounts != null && account == null
    LaunchedEffect(gone) { if (gone) close() }
    val shown = account ?: last
    val snackbar = remember { SnackbarHostState() }
    val scope = rememberCoroutineScope()
    val haptic = LocalHapticFeedback.current
    val revokedWords = stringResource(R.string.recovery_revoked)
    val flash = store.flash
    LaunchedEffect(flash) {
        if (flash == AdminStore.Flash.RecoveryRevoked) {
            store.consumeFlash(flash)
            haptic.warning()
            // Not in this effect: consuming the flash changes its key, which would cancel the snackbar at once.
            scope.launch { snackbar.showSnackbar(revokedWords) }
        }
    }
    // The owner the question is about, by id: it stays across a rotation.
    var revoking: String? by rememberSaveable { mutableStateOf(null) }
    PageBack(close)
    PageScaffold(title = shown?.name.orEmpty(), back = close, snackbar = snackbar, sidePadding = 0.dp) {
        if (shown == null) {
            val error = store.accountsError
            if (error == null) PlaceholderRows() else CompactError(error, retry = { scope.launch { store.refreshAccounts() } })
        } else {
            FamilyContent(hub, model, shown, openRecovery, revoke = { revoking = it.id })
        }
    }
    val owner = account?.owners?.firstOrNull { it.id == revoking }
    if (owner != null) {
        AlertDialog(
            onDismissRequest = { revoking = null },
            title = { Text(stringResource(R.string.ios_recovery_revoke_confirm, owner.name)) },
            confirmButton = {
                TextButton(onClick = {
                    revoking = null
                    model.revoke(owner)
                }) { Text(stringResource(R.string.recovery_revoke), color = MaterialTheme.colorScheme.error) }
            },
            dismissButton = { TextButton(onClick = { revoking = null }) { Text(stringResource(R.string.common_cancel)) } },
        )
    }
    model.error?.let { ErrorDialog(it, dismiss = { model.error = null }) }
}

@Composable
private fun FamilyContent(
    hub: ActiveHub,
    model: FamilySheetModel,
    account: AdminAccount,
    openRecovery: (AdminOwner) -> Unit,
    revoke: (AdminOwner) -> Unit,
) {
    val context = LocalContext.current
    val tags = remember { AppLanguage.tags(context) }
    val locale = AppLanguage.resolve(tags, LocalConfiguration.current.locales)
    Column(Modifier.fillMaxWidth()) {
        Section(footer = stringResource(R.string.admin_family_private)) {
            Fact(stringResource(R.string.admin_family_people_title), count(account.members, locale))
            Fact(stringResource(R.string.admin_family_services_title), count(account.modules, locale))
            Fact(stringResource(R.string.admin_family_created_at), AppFormat.day(account.createdAt, locale))
        }
        val owners = account.owners.orEmpty()
        if (hub.document?.gatekeeper?.recovery == true && owners.isNotEmpty()) {
            Section(header = stringResource(R.string.admin_family_owners), footer = stringResource(R.string.recovery_owner_footer)) {
                owners.forEach { OwnerRow(it, locale, open = { openRecovery(it) }, revoke = { revoke(it) }, busy = model.busy) }
            }
        }
        if (hub.me?.account?.id == account.id) {
            Text(
                stringResource(R.string.admin_family_own),
                Modifier.padding(horizontal = 32.dp, vertical = 16.dp),
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
        } else {
            Deletion(model, account)
        }
    }
}

@Composable
private fun count(value: Int, locale: Locale): String = NumberFormat.getIntegerInstance(locale).format(value)

@Composable
private fun Fact(title: String, value: String) {
    AdaptiveListItem(
        headlineContent = { Text(title) },
        trailingContent = {
            Text(value, style = MaterialTheme.typography.bodyLarge, color = MaterialTheme.colorScheme.onSurfaceVariant)
        },
    )
}

@Composable
private fun OwnerRow(owner: AdminOwner, locale: Locale, open: () -> Unit, revoke: () -> Unit, busy: Boolean) {
    val live = owner.liveRecovery()
    val words = if (live == null) {
        stringResource(R.string.recovery_owner)
    } else {
        stringResource(R.string.recovery_until, AppFormat.relative(live.expiresAt, Instant.now(), locale))
    }
    AdaptiveListItem(
        headlineContent = { Text(owner.name, style = LocalTextStyle.current.ownDirection()) },
        supportingContent = { Text(words) },
        modifier = Modifier.clickable(
            role = Role.Button,
            onClickLabel = stringResource(R.string.recovery_open_label, owner.name),
            onClick = open,
        ),
        leadingContent = { AvatarTile(owner.id, owner.name, colorIndex = null, size = 40.dp) },
        trailingContent = live?.let {
            {
                val label = stringResource(R.string.recovery_revoke_label, owner.name)
                TextButton(onClick = revoke, enabled = !busy, modifier = Modifier.semanticsLabel(label)) {
                    Text(stringResource(R.string.account_invite_revoke), color = MaterialTheme.colorScheme.error)
                }
            }
        },
    )
}

@Composable
private fun Deletion(model: FamilySheetModel, account: AdminAccount) {
    Section(header = stringResource(R.string.admin_family_delete_type, account.name)) {
        OutlinedTextField(
            value = model.typed,
            onValueChange = { model.typed = it },
            modifier = Modifier.fillMaxWidth().padding(12.dp),
            label = { Text(stringResource(R.string.admin_family_name)) },
            placeholder = { Text(account.name) },
            singleLine = true,
            keyboardOptions = KeyboardOptions(capitalization = KeyboardCapitalization.None, autoCorrectEnabled = false),
        )
    }
    DestructiveButton(
        title = stringResource(R.string.admin_family_delete),
        onClick = { model.delete(account) },
        modifier = Modifier.padding(16.dp),
        enabled = model.matches(account) && !model.busy,
        busy = model.deleting,
    )
}

/**
 * «Restore access» for an owner of any family, over A3: F4's page on the hub's route. The families are read again when it
 * is left.
 */
@Composable
fun OwnerRecoveryScreen(hub: ActiveHub, store: AdminStore, id: String, name: String, close: () -> Unit) {
    val model = remember(hub, id) {
        hub.kept(ownerRecoveryKey(id)) {
            val live = store.accounts.orEmpty().flatMap { it.owners.orEmpty() }.firstOrNull { it.id == id }?.liveRecovery()
            RecoveryModel(hub, PersonRef(id, name), RecoveryModel.Route.Hub, live)
        }
    }
    // However the page goes (the arrow, «Done», the tab tapped again), the owner's link may have changed.
    DisposableEffect(model) { onDispose { hub.launch { store.refreshAccounts() } } }
    LaunchedEffect(model.finished) {
        if (!model.finished) return@LaunchedEffect
        if (model.outcome == RecoveryModel.Outcome.Revoked) store.say(AdminStore.Flash.RecoveryRevoked)
        close()
    }
    RecoveryContent(model, finish = close, back = close)
}
