package familyhub.app.ui.tunnel

import android.content.ActivityNotFoundException
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalResources
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.unit.dp
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.lifecycle.repeatOnLifecycle
import familyhub.app.R
import familyhub.app.model.ActiveHub
import familyhub.app.model.TunnelFile
import familyhub.app.model.TunnelModel
import familyhub.app.model.TunnelQuestion
import familyhub.app.model.TunnelWords
import familyhub.app.theme.FamilyHubTheme
import familyhub.app.ui.AdaptiveListItem
import familyhub.app.ui.DialogText
import familyhub.app.ui.family.AppLanguage
import familyhub.app.ui.family.Chevron
import familyhub.app.ui.family.ErrorDialog
import familyhub.app.ui.family.IconTile
import familyhub.app.ui.family.color
import familyhub.app.ui.onboarding.QrCamera
import familyhub.hubkit.icons.TileColor
import familyhub.hubkit.models.TunnelScope
import familyhub.hubkit.tabs.TabTone
import java.time.Instant
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch

// What the tunnel's entry rows and pages share (`TunnelPage.swift` and `TunnelSheets.swift` of `fh:ios/FamilyHub/UI/Tunnel/`,
// family-hub v1.23.0).

/** The card's words in the language the screen is drawn in. */
@Composable
internal fun rememberTunnelWords(): TunnelWords {
    val context = LocalContext.current
    val resources = LocalResources.current
    val locales = LocalConfiguration.current.locales
    return remember(resources, locales) { TunnelWords(resources, AppLanguage.resolve(AppLanguage.tags(context), locales)) }
}

/** The page's clock: «20 s ago» grows while the page is open. */
@Composable
internal fun rememberTunnelNow(): Instant {
    val now by produceState(Instant.now()) {
        while (true) {
            delay(CLOCK_TICK_MS)
            value = Instant.now()
        }
    }
    return now
}

private const val CLOCK_TICK_MS = 10_000L

/** A status' shape colour: working green, down orange, an error red, waiting grey. */
@Composable
internal fun TabTone.shapeColor(): Color = when (this) {
    TabTone.Success -> TileColor.Green.color()
    TabTone.Warning -> TileColor.Orange.color()
    TabTone.Danger -> FamilyHubTheme.colors.danger
    TabTone.Neutral, TabTone.Accent -> TileColor.Gray.color()
}

/**
 * The row that leads to a tunnel's page: «Family internet» on the Family tab, «Hub tunnel» in Admin → System. Drawn only
 * once the hub answered for this person's tunnel: a hub that has none, or that refuses them, has no row.
 */
@Composable
internal fun TunnelEntryRow(model: TunnelModel, open: () -> Unit, modifier: Modifier = Modifier) {
    val state = model.state ?: return
    val entry = rememberTunnelWords().entry(state)
    AdaptiveListItem(
        headlineContent = { Text(stringResource(model.scope.title)) },
        modifier = modifier.testTag("tunnel.entry.${model.scope.wire}").clickable(role = Role.Button, onClick = open),
        leadingContent = { IconTile(R.drawable.ic_router, TileColor.Pink.color()) },
        trailingContent = {
            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                // The words say it too: the dot is not for the screen reader.
                entry.tone?.let { Box(Modifier.size(8.dp).background(it.shapeColor(), CircleShape)) }
                Text(entry.text, style = MaterialTheme.typography.bodyLarge, color = MaterialTheme.colorScheme.onSurfaceVariant)
                Chevron()
            }
        },
    )
}

internal val TunnelScope.title: Int
    get() = when (this) {
        TunnelScope.Family -> R.string.tunnel_family_title
        TunnelScope.Hub -> R.string.tunnel_hub_title
    }

/** The reads of a page of the tunnel: at once, when the hub answers again, and on a timer while it is on the front. */
@Composable
internal fun TunnelReads(hub: ActiveHub, model: TunnelModel) {
    LaunchedEffect(model, hub.refreshEpoch) { model.load() }
    val lifecycle = LocalLifecycleOwner.current.lifecycle
    LaunchedEffect(model, lifecycle) { lifecycle.repeatOnLifecycle(Lifecycle.State.STARTED) { model.poll() } }
}

