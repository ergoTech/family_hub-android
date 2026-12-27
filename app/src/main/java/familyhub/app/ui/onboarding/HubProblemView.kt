package familyhub.app.ui.onboarding

import androidx.annotation.DrawableRes
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawingPadding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.lifecycle.compose.LocalLifecycleOwner
import familyhub.app.R
import familyhub.app.model.LinkProblem
import familyhub.app.model.RetrySchedule
import familyhub.app.theme.FamilyHubTheme
import familyhub.app.ui.LocalNetworkMonitor
import familyhub.hubkit.client.HubErrorCode
import familyhub.hubkit.discovery.DiscoveryVerdict
import familyhub.hubkit.models.InviteKind
import kotlinx.coroutines.delay

/**
 * Why a link or a hub cannot go on, full screen (O3's states, G3, G4, G4b, G4c): `HubProblemView` of
 * `fh:ios/FamilyHub/UI/Onboarding/LinkFlowView.swift:248-398` (family-hub v1.11.0, app connect's from `8b0179f`).
 *
 * The "hub offline" screen also tries again by itself, 2, 5 and 10 s after it appeared, then every 30 s
 * ([RetrySchedule], which the connection banner's loop uses too: [familyhub.app.model.HubConnection]). The network's
 * return and the app's return to the front start it over with an immediate try.
 *
 * @param retry tries again; null hides «Retry».
 * @param retryEnabled false while a `429`'s wait lasts.
 * @param close drops the screen; null hides «Close».
 * @param otherHub picks another saved hub; null hides «Another hub».
 * @param removeHub asks to remove the hub from this device; null hides «Remove this hub».
 */
@Composable
fun HubProblemView(
    problem: LinkProblem,
    origin: String,
    retry: (() -> Unit)?,
    retryEnabled: Boolean = true,
    close: (() -> Unit)? = null,
    otherHub: (() -> Unit)? = null,
    removeHub: (() -> Unit)? = null,
) {
    val context = LocalContext.current
    val tryAgain by rememberUpdatedState(retry)
    // Keyed on being offline, not on the problem: each failed quiet retry brings a new `Offline`, and the schedule
    // must go on (2, 5, 10, then every 30 seconds) instead of starting over. [restarts] starts it over on purpose.
    val offline = problem is LinkProblem.Offline
    val dead = problem is LinkProblem.Verdict
    var restarts by remember { mutableIntStateOf(0) }
    var retryAtOnce by remember { mutableStateOf(false) }
    LaunchedEffect(offline, restarts) {
        if (!offline) return@LaunchedEffect
        var attempt = 0
        var waits = !retryAtOnce
        retryAtOnce = false
        while (true) {
            if (waits) {
                delay(RetrySchedule.delay(attempt))
                attempt += 1
            }
            waits = true
            tryAgain?.invoke() ?: return@LaunchedEffect
        }
    }
    // The network's return and the app's return to the front: try at once, then go on with the schedule
    // (`LinkFlowView.swift:286-297`). A hub that was too old may have been updated while the app was away (IA §8.2).
    val restartAtOnce by rememberUpdatedState {
        if (offline) {
            retryAtOnce = true
            restarts += 1
        }
    }
    val cameBackToFront by rememberUpdatedState {
        if (offline) restartAtOnce() else if (dead) tryAgain?.invoke()
    }
    val online = LocalNetworkMonitor.current?.isOnline ?: true
    var wasOnline by remember { mutableStateOf(online) }
    LaunchedEffect(online) {
        if (online && !wasOnline) restartAtOnce()
        wasOnline = online
    }
    val lifecycle = LocalLifecycleOwner.current.lifecycle
    DisposableEffect(lifecycle) {
        var stopped = false
        val observer = LifecycleEventObserver { _, event ->
            if (event == Lifecycle.Event.ON_STOP) {
                stopped = true
            } else if (event == Lifecycle.Event.ON_START && stopped) {
                stopped = false
                cameBackToFront()
            }
        }
        lifecycle.addObserver(observer)
        onDispose { lifecycle.removeObserver(observer) }
    }
    Column(
        Modifier.fillMaxSize().safeDrawingPadding().verticalScroll(rememberScrollState()).padding(24.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp, Alignment.CenterVertically),
        horizontalAlignment = Alignment.CenterHorizontally,
    ) {
        Icon(painterResource(symbol(problem)), contentDescription = null, modifier = Modifier.size(48.dp), tint = tint(problem))
        Text(
            title(problem),
            modifier = Modifier.semantics { heading() },
            style = MaterialTheme.typography.titleLarge,
            fontWeight = FontWeight.Bold,
            textAlign = TextAlign.Center,
        )
        Text(
            text(problem, origin),
            style = MaterialTheme.typography.bodyMedium,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
            textAlign = TextAlign.Center,
        )
        if (showsAddress(problem)) {
            Text(
                origin,
                style = MaterialTheme.typography.bodySmall,
                fontFamily = FontFamily.Monospace,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                textAlign = TextAlign.Center,
            )
        }
        Column(
            Modifier.widthIn(max = 320.dp).fillMaxWidth().padding(top = 8.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp),
            horizontalAlignment = Alignment.CenterHorizontally,
        ) {
            // G4c: the hub's website. G4b has no store button: the hub names an App Store page only (PLAN B4).
            if (problem is LinkProblem.Verdict && problem.verdict is DiscoveryVerdict.NotAllowed) {
                PrimaryButton(title = stringResource(R.string.ios_hub_open_web), onClick = { openInBrowser(context, origin) })
            }
            if (problem == LinkProblem.NoScreenLock) ScreenLockButton()
            if (retry != null) {
                PrimaryButton(title = stringResource(R.string.offline_retry), onClick = retry, enabled = retryEnabled)
            }
            if (otherHub != null) OtherHubButton(otherHub)
            if (removeHub != null) RemoveHubButton(removeHub)
            if (close != null) {
                OutlinedButton(onClick = close, modifier = Modifier.fillMaxWidth()) { Text(stringResource(R.string.common_close)) }
            }
        }
    }
}

