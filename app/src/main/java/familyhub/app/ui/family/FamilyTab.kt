package familyhub.app.ui.family

import android.widget.Toast
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.selection.selectableGroup
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.ListItem
import androidx.compose.material3.ListItemDefaults
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.RadioButton
import androidx.compose.material3.Scaffold
import androidx.compose.material3.SnackbarHost
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TopAppBar
import androidx.compose.material3.pulltorefresh.PullToRefreshBox
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.unit.dp
import familyhub.app.R
import familyhub.app.appearance.AppearanceSetting
import familyhub.app.model.ActionDroppedException
import familyhub.app.model.ActiveHub
import familyhub.app.model.FamilyModel
import familyhub.app.model.TunnelModel
import familyhub.app.theme.FamilyHubTheme
import familyhub.app.ui.AdaptiveListItem
import familyhub.app.ui.AppFormat
import familyhub.app.ui.BarTitle
import familyhub.app.ui.DialogText
import familyhub.app.ui.HapticOnce
import familyhub.app.ui.failure
import familyhub.app.ui.onboarding.HubRow
import familyhub.app.ui.onboarding.errorText
import familyhub.app.ui.services.ViewUrlOpener
import familyhub.app.ui.tunnel.TunnelEntryRow
import familyhub.app.ui.warning
import familyhub.hubkit.client.HubError
import familyhub.hubkit.client.HubErrorCode
import familyhub.hubkit.icons.TileColor
import familyhub.hubkit.models.InviteRow
import familyhub.hubkit.models.Member
import familyhub.hubkit.models.PendingRecovery
import familyhub.hubkit.models.Role as PersonRole
import familyhub.hubkit.models.SelfDelete
import familyhub.hubkit.models.TunnelScope
import java.time.Instant
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch

/** The pages the Family tab opens (`FamilyRoute` of `FamilyTab.swift`), the shell's own screens for them where made. */
enum class FamilyPage {
    /** «Notifications and calls»: for a hub with pushes, the switches and a note that the phone gets none yet (T5.3). */
    Notify,

    /** F5 «Passkeys». */
    Passkeys,
}

/** Where a tap on the Family tab's root goes. */
sealed interface FamilyDestination {
    /** S1 «Hub». */
    data object Hub : FamilyDestination

    /** F10 «Appearance». */
    data object Appearance : FamilyDestination

    /** F2 «Invite to the family». */
    data object Invite : FamilyDestination

    /** F3, the page of the person [id]. */
    data class Person(val id: String, val name: String) : FamilyDestination

    /** F8 «Where you're signed in». */
    data object Sessions : FamilyDestination

    /** F11 «Family log» / «My activity». */
    data object Audit : FamilyDestination

    /** «Delete my account». */
    data object Leave : FamilyDestination

    /** F12 «Delete everything». */
    data object Delete : FamilyDestination

    /** «Family internet», the owner's. */
    data object Tunnel : FamilyDestination

    /** A page this build has not made yet. */
    data class Page(val page: FamilyPage) : FamilyDestination
}

/**
 * The Family tab's root (F1): the person, the hub, the family's people, sign-in, language and appearance, the log,
 * «About», «Sign out», «Delete my account» while the hub offers it, and «Delete everything»
 * (`fh:ios/FamilyHub/UI/Family/FamilyTab.swift`, family-hub v1.17.1). The shell keeps
 * the [family] model across the tab's screens; the root reads the hub once, on a pull, and when the hub answers again.
 */
@Composable
fun FamilyRoot(hub: ActiveHub, family: FamilyModel, open: (FamilyDestination) -> Unit, modifier: Modifier = Modifier) {
    LaunchedEffect(family, hub.refreshEpoch, family.staleness) { family.loadOnce(hub.refreshEpoch) }
    // The hub gives the family's tunnel to its owner only.
    val owner = hub.isOwner
    LaunchedEffect(hub, hub.refreshEpoch, owner) { if (owner) TunnelModel.of(hub, TunnelScope.Family).loadOnce(hub.refreshEpoch) }
    // The relative times and the banner's end follow the clock, once a minute.
    val now by produceState(Instant.now()) {
        while (true) {
            delay(CLOCK_TICK_MS)
            value = Instant.now()
        }
    }
    FamilyScreen(hub, family, now = now, open = open, modifier = modifier)
}

