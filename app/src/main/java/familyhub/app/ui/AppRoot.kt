package familyhub.app.ui

import androidx.annotation.DrawableRes
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawingPadding
import androidx.compose.foundation.layout.size
import androidx.compose.material3.Button
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.key
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import familyhub.app.R
import familyhub.app.model.ActiveHub
import familyhub.app.model.AppModel
import familyhub.app.model.HubProblem
import familyhub.app.model.HubState
import familyhub.app.ui.onboarding.CameraXQrCamera
import familyhub.app.ui.onboarding.HubAddressLine
import familyhub.app.ui.onboarding.OnboardingStack
import familyhub.app.ui.onboarding.QrCamera
import familyhub.app.ui.onboarding.SignInView
import familyhub.app.ui.shell.Shell

/**
 * The app's root (`fh:ios/FamilyHub/App/RootView.swift`): the onboarding when the app has no hub, else the active
 * hub by its state, with a link's step over it when one arrived.
 *
 * @param camera where O2's codes come from; tests put a source of strings in place of the device's camera.
 */
@Composable
fun AppRoot(model: AppModel, camera: QrCamera = CameraXQrCamera) {
    val hub = model.active
    if (hub == null) {
        OnboardingStack(model, model.rootOnboarding, camera)
    } else {
        Box(Modifier.fillMaxSize()) {
            // Another hub starts from scratch: nothing of the last one's screens stays.
            key(hub.saved.origin) { ActiveHubView(model, hub) }
            model.overlay?.let { overlay ->
                // A new onboarding starts from scratch too, and covers the tabs.
                key(overlay) {
                    Surface(Modifier.fillMaxSize()) { OnboardingStack(model, overlay, camera) }
                }
            }
        }
    }
}

/** The active hub by its state (`ActiveHubView`). */
@Composable
private fun ActiveHubView(model: AppModel, hub: ActiveHub) {
    when (val state = hub.state) {
        // A moment before the first read: the background only, no spinner.
        HubState.Starting -> Box(Modifier.fillMaxSize())
        HubState.Connecting -> Connecting(hub.saved.origin)
        is HubState.Problem -> Problem(state.problem, hub.saved.origin, retry = { model.retry() })
        // G5: the hub's sign-in (O7).
        is HubState.SignedOut -> {
            val flow = remember(hub) { model.signInFlow(hub) }
            LaunchedEffect(flow) { flow.start() }
            SignInView(flow)
        }
        HubState.Ready -> Shell(model, hub)
    }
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
private fun Problem(problem: HubProblem, origin: String, retry: () -> Unit) {
    Column(
        modifier = Modifier.fillMaxSize().safeDrawingPadding().padding(24.dp),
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