/** The address under the text, unless the text names it. */
private fun showsAddress(problem: LinkProblem): Boolean = when (problem) {
    is LinkProblem.NotHub -> false
    is LinkProblem.Verdict -> problem.verdict !is DiscoveryVerdict.HubTooOld
    else -> true
}

@Composable
private fun title(problem: LinkProblem): String = stringResource(
    when (problem) {
        is LinkProblem.NotHub, LinkProblem.Mismatch -> R.string.ios_link_not_hub_title
        is LinkProblem.Offline -> if (problem.error.code == HubErrorCode.Offline) R.string.ios_offline_device_title else R.string.offline_title
        is LinkProblem.Verdict -> when (problem.verdict) {
            is DiscoveryVerdict.AppTooOld -> R.string.ios_app_too_old_title
            is DiscoveryVerdict.NotAllowed -> R.string.ios_hub_not_allowed_title
            else -> R.string.ios_hub_too_old_title
        }
        is LinkProblem.Dead -> R.string.onboarding_invalid
        is LinkProblem.RateLimited, is LinkProblem.Failed -> R.string.error_title
        LinkProblem.WebOnly -> R.string.ios_link_setup_title
        LinkProblem.StartAgain, LinkProblem.CannotAttest, LinkProblem.AttestFailed, LinkProblem.NoScreenLock ->
            R.string.ios_connect_failed_title
    },
)