private const val CLOCK_TICK_MS = 60_000L

/** F1 drawn from [family]; [FamilyRoot] reads, and a test or a preview holds the model in the state it wants. */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun FamilyScreen(
    hub: ActiveHub,
    family: FamilyModel,
    now: Instant,
    open: (FamilyDestination) -> Unit,
    modifier: Modifier = Modifier,
    about: About = About.app,
) {
    val scope = rememberCoroutineScope()
    val snackbar = remember { SnackbarHostState() }
    val haptic = LocalHapticFeedback.current
    // The invite the question is about, by its id: it stays across a rotation.
    var revoking: String? by rememberSaveable { mutableStateOf(null) }
    var error: Throwable? by remember { mutableStateOf(null) }
    var pulling by remember { mutableStateOf(false) }
    val revoked = stringResource(R.string.account_invite_revoked)
    val context = LocalContext.current
    // What the page that closed said: a link revoked, a person removed.
    val flash = family.flash
    val flashText = when (flash) {
        FamilyModel.Flash.RecoveryRevoked -> stringResource(R.string.recovery_revoked)
        is FamilyModel.Flash.MemberRemoved -> stringResource(R.string.account_member_removed, flash.name)
        null -> null
    }
    LaunchedEffect(flash) {
        if (flash != null && flashText != null) {
            family.consumeFlash(flash)
            haptic.warning()
            // Not in this effect: consuming the flash changes its key, which would cancel the snackbar at once.
            scope.launch { snackbar.showSnackbar(flashText) }
        }
    }
    val invite = family.account?.invites?.firstOrNull { it.id == revoking }
    Scaffold(
        modifier = modifier,
        topBar = { TopAppBar(title = { BarTitle(family.title) }) },
        snackbarHost = { SnackbarHost(snackbar) },
    ) { padding ->
        PullToRefreshBox(
            isRefreshing = pulling,
            onRefresh = {
                pulling = true
                scope.launch {
                    try {
                        if (hub.isOwner) launch { TunnelModel.of(hub, TunnelScope.Family).load() }
                        family.load()
                    } finally {
                        pulling = false
                    }
                }
            },
            modifier = Modifier.padding(padding).fillMaxSize(),
        ) {
            FamilyList(
                hub, family, now, open, about,
                openLink = {
                    if (!ViewUrlOpener(context).open(it)) Toast.makeText(context, R.string.android_no_browser, Toast.LENGTH_LONG).show()
                },
                revoke = { revoking = it.id },
                retry = { scope.launch { family.load() } },
            )
        }
    }
    if (invite != null) {
        RevokeInviteDialog(
            invite,
            revoke = {
                revoking = null
                scope.launch {
                    try {
                        family.revokeInvite(invite)
                        haptic.warning()
                        snackbar.showSnackbar(revoked)
                    } catch (_: ActionDroppedException) {
                        // Cancelled or no longer wanted: nothing to say.
                    } catch (e: CancellationException) {
                        throw e
                    } catch (e: HubError) {
                        if (e.code == HubErrorCode.NotFound) family.load() else error = e
                    } catch (e: Exception) {
                        // A failed prompt or key (the step-up): the alert says something went wrong.
                        error = e
                    }
                }
            },
            cancel = { revoking = null },
        )
    }
    error?.let { ErrorDialog(it, dismiss = { error = null }) }
}

