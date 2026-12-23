package familyhub.app.ui.family

import androidx.annotation.DrawableRes
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.ListItem
import androidx.compose.material3.ListItemDefaults
import androidx.compose.material3.MaterialTheme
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
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.unit.dp
import familyhub.app.R
import familyhub.app.model.ActiveHub
import familyhub.app.model.FamilyModel
import familyhub.app.model.PasskeysModel
import familyhub.app.theme.FamilyHubTheme
import familyhub.app.ui.AdaptiveListItem
import familyhub.app.ui.AppFormat
import familyhub.app.ui.BarTitle
import familyhub.app.ui.failure
import familyhub.app.ui.HapticOnce
import familyhub.app.ui.DialogText
import familyhub.app.ui.success
import familyhub.app.ui.warning
import familyhub.hubkit.icons.TileColor
import familyhub.hubkit.models.DeviceLink
import familyhub.hubkit.models.Passkey
import java.time.Instant
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch

/** The key under which F5's model, shared with F6, survives a rotation ([ActiveHub.kept]). */
const val PASSKEYS_PAGE_KEY = "passkeys"

/** F5's model, kept while the page and F6 over it are open. */
fun passkeysModel(hub: ActiveHub): PasskeysModel = hub.kept(PASSKEYS_PAGE_KEY) { PasskeysModel(hub) }

/** What glyph a passkey's row has. */
enum class PasskeyGlyph(@DrawableRes val icon: Int) {
    Key(R.drawable.ic_key),
    Phone(R.drawable.ic_phone),
}

/**
 * The row's glyph (`PasskeysView.symbol` of `fh:ios/FamilyHub/UI/Family/PasskeysView.swift`, family-hub v1.11.0). A
 * passkey that only claims to be the app's (its authenticator reported the app's id) is a hint, not proof: it gets the
 * generic key, never the app's own icon. Otherwise the name says what device it is: a phone or a tablet (the
 * fingerprint and face glyphs of iOS have no Android counterpart; a computer gets the key).
 */
fun passkeyGlyph(passkey: Passkey): PasskeyGlyph {
    if (passkey.app != null) return PasskeyGlyph.Key
    val name = passkey.name.lowercase()
    return if (PHONE_WORDS.any { name.contains(it) }) PasskeyGlyph.Phone else PasskeyGlyph.Key
}

private val PHONE_WORDS = listOf("iphone", "ipad", "android", "pixel", "galaxy", "phone", "tablet")

/**
 * F5 «Passkeys»: the person's passkeys, «Add a passkey», «Connect a device» and the device links that wait
 * (`PasskeysView` of `fh:ios/FamilyHub/UI/Family/PasskeysView.swift`, family-hub v1.11.0). The model is read when the page
 * opens, on a pull, and when the hub answers again.
 *
 * @param openPasskey F6 for the passkey.
 * @param openDeviceLink F7.
 */
@Composable
fun PasskeysScreen(
    hub: ActiveHub,
    family: FamilyModel,
    openPasskey: (Passkey) -> Unit,
    openDeviceLink: () -> Unit,
    back: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val model = remember(hub) { passkeysModel(hub) }
    LaunchedEffect(model, hub.refreshEpoch) { model.load() }
    PageBack(back)
    PasskeysContent(hub, family, model, openPasskey, openDeviceLink, back, modifier)
}

/** F5 drawn from [model]; a test or a preview holds the model in the state it wants. */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun PasskeysContent(
    hub: ActiveHub,
    family: FamilyModel,
    model: PasskeysModel,
    openPasskey: (Passkey) -> Unit,
    openDeviceLink: () -> Unit,
    back: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val scope = rememberCoroutineScope()
    val snackbar = remember { SnackbarHostState() }
    val haptic = LocalHapticFeedback.current
    var pulling by remember { mutableStateOf(false) }
    val now by produceState(Instant.now()) {
        while (true) {
            delay(CLOCK_TICK_MS)
            value = Instant.now()
        }
    }
    val locale = LocalConfiguration.current.locales[0]
    val flash = model.flash
    val flashText = flash?.let { stringResource(it.text) }
    LaunchedEffect(flash) {
        if (flash != null && flashText != null) {
            model.consumeFlash(flash)
            // A key or a link taken away is a warning, the rest a success.
            when (flash) {
                PasskeysModel.Flash.Added, PasskeysModel.Flash.Saved -> haptic.success()
                PasskeysModel.Flash.Removed, PasskeysModel.Flash.LinkRevoked -> haptic.warning()
            }
            // The count on F1 follows a key that came or went.
            if (flash == PasskeysModel.Flash.Added || flash == PasskeysModel.Flash.Removed) family.invalidate()
            // Not in this effect: consuming the flash changes its key, which would cancel the snackbar at once.
            scope.launch { snackbar.showSnackbar(flashText) }
        }
    }
    Scaffold(
        modifier = modifier,
        topBar = {
            TopAppBar(
                title = { BarTitle(stringResource(R.string.passkeys_title)) },
                navigationIcon = {
                    IconButton(onClick = back) {
                        Icon(painterResource(R.drawable.ic_back), contentDescription = stringResource(R.string.ios_back))
                    }
                },
            )
        },
        snackbarHost = { SnackbarHost(snackbar) },
    ) { padding ->
        PullToRefreshBox(
            isRefreshing = pulling,
            onRefresh = {
                pulling = true
                scope.launch {
                    try {
                        model.load()
                    } finally {
                        pulling = false
                    }
                }
            },
            modifier = Modifier.padding(padding).fillMaxSize(),
        ) {
            Column(Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(bottom = 16.dp)) {
                hub.livePendingRecovery(now)?.let { pending ->
                    Section { PendingRecoveryBanner(pending, locale) }
                }
                PasskeyLists(
                    model, now, locale, openPasskey, openDeviceLink,
                    revoke = { link ->
                        scope.launch {
                            if (model.revoke(link)) model.say(PasskeysModel.Flash.LinkRevoked)
                        }
                    },
                    retry = { scope.launch { model.load() } },
                )
            }
        }
    }
    model.error?.let { ErrorDialog(it, dismiss = model::clearError) }
    model.message?.let { message ->
        HapticOnce(message) { failure() }
        AlertDialog(
            onDismissRequest = model::clearMessage,
            title = { Text(stringResource(R.string.error_title)) },
            text = { DialogText(stringResource(message)) },
            confirmButton = { TextButton(onClick = model::clearMessage) { Text(stringResource(R.string.common_ok)) } },
        )
    }
}

