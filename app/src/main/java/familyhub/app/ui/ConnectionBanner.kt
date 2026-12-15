package familyhub.app.ui

import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.input.pointer.PointerEventPass
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.stateDescription
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import familyhub.app.R
import familyhub.app.model.HubConnection
import familyhub.app.model.NetworkMonitor
import familyhub.app.theme.FamilyHubTheme

/**
 * G2 and G3 over the tabs: the device has no network, or the hub does not answer
 * (`fh:ios/FamilyHub/UI/Common/ConnectionBanner.swift`, family-hub v1.11.0). It sits above the tab bar; the
 * device-offline banner has no button (the app reconnects by itself), the hub one offers «Retry». TalkBack reads it
 * when it appears (iOS posts an announcement).
 */
@Composable
fun ConnectionBanner(
    problem: HubConnection.Problem,
    isRetrying: Boolean,
    retry: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val deviceOffline = problem == HubConnection.Problem.DeviceOffline
    val hint = stringResource(if (deviceOffline) R.string.error_offline else R.string.offline_text)
    Surface(modifier.fillMaxWidth(), color = MaterialTheme.colorScheme.surfaceContainerHigh) {
        Row(
            Modifier
                .heightIn(min = 52.dp)
                .padding(horizontal = 16.dp)
                .semantics {
                    liveRegion = LiveRegionMode.Polite
                    stateDescription = hint
                },
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Icon(
                painterResource(if (deviceOffline) R.drawable.ic_wifi_off else R.drawable.ic_cloud_off),
                contentDescription = null,
                modifier = Modifier.size(24.dp),
                tint = FamilyHubTheme.colors.warningText,
            )
            Spacer(Modifier.width(10.dp))
            Text(
                stringResource(if (deviceOffline) R.string.ios_offline_device_title else R.string.offline_title),
                modifier = Modifier.weight(1f),
                style = MaterialTheme.typography.titleSmall,
                fontWeight = FontWeight.SemiBold,
                maxLines = 2,
                overflow = TextOverflow.Ellipsis,
            )
            if (!deviceOffline) {
                TextButton(onClick = retry, enabled = !isRetrying) {
                    if (isRetrying) {
                        CircularProgressIndicator(Modifier.size(16.dp), strokeWidth = 2.dp)
                        Spacer(Modifier.width(6.dp))
                    }
                    Text(stringResource(R.string.offline_retry))
                }
            }
        }
    }
}

/** The device's network, for screens that retry by themselves; null where none is provided ([AppRoot] provides it). */
val LocalNetworkMonitor = staticCompositionLocalOf<NetworkMonitor?> { null }

/**
 * Takes every touch inside this element before its children see them, so nothing under it reacts (G2: "nothing takes
 * taps while the device has no network"). Touches only: a screen reader's actions are not pointer events.
 */
fun Modifier.blockTouches(): Modifier = pointerInput(Unit) {
    awaitPointerEventScope {
        while (true) {
            awaitPointerEvent(PointerEventPass.Initial).changes.forEach { it.consume() }
        }
    }
}