@Composable
private fun FamilyList(
    hub: ActiveHub,
    family: FamilyModel,
    now: Instant,
    open: (FamilyDestination) -> Unit,
    about: About,
    openLink: (String) -> Unit,
    revoke: (InviteRow) -> Unit,
    retry: () -> Unit,
) {
    val context = LocalContext.current
    val tags = remember { AppLanguage.tags(context) }
    // The language of the texts, also the one dates and times are written in.
    val locale = AppLanguage.resolve(tags, LocalConfiguration.current.locales)
    val appearance = rememberAppearance()
    var picking by rememberSaveable { mutableStateOf(false) }
    val owner = hub.isOwner
    Column(Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(bottom = 16.dp)) {
        hub.livePendingRecovery(now)?.let { pending ->
            Section { PendingRecoveryBanner(pending, locale) }
        }
        Section {
            hub.me?.let {
                val color = family.account?.peopleColors?.get(it.person.id)
                PersonRow(it.person.id, it.person.name, personRole(it.person.role, it.person.superadmin), color)
            }
            HubRow(
                name = hub.document?.name ?: hub.saved.name,
                origin = hub.saved.origin,
                modifier = Modifier.clickable(role = Role.Button) { open(FamilyDestination.Hub) },
                trailing = { Chevron() },
            )
        }
        PeopleSection(hub, family, now, locale, open, revoke, retry)
        val push = hub.document?.push == true
        // Only once the hub answered for it: an older hub has no tunnels, and no row.
        val tunnel = if (owner) TunnelModel.of(hub, TunnelScope.Family).takeIf { it.state != null } else null
        if (push || tunnel != null) {
            Section {
                if (push) {
                    TileRow(R.drawable.ic_bell, Color(0xFFFF3B30), stringResource(R.string.push_title)) {
                        open(FamilyDestination.Page(FamilyPage.Notify))
                    }
                }
                if (tunnel != null) TunnelEntryRow(tunnel, open = { open(FamilyDestination.Tunnel) })
            }
        }
        Section(header = stringResource(R.string.account_security)) {
            TileRow(
                R.drawable.ic_key, TileColor.Gray.color(), stringResource(R.string.passkeys_title),
                value = family.passkeyCount?.toString(),
            ) { open(FamilyDestination.Page(FamilyPage.Passkeys)) }
            TileRow(
                R.drawable.ic_phone, TileColor.Blue.color(), stringResource(R.string.sessions_list_title),
                value = family.sessionCount?.toString(),
            ) { open(FamilyDestination.Sessions) }
        }
        Section(
            header = stringResource(R.string.account_appearance),
            // Only the system's own screen is chosen "in Settings": the app's own list (Android 12 and older) is here.
            footer = if (AppLanguage.systemChoosesLanguage) stringResource(R.string.ios_language_footer) else null,
        ) {
            TileRow(
                R.drawable.ic_globe, TileColor.Indigo.color(), stringResource(R.string.language_title),
                value = AppLanguage.name(locale),
            ) { if (!AppLanguage.openSystemSettings(context)) picking = true }
            TileRow(
                R.drawable.ic_palette, TileColor.Purple.color(), stringResource(R.string.appearance_title),
                value = stringResource(appearanceTitle(appearance)),
            ) { open(FamilyDestination.Appearance) }
        }
        Section {
            TileRow(
                R.drawable.ic_history, TileColor.Teal.color(),
                stringResource(if (owner) R.string.audit_account_title else R.string.audit_mine_title),
            ) { open(FamilyDestination.Audit) }
        }
        AboutSection(about, openLink)
        Section {
            SignOutRow(hub)
        }
        // Only while the hub offers it (`self_delete` on the account); the page says why not when it may not be done.
        family.account?.selfDelete?.let { selfDelete ->
            Section(
                footer = if (selfDelete == SelfDelete.Allowed) stringResource(R.string.leave_footer, family.title) else null,
            ) {
                TileRow(
                    R.drawable.ic_person_remove, Color(0xFFFF3B30), stringResource(R.string.leave_row),
                    titleColor = FamilyHubTheme.colors.dangerText,
                ) { open(FamilyDestination.Leave) }
            }
        }
        if (owner) {
            Section(footer = stringResource(R.string.account_delete_footer, family.title)) {
                TileRow(
                    R.drawable.ic_delete, Color(0xFFFF3B30), stringResource(R.string.account_delete),
                    titleColor = FamilyHubTheme.colors.dangerText,
                ) { open(FamilyDestination.Delete) }
            }
        }
    }
    if (picking) LanguageDialog(dismiss = { picking = false })
}

/** The words of the appearance choice (`AppearanceSetting.title`). */
fun appearanceTitle(setting: AppearanceSetting): Int = when (setting) {
    AppearanceSetting.SYSTEM -> R.string.appearance_system
    AppearanceSetting.LIGHT -> R.string.appearance_light
    AppearanceSetting.DARK -> R.string.appearance_dark
}