@Composable
private fun PasskeyLists(
    model: PasskeysModel,
    now: Instant,
    locale: java.util.Locale,
    openPasskey: (Passkey) -> Unit,
    openDeviceLink: () -> Unit,
    revoke: (DeviceLink) -> Unit,
    retry: () -> Unit,
) {
    val passkeys = model.passkeys
    val loadError = model.loadError
    when {
        passkeys != null -> {
            Section(footer = stringResource(R.string.passkeys_footer)) {
                passkeys.forEach { passkey ->
                    TwoLineRow(
                        title = passkey.name,
                        subtitle = passkeySubtitle(passkey, now, locale),
                        leading = { IconTile(passkeyGlyph(passkey).icon, TileColor.Gray.color()) },
                        chevron = true,
                        onClick = { openPasskey(passkey) },
                    )
                }
            }
            Section(footer = if (model.offersDeviceLinks) stringResource(R.string.device_link_footer) else null) {
                AddRow(adding = model.adding) { model.submitAdd() }
                if (model.offersDeviceLinks) {
                    ListItem(
                        headlineContent = { Text(stringResource(R.string.device_link_title), color = MaterialTheme.colorScheme.primary) },
                        modifier = Modifier.clickable(role = Role.Button, onClick = openDeviceLink),
                        leadingContent = { IconTile(R.drawable.ic_qr_scan, TileColor.Blue.color()) },
                        colors = ListItemDefaults.colors(containerColor = Color.Transparent),
                    )
                }
            }
            val links = model.deviceLinks.filter { it.expiresAt.isAfter(now) }
            if (model.offersDeviceLinks && links.isNotEmpty()) {
                Section(
                    header = stringResource(R.string.device_link_pending),
                    footer = stringResource(R.string.device_link_pending_footer),
                ) {
                    links.forEach { link -> DeviceLinkRow(link, now, locale, revoke = { revoke(link) }) }
                }
            }
        }
        loadError != null -> Section { CompactError(loadError, retry) }
        else -> Section { PlaceholderRows() }
    }
}

@Composable
private fun AddRow(adding: Boolean, add: () -> Unit) {
    ListItem(
        headlineContent = { Text(stringResource(R.string.passkeys_add), color = MaterialTheme.colorScheme.primary) },
        modifier = Modifier.clickableUnless(adding, add),
        leadingContent = {
            if (adding) {
                CircularProgressIndicator(Modifier.padding(4.dp), strokeWidth = 2.dp)
            } else {
                IconTile(R.drawable.ic_add, TileColor.Green.color())
            }
        },
        colors = ListItemDefaults.colors(containerColor = Color.Transparent),
    )
}

/** «Created 3 Dec · used 5 minutes ago», with the app's name before it when it is not the key's own name. */
@Composable
private fun passkeySubtitle(passkey: Passkey, now: Instant, locale: java.util.Locale): String {
    val created = AppFormat.day(passkey.createdAt, locale)
    val meta = passkey.lastUsedAt?.let {
        stringResource(R.string.passkeys_meta, created, AppFormat.relative(it, now, locale))
    } ?: stringResource(R.string.passkeys_meta_new, created)
    return AppFormat.join(passkey.app?.takeIf { it != passkey.name }, meta)
}

/** A device link that waits: when it ends, and «Revoke». */
@Composable
private fun DeviceLinkRow(link: DeviceLink, now: Instant, locale: java.util.Locale, revoke: () -> Unit) {
    val ends = AppFormat.relative(link.expiresAt, now, locale)
    val label = stringResource(R.string.device_link_revoke_label, ends)
    AdaptiveListItem(
        headlineContent = { Text(stringResource(R.string.device_link_row)) },
        supportingContent = { Text(stringResource(R.string.device_link_until, ends)) },
        leadingContent = { IconTile(R.drawable.ic_link, TileColor.Gray.color()) },
        trailingContent = {
            TextButton(onClick = revoke, modifier = Modifier.semanticsLabel(label)) {
                Text(stringResource(R.string.account_invite_revoke), color = FamilyHubTheme.colors.dangerText)
            }
        },
    )
}

private const val CLOCK_TICK_MS = 30_000L