/** What a write said: the hub's error, the card's own message, or a short word at the bottom of the page. */
@Composable
internal fun TunnelMessages(model: TunnelModel, snackbar: SnackbarHostState) {
    val scope = rememberCoroutineScope()
    val flash = model.flash
    val flashText = flash?.let { stringResource(it) }
    LaunchedEffect(flash) {
        if (flashText != null) {
            model.consumeFlash()
            // Not in this effect: consuming the flash changes its key, which would cancel the snackbar at once.
            scope.launch { snackbar.showSnackbar(flashText) }
        }
    }
    model.error?.let { ErrorDialog(it, dismiss = model::dismissError) }
    model.notice?.let { notice ->
        AlertDialog(
            onDismissRequest = model::dismissNotice,
            text = { DialogText(stringResource(notice)) },
            confirmButton = { TextButton(onClick = model::dismissNotice) { Text(stringResource(R.string.common_ok)) } },
        )
    }
}

/** «End N sessions?» before a change that moves their traffic. */
@Composable
internal fun EndSessionsDialog(question: TunnelQuestion, confirm: () -> Unit, cancel: () -> Unit) =
    TunnelQuestionDialog(question, stringResource(R.string.tunnel_confirm_end_button), confirm, cancel)

/** The sessions a question was about ended while it was open: it goes, and nothing is changed without a new tap. */
@Composable
internal fun NothingToEnd(close: () -> Unit) = LaunchedEffect(Unit) { close() }

/** A question whose [action] takes something away. */
@Composable
internal fun TunnelQuestionDialog(question: TunnelQuestion, action: String, confirm: () -> Unit, cancel: () -> Unit) {
    AlertDialog(
        onDismissRequest = cancel,
        title = { Text(question.title) },
        text = if (question.text.isEmpty()) null else { { DialogText(question.text) } },
        confirmButton = {
            TextButton(
                onClick = confirm,
                modifier = Modifier.testTag("tunnel.confirm"),
                colors = ButtonDefaults.textButtonColors(contentColor = MaterialTheme.colorScheme.error),
            ) { Text(action) }
        },
        dismissButton = { TextButton(onClick = cancel) { Text(stringResource(R.string.common_cancel)) } },
    )
}

// The upload

/** The two ways to a profile: [chooseFile] opens the system's picker, [scan] the scanner (null: no camera here). */
internal class TunnelUpload(val chooseFile: () -> Unit, val scan: (() -> Unit)?)

/**
 * The system's document picker, which needs no permission: the app reads the one document the person picked, once, and
 * keeps neither its address nor its text. [chosen] is called when there is one to read.
 */
@Composable
internal fun rememberTunnelUpload(model: TunnelModel, camera: QrCamera, openScan: () -> Unit, chosen: () -> Unit = {}): TunnelUpload {
    val context = LocalContext.current
    val picker = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { uri ->
        if (uri != null) {
            val resolver = context.applicationContext.contentResolver
            model.uploadFile { TunnelFile.read(resolver, uri) }
            chosen()
        }
    }
    val hasCamera = remember(camera, context) { camera.isAvailable(context) }
    return TunnelUpload(
        chooseFile = {
            try {
                picker.launch(TunnelFile.TYPES)
            } catch (_: ActivityNotFoundException) {
                // A device whose system picker was taken out.
                model.uploadFile { TunnelFile.Unreadable }
            }
        },
        scan = openScan.takeIf { hasCamera },
    )
}

/** «Choose a file» · «Scan code» (only with a camera). */
@Composable
internal fun TunnelUploadMenu(expanded: Boolean, dismiss: () -> Unit, upload: TunnelUpload) {
    DropdownMenu(expanded = expanded, onDismissRequest = dismiss) {
        DropdownMenuItem(
            text = { Text(stringResource(R.string.tunnel_upload_file)) },
            leadingIcon = { Icon(painterResource(R.drawable.ic_lucide_file_text), contentDescription = null) },
            modifier = Modifier.testTag("tunnel.upload.file"),
            onClick = {
                dismiss()
                upload.chooseFile()
            },
        )
        upload.scan?.let { scan ->
            DropdownMenuItem(
                text = { Text(stringResource(R.string.tunnel_upload_scan)) },
                leadingIcon = { Icon(painterResource(R.drawable.ic_qr_scan), contentDescription = null) },
                modifier = Modifier.testTag("tunnel.upload.scan"),
                onClick = {
                    dismiss()
                    scan()
                },
            )
        }
    }
}
