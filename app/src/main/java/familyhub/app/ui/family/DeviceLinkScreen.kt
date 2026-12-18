package familyhub.app.ui.family

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import familyhub.app.R
import familyhub.app.model.ActiveHub
import familyhub.app.model.DeviceLinkModel
import familyhub.app.ui.onboarding.PrimaryButton
import familyhub.app.ui.onboarding.errorText
import familyhub.hubkit.models.CreatedLink
import kotlinx.coroutines.delay
import java.time.Instant

/** The key under which F7's model survives a rotation ([ActiveHub.kept]): the link is made once per page. */
const val DEVICE_LINK_PAGE_KEY = "device-link"

/**
 * F7 «Connect a device»: a one-time link and its QR code for another device of the same person
 * (`DeviceLinkSheet` of `fh:ios/FamilyHub/UI/Family/PasskeysView.swift`, family-hub v1.11.0). The link is made as the page
 * opens (the hub asks for a step-up first); [back] leaves it, and a cancelled step-up leaves it too.
 */
@Composable
fun DeviceLinkScreen(hub: ActiveHub, back: () -> Unit, modifier: Modifier = Modifier) {
    val model = remember(hub) { hub.kept(DEVICE_LINK_PAGE_KEY) { DeviceLinkModel(hub) } }
    LaunchedEffect(model) { model.start() }
    LaunchedEffect(model.cancelled) {
        if (model.cancelled) back()
    }
    PageBack(back)
    DeviceLinkContent(hub, model, back, modifier)
}

/** F7 drawn from [model]; a test or a preview holds the model in the state it wants. */
@Composable
fun DeviceLinkContent(hub: ActiveHub, model: DeviceLinkModel, back: () -> Unit, modifier: Modifier = Modifier) {
    val phase = model.phase
    val now by produceState(Instant.now()) {
        while (true) {
            delay(CLOCK_TICK_MS)
            value = Instant.now()
        }
    }
    val expired = phase is DeviceLinkModel.Phase.Link && !phase.link.expiresAt.isAfter(now)
    PageScaffold(
        title = stringResource(R.string.device_link_title),
        back = back,
        modifier = modifier,
        buttons = {
            if (expired) {
                OutlinedButton(onClick = { model.submit() }, modifier = Modifier.fillMaxWidth().heightIn(min = 52.dp)) {
                    Text(stringResource(R.string.device_link_new))
                }
            }
            if (phase is DeviceLinkModel.Phase.Link) {
                PrimaryButton(title = stringResource(R.string.common_done), onClick = back)
            }
        },
    ) {
        when (phase) {
            DeviceLinkModel.Phase.Making -> Making()
            is DeviceLinkModel.Phase.Link -> LinkStep(hub, phase.link, now)
            is DeviceLinkModel.Phase.Failed -> Failed(phase) { model.submit() }
        }
    }
}

@Composable
private fun Making() {
    Column(
        Modifier.fillMaxWidth().padding(top = 48.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        CircularProgressIndicator()
        Text(stringResource(R.string.device_link_making), color = MaterialTheme.colorScheme.onSurfaceVariant)
    }
}

@Composable
private fun LinkStep(hub: ActiveHub, link: CreatedLink, now: Instant) {
    Column(verticalArrangement = Arrangement.spacedBy(20.dp)) {
        Text(
            stringResource(R.string.device_link_text),
            modifier = Modifier.fillMaxWidth(),
            style = MaterialTheme.typography.bodyMedium,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
            textAlign = TextAlign.Center,
        )
        OneTimeLinkView(
            url = link.url,
            expiresAt = link.expiresAt,
            now = now,
            shareText = stringResource(R.string.device_link_share_text),
            footnote = stringResource(R.string.device_link_footnote, hub.me?.person?.name.orEmpty()),
            qrLabel = stringResource(R.string.device_link_qr),
            modifier = Modifier.padding(bottom = 8.dp),
        )
    }
}

/** The hub refused: five links wait already (no retry: revoke one first), or what the hub said, with «Retry». */
@Composable
private fun Failed(failed: DeviceLinkModel.Phase.Failed, retry: () -> Unit) {
    Column(
        Modifier.fillMaxSize().padding(top = 32.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.spacedBy(16.dp),
    ) {
        Text(
            if (failed.limit) stringResource(R.string.device_link_limit) else errorText(failed.error.code),
            textAlign = TextAlign.Center,
        )
        if (!failed.limit) {
            OutlinedButton(onClick = retry) { Text(stringResource(R.string.offline_retry)) }
        }
    }
}

private const val CLOCK_TICK_MS = 10_000L
