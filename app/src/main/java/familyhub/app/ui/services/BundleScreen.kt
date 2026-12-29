package familyhub.app.ui.services

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.selection.toggleable
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Icon
import androidx.compose.material3.ListItem
import androidx.compose.material3.ListItemDefaults
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.stateDescription
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import familyhub.app.R
import familyhub.app.model.ActiveHub
import familyhub.app.model.AssistantConnector
import familyhub.app.model.ServiceCard
import familyhub.app.model.ServicesModel
import familyhub.app.theme.FamilyHubTheme
import familyhub.app.ui.AdaptiveListItem
import familyhub.app.ui.family.CompactError
import familyhub.app.ui.family.PlaceholderRows
import familyhub.app.ui.family.Section
import familyhub.hubkit.models.BundleCard
import familyhub.hubkit.models.BundleModule
import kotlinx.coroutines.launch

// «All in one»: the one connector that carries every service the person ticked (`/mcp/all`;
// `fh:ios/FamilyHub/UI/Services/BundleView.swift`, family-hub v1.17.1). It is not a service, so the Services list gives it
// a row of its own at the bottom, under a caption; the row opens its page: the switches of the services in it, the notice
// about duplicates, and the same collapsed section to connect an assistant as on a service's page.

/** The bundle's row at the bottom of the Services list, in a section of its own under the caption. */
@Composable
fun BundleSection(open: () -> Unit) {
    Section(header = stringResource(R.string.ios_bundle_caption)) {
        AdaptiveListItem(
            headlineContent = { Text(stringResource(R.string.ios_bundle_title), style = MaterialTheme.typography.titleMedium) },
            supportingContent = { Text(stringResource(R.string.ios_bundle_subtitle)) },
            leadingContent = { BundleTile() },
            modifier = Modifier.fillMaxWidth().clickable(role = Role.Button, onClick = open),
        )
    }
}

/** The bundle's page. It may come back from a saved state before its card is read, or on a hub that has none any more. */
@Composable
fun BundleScreen(hub: ActiveHub, model: ServicesModel, back: () -> Unit, modifier: Modifier = Modifier) {
    val scope = rememberCoroutineScope()
    ConnectPage(hub, model, BundleCard.RESOURCE_ID, stringResource(R.string.ios_bundle_title), back, modifier) { connector, snackbar ->
        val bundle = model.bundle
        val card = model.bundleServiceCard
        val error = model.bundleError
        when {
            bundle != null && card != null -> BundlePage(hub, model, connector, bundle, card, snackbar)
            model.hasNoBundle -> NotFound(home = back)
            else -> Column(Modifier.fillMaxSize().verticalScroll(rememberScrollState())) {
                if (error != null) CompactError(error, retry = { scope.launch { model.load(force = true) } }) else PlaceholderRows()
            }
        }
    }
}

@Composable
private fun BundlePage(
    hub: ActiveHub,
    model: ServicesModel,
    connector: AssistantConnector,
    bundle: BundleCard,
    card: ServiceCard,
    snackbar: SnackbarHostState,
) {
    val name = ServicesFormat.quote(bundle.name, hub.language())
    val duplicates = model.bundleDuplicates
    Column(Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(bottom = 24.dp)) {
        BundleHeader()
        if (duplicates.isNotEmpty()) {
            val title = ServicesFormat.quote(stringResource(R.string.ios_bundle_title), hub.language())
            DuplicatesNotice(stringResource(R.string.ios_bundle_duplicates, duplicates.joinToString(", "), title))
        }
        Section(header = stringResource(R.string.ios_bundle_header, name), footer = stringResource(R.string.ios_bundle_hint)) {
            model.bundleModules.forEach { BundleRow(hub, model, it) }
        }
        val none = bundle.selectedIds.isEmpty()
        ConnectSection(
            hub, model, connector, card,
            hint = stringResource(if (none) R.string.ios_bundle_none else R.string.connect_hint),
            snackbar = snackbar,
            intro = stringResource(R.string.ios_bundle_name_line, name),
            connects = !none,
        )
    }
}

@Composable
private fun BundleHeader() {
    Column(
        Modifier.fillMaxWidth().padding(horizontal = 32.dp, vertical = 16.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.spacedBy(10.dp),
    ) {
        BundleTile(size = TileSize.Header)
        Text(stringResource(R.string.ios_bundle_title), style = MaterialTheme.typography.headlineSmall, textAlign = TextAlign.Center)
        Text(
            stringResource(R.string.ios_bundle_subtitle),
            style = MaterialTheme.typography.bodyMedium,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
            textAlign = TextAlign.Center,
        )
    }
}

/** The calm notice that some services are connected on their own too: in one chat their tools would come twice. */
@Composable
private fun DuplicatesNotice(text: String) {
    Row(
        Modifier
            .fillMaxWidth()
            .padding(horizontal = 16.dp)
            .clip(RoundedCornerShape(16.dp))
            .background(MaterialTheme.colorScheme.secondaryContainer)
            .padding(16.dp),
        horizontalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        Icon(painterResource(R.drawable.ic_info), contentDescription = null, tint = MaterialTheme.colorScheme.onSecondaryContainer)
        Text(text, style = MaterialTheme.typography.bodyMedium)
    }
}

/**
 * One service's switch. While the hub has not answered, the switch keeps its old value, disabled, with a small spinner
 * (adding a service first asks for the step-up, the system's own prompt).
 */
@Composable
private fun BundleRow(hub: ActiveHub, model: ServicesModel, module: BundleModule) {
    val waits = module.id in model.bundlePending
    val waiting = stringResource(R.string.ios_bundle_pending)
    ListItem(
        headlineContent = {
            FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp), itemVerticalAlignment = Alignment.CenterVertically) {
                Text(model.bundleName(module))
                if (module.new && !module.selected) NewBadge()
            }
        },
        supportingContent = if (module.needsSetup) {
            { Text(stringResource(R.string.service_setup), color = FamilyHubTheme.colors.warningText) }
        } else {
            null
        },
        leadingContent = { ModuleTile(hub, module.id, size = TileSize.Row) },
        trailingContent = {
            Row(horizontalArrangement = Arrangement.spacedBy(10.dp), verticalAlignment = Alignment.CenterVertically) {
                if (waits) CircularProgressIndicator(Modifier.size(20.dp), strokeWidth = 2.dp)
                Switch(checked = module.selected, onCheckedChange = null, enabled = !waits)
            }
        },
        modifier = Modifier
            .toggleable(
                value = module.selected,
                enabled = !waits,
                role = Role.Switch,
                // The app's scope: the page may be left while the prompt shows, and the write still has to finish.
                onValueChange = { on -> hub.launch { model.setBundle(module.id, on) } },
            )
            .semantics { if (waits) stateDescription = waiting },
        colors = ListItemDefaults.colors(containerColor = Color.Transparent),
    )
}

/** «new»: the service came after the person last chose what the bundle holds, so it is off until they switch it on. */
@Composable
private fun NewBadge() {
    Text(
        stringResource(R.string.ios_bundle_new),
        modifier = Modifier
            .clip(CircleShape)
            .background(MaterialTheme.colorScheme.secondaryContainer)
            .padding(horizontal = 8.dp, vertical = 2.dp),
        style = MaterialTheme.typography.labelSmall,
        fontWeight = FontWeight.Bold,
        color = MaterialTheme.colorScheme.onSecondaryContainer,
        maxLines = 1,
    )
}
