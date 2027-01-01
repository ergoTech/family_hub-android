package familyhub.app.ui

import android.Manifest
import android.os.Build
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.annotation.DrawableRes
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawingPadding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Snackbar
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import familyhub.app.R
import familyhub.app.model.ActiveHub
import familyhub.app.model.AppDialog
import familyhub.app.model.AppModel
import familyhub.app.model.HubProblem
import familyhub.app.model.HubState
import familyhub.app.ui.family.LocalBackOverPages
import familyhub.app.ui.family.LocalPagesInFront
import familyhub.app.ui.family.RecoveryNoticeSheet
import familyhub.app.ui.hubs.RemoveHubDialog
import familyhub.app.ui.live.LiveViewer
import familyhub.app.ui.onboarding.CameraXQrCamera
import familyhub.app.ui.onboarding.HubAddressLine
import familyhub.app.ui.onboarding.OnboardingStack
import familyhub.app.ui.onboarding.OtherHubButton
import familyhub.app.ui.onboarding.QrCamera
import familyhub.app.ui.onboarding.RemoveHubButton
import familyhub.app.ui.onboarding.SignInView
import familyhub.app.ui.onboarding.openInBrowser
import familyhub.app.ui.services.CodeClipboard
import familyhub.app.ui.shell.Shell
import familyhub.app.ui.tabs.LocalQrCamera
import familyhub.app.ui.tabs.OpenDialog

/**
 * The app's root (`fh:ios/FamilyHub/App/RootView.swift`): the onboarding when the app has no hub, else the active
 * hub by its state, with a link's step over it when one arrived.
 *
 * @param camera where O2's codes come from; tests put a source of strings in place of the device's camera.
 */
@Composable
fun AppRoot(model: AppModel, camera: QrCamera = CameraXQrCamera) {
    val demo = model.demo
    if (demo == null) {
        CompositionLocalProvider(LocalNetworkMonitor provides model.env.network, LocalQrCamera provides camera) {
            AppRootContent(model, camera)
        }
    } else {
        // The demo's model in place of the app's screens: nothing of the app's own is under them.
        key(demo) {
            CompositionLocalProvider(
                LocalNetworkMonitor provides demo.env.network,
                LocalDemo provides demo,
                LocalQrCamera provides camera,
            ) {
                DemoFrame(demo) { AppRootContent(demo, camera) }
            }
        }
    }
}

@Composable
private fun AppRootContent(model: AppModel, camera: QrCamera) {
    val hub = model.active
    if (hub == null) {
        // A new welcome after the farewell starts from scratch.
        key(model.rootOnboarding) { OnboardingStack(model, model.rootOnboarding, camera) }
    } else {
        Box(Modifier.fillMaxSize()) {
            // Another hub starts from scratch: nothing of the last one's screens stays.
            val live = model.live
            CompositionLocalProvider(
                LocalBackOverPages provides if (live == null) null else model::backFromLive,
                LocalPagesInFront provides (live == null && model.overlay == null),
            ) {
                key(hub.saved.origin) { ActiveHubView(model, hub, camera) }
            }
            // A module's live screen, over the tabs: they stay as they were under it.
            live?.let { viewer -> key(viewer) { LiveViewer(viewer, hub, back = model::backFromLive, close = { model.closeLive() }) } }
            model.overlay?.let { overlay ->
                // A new onboarding starts from scratch too, and covers the tabs.
                key(overlay) {
                    Surface(Modifier.fillMaxSize()) { OnboardingStack(model, overlay, camera) }
                }
            }
        }
    }
    if (model.env.notifications != null) NotificationsQuestion(model)
    // F13: over everything, the dialogs included in its own back handling.
    if (model.showsFarewell) FarewellScreen(person = model.farewellIsPerson, close = model::closeFarewell)
    model.notice?.let { RecoveryNoticeSheet(it) }
    model.dialog?.let { ModelDialog(model, it) }
    NotificationLinks(model)
    CodeClipboard.Cleaner()
}

/** A tapped notification's link: the browser at once, or the question that shows its host first, as a tab's links do. */
@Composable
private fun NotificationLinks(model: AppModel) {
    val context = LocalContext.current
    val url = model.opensLink
    LaunchedEffect(url) {
        if (url == null) return@LaunchedEffect
        model.consumeOpensLink(url)
        openInBrowser(context, url)
    }
    model.linking?.let { link ->
        OpenDialog(
            stringResource(R.string.ios_tabs_link_title), stringResource(R.string.ios_tabs_link_message, link.host),
            dismiss = { model.linking = null }, open = { openInBrowser(context, link.url) },
        )
    }
}

/**
 * Whether the app may show notifications, once ([AppModel.asksNotifications]): the app's screen says what they are for
 * ([PushPermissionScreen], `PushPermissionView` on iOS), and «Allow» brings the system's question. Always here, as the
 * answer comes back to whoever asked, also after a rotation.
 */
@Composable
private fun NotificationsQuestion(model: AppModel) {
    val question = rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) { model.notificationsAsked() }
    // Android 12 and older has no such question, and [NotificationPermission.canAsk] is false there.
    if (!model.asksNotifications || Build.VERSION.SDK_INT < Build.VERSION_CODES.TIRAMISU) return
    PushPermissionScreen(
        allow = {
            model.notificationsAsking()
            question.launch(Manifest.permission.POST_NOTIFICATIONS)
        },
        notNow = model::notificationsAsked,
    )
}