@Composable
private fun PeopleSection(
    hub: ActiveHub,
    family: FamilyModel,
    now: Instant,
    locale: java.util.Locale,
    open: (FamilyDestination) -> Unit,
    revoke: (InviteRow) -> Unit,
    retry: () -> Unit,
) {
    val account = family.account
    Section(
        header = stringResource(R.string.account_people),
        footer = if (hub.isOwner && account != null) {
            stringResource(if (family.recoveryOn) R.string.account_people_footer_recovery else R.string.account_people_footer)
        } else {
            null
        },
    ) {
        val error = family.accountError
        when {
            account != null -> {
                account.members.forEach { member ->
                    val manage = family.canManage(member)
                    TwoLineRow(
                        title = if (member.you) stringResource(R.string.account_member_you, member.name) else member.name,
                        subtitle = memberSubtitle(member, hub.isOwner, now, locale),
                        leading = { AvatarTile(member.id, member.name, account.peopleColors?.get(member.id)) },
                        chevron = manage,
                        onClick = if (manage) { { open(FamilyDestination.Person(member.id, member.name)) } } else null,
                    )
                }
                account.invites.forEach { invite ->
                    TwoLineRow(
                        title = invite.name,
                        subtitle = stringResource(R.string.account_invite_until, AppFormat.relative(invite.expiresAt, now, locale)),
                        leading = { IconTile(R.drawable.ic_mail, TileColor.Gray.color()) },
                        chevron = hub.isOwner,
                        onClick = if (hub.isOwner) { { revoke(invite) } } else null,
                    )
                }
                if (hub.isOwner) {
                    ListItem(
                        headlineContent = { Text(stringResource(R.string.account_invite), color = MaterialTheme.colorScheme.primary) },
                        modifier = Modifier.clickable(role = Role.Button) { open(FamilyDestination.Invite) },
                        leadingContent = { IconTile(R.drawable.ic_person_add, TileColor.Blue.color()) },
                        colors = ListItemDefaults.colors(containerColor = Color.Transparent),
                    )
                }
            }
            error != null -> CompactError(error, retry)
            else -> PlaceholderRows()
        }
    }
}

/** A person's role and, while a recovery link of theirs lives and the viewer owns the family, when it ends. */
@Composable
private fun memberSubtitle(member: Member, viewerIsOwner: Boolean, now: Instant, locale: java.util.Locale): String {
    val role = stringResource(if (member.role == PersonRole.Owner) R.string.role_owner else R.string.role_member)
    val link = (member.recovery as? familyhub.hubkit.models.RecoveryState.Allowed)?.link
    return if (viewerIsOwner && link != null && link.expiresAt.isAfter(now)) {
        AppFormat.join(role, stringResource(R.string.recovery_until, AppFormat.relative(link.expiresAt, now, locale)))
    } else {
        AppFormat.join(role, stringResource(R.string.account_member_since, AppFormat.day(member.joinedAt, locale)))
    }
}

@Composable
private fun personRole(role: PersonRole, superadmin: Boolean): String {
    val text = stringResource(if (role == PersonRole.Owner) R.string.role_owner else R.string.role_member)
    return if (superadmin) "$text · ${stringResource(R.string.role_superadmin)}" else text
}

/** The signed-in person: initials, name, role. */
@Composable
private fun PersonRow(id: String, name: String, role: String, colorIndex: Int?) {
    AdaptiveListItem(
        headlineContent = { Text(name, style = MaterialTheme.typography.titleMedium) },
        supportingContent = { Text(role) },
        leadingContent = { AvatarTile(id, name, colorIndex, size = 44.dp) },
    )
}

/**
 * The read-only banner of a recovery link someone made for the signed-in person (`Me.pendingRecovery`): the person may
 * not have asked for it, so they see who made it and are told whom to ask. They cannot withdraw it.
 */