@Composable
private fun text(problem: LinkProblem, origin: String): String = when (problem) {
    is LinkProblem.NotHub -> stringResource(R.string.ios_link_not_hub_text, problem.origin.string)
    LinkProblem.Mismatch -> stringResource(R.string.ios_link_mismatch)
    is LinkProblem.Offline -> stringResource(
        if (problem.error.code == HubErrorCode.Offline) R.string.error_offline else R.string.offline_text,
    )
    is LinkProblem.Verdict -> when (problem.verdict) {
        is DiscoveryVerdict.AppTooOld -> stringResource(R.string.ios_app_too_old_text)
        is DiscoveryVerdict.NotAllowed -> stringResource(R.string.ios_hub_not_allowed_text)
        // The version of the hub's own document; a hub without one (a 404) runs "an older Family Hub". iOS reads the
        // version only from a document that passed, so it never names it here.
        else -> problem.verdict.document?.version?.let { stringResource(R.string.ios_hub_too_old_text, origin, it) }
            ?: stringResource(R.string.ios_hub_too_old_text_unknown, origin)
    }
    is LinkProblem.Dead -> stringResource(
        when (problem.kind) {
            InviteKind.Device -> R.string.onboarding_invalid_device
            InviteKind.Recovery -> R.string.onboarding_invalid_recovery
            else -> R.string.onboarding_invalid_join
        },
    )
    is LinkProblem.RateLimited -> stringResource(R.string.error_rate_limited)
    LinkProblem.WebOnly -> stringResource(R.string.ios_link_setup_text)
    is LinkProblem.Failed -> errorText(problem.error.code)
    LinkProblem.StartAgain -> stringResource(R.string.ios_connect_start_again)
    LinkProblem.CannotAttest -> stringResource(R.string.android_connect_cannot_attest)
    LinkProblem.AttestFailed -> stringResource(R.string.android_connect_attest_failed)
    LinkProblem.NoScreenLock -> stringResource(R.string.android_no_screen_lock)
}

@DrawableRes
private fun symbol(problem: LinkProblem): Int = when (problem) {
    is LinkProblem.Offline -> if (problem.error.code == HubErrorCode.Offline) R.drawable.ic_wifi_off else R.drawable.ic_cloud_off
    is LinkProblem.Dead -> R.drawable.ic_link
    is LinkProblem.Verdict -> R.drawable.ic_clock
    LinkProblem.WebOnly -> R.drawable.ic_globe
    else -> R.drawable.ic_warning
}

@Composable
private fun tint(problem: LinkProblem): Color = when (problem) {
    is LinkProblem.Dead, is LinkProblem.RateLimited, is LinkProblem.Failed, is LinkProblem.NotHub, LinkProblem.Mismatch,
    LinkProblem.StartAgain, LinkProblem.CannotAttest, LinkProblem.AttestFailed, LinkProblem.NoScreenLock ->
        FamilyHubTheme.colors.warningText
    else -> MaterialTheme.colorScheme.onSurfaceVariant
}

/** The words of an error code (`L.error` of `CommonStrings.swift`). */
@Composable
fun errorText(code: HubErrorCode): String = stringResource(
    when (code) {
        HubErrorCode.AccessEnded -> R.string.error_access_ended
        HubErrorCode.Conflict -> R.string.error_conflict
        HubErrorCode.Forbidden -> R.string.error_forbidden
        HubErrorCode.Internal -> R.string.error_internal
        HubErrorCode.Invalid -> R.string.error_invalid
        HubErrorCode.LastOwner -> R.string.error_last_owner
        HubErrorCode.ModuleOff -> R.string.error_module_off
        HubErrorCode.NoSession -> R.string.error_no_session
        HubErrorCode.NotFound -> R.string.error_not_found
        HubErrorCode.RecoveryRefused -> R.string.error_recovery_refused
        HubErrorCode.RateLimited -> R.string.error_rate_limited
        HubErrorCode.StepUpRequired -> R.string.error_step_up_required
        HubErrorCode.Superadmin -> R.string.error_superadmin
        HubErrorCode.Upstream -> R.string.error_upstream
        HubErrorCode.Unreachable, HubErrorCode.Offline -> R.string.error_offline
        else -> R.string.error_generic
    },
)
