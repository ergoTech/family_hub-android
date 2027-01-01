package familyhub.app.ui.services

import android.os.Build
import android.widget.Toast
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.consumeWindowInsets
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TopAppBar
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.hideFromAccessibility
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.testTag
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.lifecycle.repeatOnLifecycle
import familyhub.app.R
import familyhub.app.model.ActiveHub
import familyhub.app.model.ServicesModel
import familyhub.app.model.SetupModel
import familyhub.app.theme.FamilyHubTheme
import familyhub.app.ui.BarTitle
import familyhub.app.ui.DialogText
import familyhub.app.ui.HapticOnce
import familyhub.app.ui.copied
import familyhub.app.ui.failure
import familyhub.app.ui.family.CompactError
import familyhub.app.ui.family.ErrorDialog
import familyhub.app.ui.family.LocalPagesInFront
import familyhub.app.ui.family.PlaceholderRows
import familyhub.app.ui.family.Section
import familyhub.app.ui.onboarding.PrimaryButton
import familyhub.app.ui.ownDirection
import familyhub.app.ui.tabs.CodeText
import familyhub.hubkit.models.SetupCode
import familyhub.hubkit.models.SetupField
import familyhub.hubkit.models.SetupFieldType
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch

/** The key under which C3's model survives a rotation ([ActiveHub.kept]); the page forgets it when it closes. */
fun setupPageKey(serviceId: String) = "setup:$serviceId"