@Composable
internal fun PendingRecoveryBanner(pending: PendingRecovery, locale: java.util.Locale) {
    Row(Modifier.padding(16.dp), horizontalArrangement = Arrangement.spacedBy(12.dp), verticalAlignment = Alignment.Top) {
        Icon(painterResource(R.drawable.ic_warning), contentDescription = null, tint = FamilyHubTheme.colors.warningText)
        Text(
            stringResource(
                R.string.recovery_pending_text,
                pending.createdBy.name,
                AppFormat.dateTime(pending.expiresAt, locale),
                pending.createdBy.name,
            ),
            style = MaterialTheme.typography.bodyMedium,
        )
    }
}

/** F1's «Sign out»: signs out of the active hub on this phone, then O7 for it. */
@Composable
private fun SignOutRow(hub: ActiveHub) {
    var busy by remember { mutableStateOf(false) }
    Row(
        Modifier
            .fillMaxWidth()
            .clickable(enabled = !busy, role = Role.Button) {
                busy = true
                // The tabs go away with the sign-in: the app's scope finishes it, and the row is not pressed twice.
                hub.signOut()
            }
            .padding(16.dp),
        horizontalArrangement = Arrangement.Center,
    ) {
        Text(stringResource(R.string.account_logout), color = FamilyHubTheme.colors.dangerText)
    }
}

/** The question before an invite is revoked. */
@Composable
private fun RevokeInviteDialog(invite: InviteRow, revoke: () -> Unit, cancel: () -> Unit) {
    AlertDialog(
        onDismissRequest = cancel,
        title = { Text(stringResource(R.string.account_invite_revoke_confirm, invite.name)) },
        text = { DialogText(stringResource(R.string.account_invite_revoke_text)) },
        confirmButton = {
            TextButton(onClick = revoke, colors = ButtonDefaults.textButtonColors(contentColor = MaterialTheme.colorScheme.error)) {
                Text(stringResource(R.string.account_invite_revoke))
            }
        },
        dismissButton = { TextButton(onClick = cancel) { Text(stringResource(R.string.common_cancel)) } },
    )
}

/** A write that failed: what the hub said. */
@Composable
fun ErrorDialog(error: Throwable, dismiss: () -> Unit) {
    HapticOnce(error) { failure() }
    AlertDialog(
        onDismissRequest = dismiss,
        title = { Text(stringResource(R.string.error_title)) },
        // A module's refusal of an action is its own sentence for the person (`ErrorWords.text` on iOS).
        text = { DialogText((error as? HubError)?.refusal ?: errorText((error as? HubError)?.code ?: HubErrorCode.Internal)) },
        confirmButton = { TextButton(onClick = dismiss) { Text(stringResource(R.string.common_ok)) } },
    )
}

/**
 * The app's own list of languages, for Android 12 and older, which have no system screen for it (and for a device
 * whose system leaves that screen out): «Match system» and the languages of the app, the current one marked.
 */
@Composable
private fun LanguageDialog(dismiss: () -> Unit) {
    val context = LocalContext.current
    val tags = remember { AppLanguage.tags(context) }
    val chosen = remember { AppLanguage.chosen() }
    AlertDialog(
        onDismissRequest = dismiss,
        title = { Text(stringResource(R.string.language_title)) },
        text = {
            Column(Modifier.selectableGroup().verticalScroll(rememberScrollState())) {
                LanguageChoice(stringResource(R.string.appearance_system), selected = chosen == null) {
                    dismiss()
                    AppLanguage.choose(null)
                }
                tags.forEach { tag ->
                    val locale = java.util.Locale.forLanguageTag(tag)
                    LanguageChoice(AppLanguage.name(locale), selected = chosen?.let { AppLanguage.sameLanguage(java.util.Locale.forLanguageTag(it), locale) } == true) {
                        dismiss()
                        AppLanguage.choose(tag)
                    }
                }
            }
        },
        confirmButton = {},
        dismissButton = { TextButton(onClick = dismiss) { Text(stringResource(R.string.common_cancel)) } },
    )
}

@Composable
private fun LanguageChoice(name: String, selected: Boolean, onClick: () -> Unit) {
    Row(
        Modifier.fillMaxWidth().selectable(selected = selected, role = Role.RadioButton, onClick = onClick).padding(vertical = 4.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        RadioButton(selected = selected, onClick = null, modifier = Modifier.padding(end = 12.dp))
        Text(name, style = MaterialTheme.typography.bodyLarge)
    }
}