/** The model's dialog (`Presenter` on iOS): an alert with OK, or a choice with Cancel. */
@Composable
private fun ModelDialog(model: AppModel, dialog: AppDialog) {
    when (dialog) {
        is AppDialog.Alert -> {
            HapticOnce(dialog) { failure() }
            AlertDialog(
                onDismissRequest = { model.dismiss(dialog) },
                title = { Text(stringResource(dialog.title)) },
                text = { DialogText(stringResource(dialog.message)) },
                confirmButton = { TextButton(onClick = { model.dismiss(dialog) }) { Text(stringResource(R.string.common_ok)) } },
            )
        }
        is AppDialog.Choice -> AlertDialog(
            onDismissRequest = { model.dismiss(dialog) },
            title = { Text(stringResource(dialog.title)) },
            text = {
                Column(Modifier.verticalScroll(rememberScrollState())) {
                    dialog.options.forEachIndexed { index, option ->
                        TextButton(onClick = { dialog.choose(index) }, modifier = Modifier.fillMaxWidth()) { Text(option) }
                    }
                }
            },
            confirmButton = {},
            dismissButton = {
                TextButton(onClick = { model.dismiss(dialog) }) { Text(stringResource(R.string.common_cancel)) }
            },
        )
    }
}

/** The active hub by its state (`ActiveHubView`). */
@Composable
private fun ActiveHubView(model: AppModel, hub: ActiveHub, camera: QrCamera) {
    // The tabs, and S1 with them, do not show: the way to the other saved hubs, when there are any; else the way to
    // remove this one, which leads to O1 (Android only: iOS leaves the person there).
    val alone = model.otherHubs(hub.saved.origin).isEmpty()
    val otherHub: (() -> Unit)? = if (alone) null else ({ model.chooseOtherHub() })
    var removing by rememberSaveable(hub.saved.origin) { mutableStateOf(false) }
    val removeHub: (() -> Unit)? = if (alone) ({ removing = true }) else null
    if (removing) {
        RemoveHubDialog(
            origin = hub.saved.origin,
            remove = {
                removing = false
                model.remove(hub.saved)
            },
            cancel = { removing = false },
        )
    }
    when (val state = hub.state) {
        // A moment before the first read: the background only, no spinner.
        HubState.Starting -> Box(Modifier.fillMaxSize())
        HubState.Connecting -> Connecting(hub.saved.origin)
        is HubState.Problem ->
            Problem(state.problem, hub.saved.origin, retry = { model.retry() }, otherHub = otherHub, removeHub = removeHub)
        // G5: the hub's sign-in (O7).
        is HubState.SignedOut -> Box(Modifier.fillMaxSize()) {
            val flow = remember(hub) { model.signInFlow(hub) }
            LaunchedEffect(flow) { flow.start() }
            SignInView(flow, otherHub, removeHub)
            // The session ended and signing in again did not happen (iOS's toast `session.expired`).
            if (state.expired) Expired(Modifier.align(Alignment.TopCenter))
        }
        HubState.Ready -> Shell(model, hub, camera)
    }
}

/** Over the sign-in: the session ended. Material's snackbar where iOS shows a capsule toast. */
@Composable
private fun Expired(modifier: Modifier) {
    Snackbar(modifier.safeDrawingPadding().padding(16.dp)) { Text(stringResource(R.string.session_expired)) }
}

@Composable
private fun Connecting(origin: String) {
    Column(
        modifier = Modifier.fillMaxSize().safeDrawingPadding().padding(24.dp),
        verticalArrangement = Arrangement.spacedBy(16.dp, Alignment.CenterVertically),
        horizontalAlignment = Alignment.CenterHorizontally,
    ) {
        CircularProgressIndicator()
        HubAddressLine(origin)
    }
}

/**
 * A hub that cannot be used. The offline one has its words; the others get theirs with the link flow's problems
 * (`HubProblemView`).
 */
@Composable
private fun Problem(
    problem: HubProblem,
    origin: String,
    retry: () -> Unit,
    otherHub: (() -> Unit)?,
    removeHub: (() -> Unit)?,
) {
    // Scrolls: in landscape on a small phone the button would fall off the screen.
    Column(
        modifier = Modifier.fillMaxSize().safeDrawingPadding().verticalScroll(rememberScrollState()).padding(24.dp),
        verticalArrangement = Arrangement.spacedBy(16.dp, Alignment.CenterVertically),
        horizontalAlignment = Alignment.CenterHorizontally,
    ) {
        if (problem == HubProblem.Unreachable) {
            Text(
                stringResource(R.string.offline_title),
                style = MaterialTheme.typography.titleLarge,
                textAlign = TextAlign.Center,
            )
            Text(stringResource(R.string.offline_text), textAlign = TextAlign.Center)
        } else {
            Text(stringResource(R.string.ios_placeholder_text), textAlign = TextAlign.Center)
        }
        HubAddressLine(origin)
        Button(onClick = retry) { Text(stringResource(R.string.offline_retry)) }
        if (otherHub != null) OtherHubButton(otherHub)
        if (removeHub != null) RemoveHubButton(removeHub)
    }
}

/** A screen that is not built yet (`TabPlaceholder`): an icon and one sentence. */
@Composable
fun Placeholder(text: String, modifier: Modifier = Modifier, @DrawableRes icon: Int? = null) {
    Column(
        modifier = modifier.fillMaxSize().safeDrawingPadding().padding(24.dp),
        verticalArrangement = Arrangement.spacedBy(16.dp, Alignment.CenterVertically),
        horizontalAlignment = Alignment.CenterHorizontally,
    ) {
        if (icon != null) {
            Icon(
                painterResource(icon),
                contentDescription = null,
                modifier = Modifier.size(48.dp),
                tint = MaterialTheme.colorScheme.onSurfaceVariant,
            )
        }
        Text(
            text,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
            textAlign = TextAlign.Center,
        )
    }
}