/**
 * C3: a service's setup page, the module's own form ([SetupModel]), read afresh each time it opens: the family's setup
 * (the owner) or the person's own (a personal service). The submit button is pinned above the keyboard, and the fields
 * scroll in what is left (`fh:ios/FamilyHub/UI/Services/SetupSheet.swift`, family-hub v1.11.0; a page here, where iOS
 * has a sheet). A step's codes are shown read-only with «Copy» ([CodeClipboard]); a step of only codes is read again every
 * [SetupCode.WAIT_SECONDS] (longer after a `rate_limited`) while the page is in front, at once when the page shows again
 * unless that longer wait still runs, and its button is «Check», a read too; once the module is done, the page shows the
 * done card in place, however the step ended (`fh:docs/CONTRACT.md`, "Setup codes", family-hub v1.24.0).
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun SetupScreen(hub: ActiveHub, services: ServicesModel, id: String, back: () -> Unit, modifier: Modifier = Modifier) {
    val card = services.cards.firstOrNull { it.id == id }
    // A service the person no longer sees (the owner switched it off meanwhile) has no setup to show: back to its page.
    LaunchedEffect(card == null && services.account != null) { if (card == null && services.account != null) back() }
    Scaffold(
        modifier = modifier,
        topBar = {
            TopAppBar(
                title = { BarTitle(card?.let { stringResource(R.string.setup_title, it.name(hub.language())) }.orEmpty()) },
                navigationIcon = {
                    IconButton(onClick = back) {
                        Icon(painterResource(R.drawable.ic_back), contentDescription = stringResource(R.string.ios_back))
                    }
                },
            )
        },
    ) { padding ->
        // The keyboard takes what is left of the page below the top bar: the Shell has consumed the bars already.
        Column(Modifier.padding(padding).consumeWindowInsets(padding).imePadding().fillMaxSize()) {
            if (card != null) {
                val model = remember(hub, id) {
                    hub.kept(setupPageKey(id)) { SetupModel(card, hub, changed = { services.setupChanged(card, it) }) }
                }
                SetupContent(hub, services, model, back)
            } else if (services.account == null) {
                PlaceholderRows()
            }
        }
    }
}

@Composable
private fun ColumnScope.SetupContent(hub: ActiveHub, services: ServicesModel, model: SetupModel, back: () -> Unit) {
    LaunchedEffect(model) { if (model.state == null) model.load() }
    val state = model.state
    when {
        state == null -> {
            val error = model.loadError
            val scope = rememberCoroutineScope()
            Column(Modifier.fillMaxSize().verticalScroll(rememberScrollState())) {
                if (error != null) CompactError(error, retry = { scope.launch { model.load() } }) else PlaceholderRows()
            }
        }
        model.isFinishedSteps -> Column(Modifier.fillMaxSize().verticalScroll(rememberScrollState())) {
            Section {
                Row(Modifier.padding(16.dp), horizontalArrangement = Arrangement.spacedBy(12.dp), verticalAlignment = Alignment.Top) {
                    Icon(
                        painterResource(R.drawable.ic_check_circle),
                        contentDescription = null,
                        tint = FamilyHubTheme.colors.successText,
                    )
                    Text(
                        stringResource(if (model.card.isPersonal) R.string.setup_done_person else R.string.setup_done),
                        // A waiting step ends by itself: the page says so when it turns into this card.
                        modifier = Modifier.semantics { liveRegion = LiveRegionMode.Polite },
                        style = MaterialTheme.typography.bodyMedium,
                    )
                }
            }
            ClearSection(hub, services, model, back)
        }
        // A field of a newer contract: nothing is drawn, nothing is sent.
        !model.isDrawable -> UpdateAppView()
        else -> FieldsPage(hub, services, model, back)
    }
    model.error?.let { ErrorDialog(it, dismiss = { model.error = null }) }
}

/** The step's fields, and under them the pinned submit button: it stays above the keyboard, the fields scroll. */
@Composable
private fun ColumnScope.FieldsPage(hub: ActiveHub, services: ServicesModel, model: SetupModel, back: () -> Unit) {
    val language = hub.language()
    val fields = model.fields
    val at = model.at
    val stepId = at?.step?.id.orEmpty()
    val waiting = model.isWaiting
    // The fields the person types into: a code is the module's own.
    val inputs = fields.filter { it.type != SetupFieldType.Code }
    // The requesters follow the step: a new step is a fresh form, and its first field takes the focus (as on iOS).
    val focus = remember(stepId, inputs.map { it.key }) { inputs.associate { it.key to FocusRequester() } }
    LaunchedEffect(stepId) {
        inputs.firstOrNull { it.type != SetupFieldType.Datetime }?.let { focus[it.key]?.requestFocus() }
    }
    // A step of only codes waits for something outside the hub: the setup is read again while the page is in front (the
    // app is started, and no live screen or onboarding covers the page), until the reads keep failing.
    val lifecycle = LocalLifecycleOwner.current.lifecycle
    val inFront = LocalPagesInFront.current
    val refreshFailed = model.refreshFailed
    LaunchedEffect(model, waiting, lifecycle, inFront, refreshFailed) {
        if (!waiting || !inFront || refreshFailed) return@LaunchedEffect
        lifecycle.repeatOnLifecycle(Lifecycle.State.STARTED) {
            try {
                // At once when the page shows again, unless the hub asked to wait.
                var wait = model.millisToNextRead
                while (true) {
                    delay(wait)
                    model.poll()
                    // Every few seconds, or as long as the hub asked after too many reads.
                    wait = model.nextPollSeconds * 1000L
                }
            } finally {
                model.pageHidden()
            }
        }
    }
    Column(Modifier.weight(1f).fillMaxWidth().verticalScroll(rememberScrollState()).semantics { testTag = "setup.list" }) {
        // The intro, and a stepped setup's step line and note, above the first field.
        Column(Modifier.padding(horizontal = 32.dp, vertical = 12.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
            // Nothing is typed at a waiting step: the words about what the person types are not for it.
            if (!waiting) {
                Text(stringResource(R.string.setup_text), style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
            }
            if (at != null) {
                Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
                    Text(
                        stringResource(R.string.setup_step, at.index + 1, at.total),
                        style = MaterialTheme.typography.labelLarge,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                    model.note?.let { Text(it, style = MaterialTheme.typography.bodyMedium) }
                }
            }
        }
        model.problem?.let { problem ->
            HapticOnce(problem) { failure() }
            Section {
                Row(Modifier.padding(16.dp), horizontalArrangement = Arrangement.spacedBy(12.dp), verticalAlignment = Alignment.Top) {
                    Icon(painterResource(R.drawable.ic_warning), contentDescription = null, tint = FamilyHubTheme.colors.warningText)
                    Text(problem, modifier = Modifier.semantics { testTag = "setup.problem" }, style = MaterialTheme.typography.bodyMedium)
                }
            }
        }
        if (waiting && refreshFailed) RefreshFailed(retry = { check(hub, model) })
        val footer = when {
            // The page no longer reads by itself: the line above says so.
            waiting -> if (refreshFailed) null else stringResource(R.string.android_setup_waiting)
            // Nothing is saved before the last step: the service looks at what was typed on the next one.
            at != null && !at.isLast -> stringResource(R.string.android_setup_footer_next)
            else -> stringResource(R.string.setup_footer)
        }
        Section(footer = footer) {
            val lastInput = inputs.lastOrNull()?.key
            fields.forEach { field ->
                if (field.type == SetupFieldType.Code) {
                    CodeRow(field, SetupModel.label(field, language), model.code(field))
                    return@forEach
                }
                FieldRow(
                    field = FieldSpec(
                        key = field.key,
                        label = SetupModel.label(field, language),
                        type = field.type,
                        required = field.required,
                        autocomplete = field.autocomplete,
                        isSet = field.set,
                        help = SetupModel.help(field, language),
                    ),
                    value = model.values[field.key].orEmpty(),
                    onValueChange = { model.type(field.key, it) },
                    error = when {
                        field.key in model.missing -> stringResource(R.string.form_required)
                        field.key in model.tooLong -> stringResource(R.string.setup_sealed_long)
                        else -> null
                    },
                    focus = focus[field.key],
                    last = field.key == lastInput,
                )
            }
        }
        ClearSection(hub, services, model, back)
    }
    HorizontalDivider()
    Surface(Modifier.fillMaxWidth()) {
        PrimaryButton(
            title = stringResource(
                when {
                    waiting -> R.string.android_setup_check
                    at?.isLast ?: true -> R.string.common_save
                    else -> R.string.common_next
                },
            ),
            onClick = { if (waiting) check(hub, model) else submit(hub, services, model, back) },
            modifier = Modifier.padding(horizontal = 24.dp, vertical = 8.dp).semantics { testTag = "setup.submit" },
            busy = model.saving,
        )
    }
}

private fun submit(hub: ActiveHub, services: ServicesModel, model: SetupModel, back: () -> Unit) {
    hub.launch {
        when (model.submit()) {
            SetupModel.Outcome.Saved -> {
                services.announce(ServicesModel.Flash.SetupSaved)
                back()
            }
            SetupModel.Outcome.NothingToSend -> back()
            SetupModel.Outcome.Stays -> Unit
        }
    }
}

/**
 * «Check» of a waiting step: the setup is read at once. Once the module has finished, the page shows the done card in
 * place, as after its own re-read: the person saved nothing, so no «Settings saved».
 */
private fun check(hub: ActiveHub, model: SetupModel) {
    hub.launch { model.check() }
}

/** The page stopped re-reading a waiting step after failed reads in a row: it says so, with a retry. */
@Composable
private fun RefreshFailed(retry: () -> Unit) {
    Section {
        Row(
            Modifier.padding(start = 16.dp, top = 8.dp, end = 8.dp, bottom = 8.dp).semantics { testTag = "setup.refresh_failed" },
            horizontalArrangement = Arrangement.spacedBy(12.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Icon(painterResource(R.drawable.ic_warning), contentDescription = null, tint = FamilyHubTheme.colors.warningText)
            Text(
                stringResource(R.string.android_setup_refresh_failed),
                modifier = Modifier.weight(1f).semantics { liveRegion = LiveRegionMode.Polite },
                style = MaterialTheme.typography.bodyMedium,
            )
            TextButton(onClick = retry, modifier = Modifier.semantics { testTag = "setup.refresh_retry" }) {
                Text(stringResource(R.string.offline_retry))
            }
        }
    }
}

/**
 * A code the module shows at this step: its label, then the code, large and monospaced, left to right and read character
 * by character, with «Copy». The code cannot be selected: it leaves the page only by «Copy», as a sensitive clip that
 * goes again after a while ([CodeClipboard]). While the module gives none yet, a spinner says it is on its way.
 */
@Composable
private fun CodeRow(field: SetupField, label: String, code: String?) {
    val context = LocalContext.current
    val haptic = LocalHapticFeedback.current
    val copied = stringResource(R.string.common_copied)
    Column(
        Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 8.dp),
        verticalArrangement = Arrangement.spacedBy(6.dp),
    ) {
        Text(
            label,
            // The code says it, and the spinner's words say what is coming.
            modifier = Modifier.semantics { hideFromAccessibility() },
            style = MaterialTheme.typography.labelLarge.ownDirection(),
            color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
        if (code != null) {
            Row(horizontalArrangement = Arrangement.spacedBy(12.dp), verticalAlignment = Alignment.CenterVertically) {
                Box(
                    Modifier.weight(1f).clearAndSetSemantics {
                        testTag = "setup.code.${field.key}"
                        // Spelled out, as it is typed elsewhere; a new code is said when it comes.
                        contentDescription = "$label, ${code.toList().joinToString(" ")}"
                        liveRegion = LiveRegionMode.Polite
                    },
                ) {
                    CodeText(code, MaterialTheme.typography.headlineSmall.copy(fontWeight = FontWeight.SemiBold, letterSpacing = 2.sp))
                }
                IconButton(
                    onClick = {
                        // A code links another device to whoever holds it: the system's preview hides it, and it goes again.
                        CodeClipboard.copy(context, label = label, code = code)
                        haptic.copied()
                        // Android 13 and later confirm a copy themselves.
                        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.TIRAMISU) Toast.makeText(context, copied, Toast.LENGTH_SHORT).show()
                    },
                    modifier = Modifier.semantics { testTag = "setup.code.${field.key}.copy" },
                ) {
                    Icon(
                        painterResource(R.drawable.ic_copy),
                        contentDescription = stringResource(R.string.common_copy),
                        tint = MaterialTheme.colorScheme.primary,
                    )
                }
            }
        } else {
            val pending = stringResource(R.string.android_setup_code_pending)
            Row(
                // Which code is coming, with the words.
                Modifier.clearAndSetSemantics {
                    testTag = "setup.code.${field.key}.pending"
                    contentDescription = "$label, $pending"
                },
                horizontalArrangement = Arrangement.spacedBy(10.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                CircularProgressIndicator(Modifier.size(20.dp), strokeWidth = 2.dp)
                Text(
                    pending,
                    style = MaterialTheme.typography.bodyMedium.ownDirection(),
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
        }
    }
}

/** «Reset setup» / «Sign out» of a configured setup, «Start over» halfway through a stepped one. */
@Composable
private fun ClearSection(hub: ActiveHub, services: ServicesModel, model: SetupModel, back: () -> Unit) {
    var asks by remember { mutableStateOf<SetupModel.Clearing?>(null) }
    val personal = model.card.isPersonal
    fun clear(how: SetupModel.Clearing) {
        hub.launch {
            if (!model.clear(how)) return@launch
            model.clearedWords(how)?.let {
                services.announce(it)
                back()
            }
        }
    }
    if (model.offersReset) {
        val how = if (personal) SetupModel.Clearing.SignOut else SetupModel.Clearing.Reset
        val name = quoted(model, hub)
        Section {
            ClearRow(
                title = stringResource(if (personal) R.string.setup_signout else R.string.setup_reset),
                color = FamilyHubTheme.colors.dangerText,
                busy = model.clearing,
                tag = "setup.reset",
                onClick = { asks = how },
            )
        }
        if (asks == how) {
            AlertDialog(
                onDismissRequest = { asks = null },
                title = { Text(stringResource(if (personal) R.string.setup_signout_confirm else R.string.setup_reset_confirm, name)) },
                text = { DialogText(stringResource(if (personal) R.string.setup_signout_text else R.string.setup_reset_text)) },
                confirmButton = {
                    TextButton(
                        onClick = {
                            asks = null
                            clear(how)
                        },
                    ) {
                        Text(
                            stringResource(if (personal) R.string.setup_signout else R.string.setup_reset),
                            color = FamilyHubTheme.colors.dangerText,
                        )
                    }
                },
                dismissButton = { TextButton(onClick = { asks = null }) { Text(stringResource(R.string.common_cancel)) } },
            )
        }
    } else if (model.offersStartOver) {
        Section {
            ClearRow(
                title = stringResource(R.string.setup_start_over),
                color = MaterialTheme.colorScheme.primary,
                busy = model.clearing,
                tag = "setup.start_over",
                onClick = { clear(SetupModel.Clearing.StartOver) },
            )
        }
    }
}

private fun quoted(model: SetupModel, hub: ActiveHub): String = ServicesFormat.quote(model.card.name(hub.language()), hub.language())

@Composable
private fun ClearRow(title: String, color: androidx.compose.ui.graphics.Color, busy: Boolean, tag: String, onClick: () -> Unit) {
    Box(
        Modifier.fillMaxWidth().clickable(enabled = !busy, role = Role.Button, onClick = onClick).padding(16.dp).semantics { testTag = tag },
        contentAlignment = Alignment.Center,
    ) {
        if (busy) CircularProgressIndicator(Modifier.size(20.dp), strokeWidth = 2.dp) else Text(title, color = color)
    }
}

/** A form or a setup step with a field this app does not know: nothing is drawn and nothing is sent. */
@Composable
fun UpdateAppView(modifier: Modifier = Modifier) {
    Column(
        modifier.fillMaxSize().padding(32.dp).semantics { testTag = "form.update" },
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.spacedBy(12.dp, Alignment.CenterVertically),
    ) {
        Icon(
            painterResource(R.drawable.ic_warning),
            contentDescription = null,
            modifier = Modifier.size(48.dp),
            tint = MaterialTheme.colorScheme.onSurfaceVariant,
        )
        Text(stringResource(R.string.ios_tabs_form_update_title), style = MaterialTheme.typography.titleLarge, textAlign = TextAlign.Center)
        Text(
            stringResource(R.string.ios_tabs_form_update_text),
            style = MaterialTheme.typography.bodyMedium,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
            textAlign = TextAlign.Center,
        )
    }
}
