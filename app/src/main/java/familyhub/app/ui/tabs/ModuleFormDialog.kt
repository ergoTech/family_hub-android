package familyhub.app.ui.tabs

import androidx.activity.compose.LocalActivity
import androidx.annotation.DrawableRes
import androidx.annotation.StringRes
import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.consumeWindowInsets
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.relocation.BringIntoViewRequester
import androidx.compose.foundation.relocation.bringIntoViewRequester
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TopAppBar
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.SideEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.luminance
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.testTag
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import androidx.compose.ui.window.DialogWindowProvider
import androidx.compose.ui.window.SecureFlagPolicy
import androidx.core.view.WindowCompat
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.LifecycleEventEffect
import familyhub.app.R
import familyhub.app.model.ActiveHub
import familyhub.app.model.DeviceGate
import familyhub.app.model.ModuleFormModel
import familyhub.app.model.ModuleFormModel.PrefillFallback
import familyhub.app.model.ModuleFormModel.SealedMode
import familyhub.app.model.NotifySettingsModel
import familyhub.app.theme.FamilyHubTheme
import familyhub.app.ui.BarTitle
import familyhub.app.ui.CappedText
import familyhub.app.ui.HapticOnce
import familyhub.app.ui.family.CompactError
import familyhub.app.ui.family.ErrorDialog
import familyhub.app.ui.family.LocalBackOverPages
import familyhub.app.ui.family.NotifySettingsContent
import familyhub.app.ui.family.PlaceholderRows
import familyhub.app.ui.family.Section
import familyhub.app.ui.failure
import familyhub.app.ui.ownDirection
import familyhub.app.ui.services.UpdateAppView
import familyhub.app.ui.services.spoken
import familyhub.hubkit.models.SetupFieldType
import familyhub.hubkit.tabs.FormField
import kotlinx.coroutines.launch

/**
 * A module's form over its tab, as a full-screen dialog (Material's form for a task with several fields, where iOS has a
 * sheet): the close button and the title in the top bar with the module's submit word, its notice and problem, then
 * the fields (`fh:ios/FamilyHub/UI/ModuleTabs/ModuleFormSheet.swift`, family-hub v1.16.0). Closing a form with typed
 * changes asks first; a form being sent does not close.
 */
@Composable
fun ModuleFormDialog(form: ModuleFormModel, close: () -> Unit, submit: () -> Unit) {
    var asksDiscard by rememberSaveable(form.formId) { mutableStateOf(false) }
    val attemptClose = {
        when {
            form.saving -> Unit
            form.asksBeforeClosing -> asksDiscard = true
            else -> close()
        }
    }
    Dialog(
        onDismissRequest = attemptClose,
        properties = DialogProperties(
            usePlatformDefaultWidth = false,
            decorFitsSystemWindows = false,
            dismissOnClickOutside = false,
            // What is sealed to the device is in no screenshot, recording or list of recent apps.
            securePolicy = if (form.form?.sealsToDevice == true) SecureFlagPolicy.SecureOn else SecureFlagPolicy.Inherit,
        ),
    ) {
        SystemBarIcons()
        ModuleFormPage(form, attemptClose, submit)
        FieldScanDialog(form)
        if (asksDiscard) {
            AlertDialog(
                onDismissRequest = { asksDiscard = false },
                title = { Text(stringResource(R.string.android_form_discard_title)) },
                confirmButton = {
                    TextButton(
                        onClick = {
                            asksDiscard = false
                            close()
                        },
                    ) { Text(stringResource(R.string.android_form_discard), color = MaterialTheme.colorScheme.error) }
                },
                dismissButton = {
                    TextButton(onClick = { asksDiscard = false }) { Text(stringResource(R.string.android_form_keep_editing)) }
                },
            )
        }
        form.error?.let { ErrorDialog(it, dismiss = { form.error = null }) }
    }
}

/** A dialog has a window of its own: its system bar icons are dark on a light theme, as the activity's are. */
@Composable
internal fun SystemBarIcons() {
    val view = LocalView.current
    val light = MaterialTheme.colorScheme.background.luminance() > 0.5f
    SideEffect {
        val window = (view.parent as? DialogWindowProvider)?.window ?: return@SideEffect
        WindowCompat.getInsetsController(window, view).apply {
            isAppearanceLightStatusBars = light
            isAppearanceLightNavigationBars = light
        }
    }
}

/** The dialog's content: the bar and what the form's state calls for. */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun ModuleFormPage(form: ModuleFormModel, close: () -> Unit, submit: () -> Unit, modifier: Modifier = Modifier) {
    LaunchedEffect(form) { if (form.form == null) form.load() }
    OpenedValuesGuard(form)
    if (form.showsKeys) {
        KeysPage(form)
        return
    }
    val scanField = form.scanField
    // On the camera a code sends the form by itself: the bar has no submit.
    val onCamera = scanField != null && form.scanMode != ModuleFormModel.ScanMode.Code
    // A refusal, or a problem above the fields (`sensoryFeedback(.error, trigger: problemCount)` of iOS).
    if (form.problemCount > 0) HapticOnce(form.problemCount) { failure() }
    Scaffold(
        modifier = modifier.fillMaxSize(),
        topBar = {
            TopAppBar(
                title = { BarTitle(form.title) },
                navigationIcon = {
                    IconButton(onClick = close, modifier = Modifier.semantics { testTag = "form.close" }) {
                        Icon(painterResource(R.drawable.ic_close), contentDescription = stringResource(R.string.common_cancel))
                    }
                },
                actions = {
                    val word = form.submitTitle ?: stringResource(R.string.common_save)
                    if (form.saving && !onCamera) {
                        CircularProgressIndicator(
                            Modifier.padding(end = 16.dp).size(24.dp).semantics { contentDescription = word },
                            strokeWidth = 2.dp,
                        )
                    } else if (
                        !form.saving && form.isDrawn && !onCamera
                    ) {
                        // The bar's words grow less than the content's, so the title keeps its room.
                        CappedText {
                            TextButton(
                                onClick = submit,
                                enabled = form.canSubmit,
                                modifier = Modifier.semantics { testTag = "form.submit" },
                            ) { Text(word, maxLines = 1) }
                        }
                    }
                },
            )
        },
    ) { padding ->
        Column(Modifier.padding(padding).consumeWindowInsets(padding).imePadding().fillMaxSize()) {
            val error = form.loadError
            val scope = rememberCoroutineScope()
            when {
                form.form == null && error != null -> CompactError(error, retry = { scope.launch { form.load() } })
                form.form == null -> PlaceholderRows()
                form.pinsDropped -> RefusedView(
                    R.drawable.ic_warning, FamilyHubTheme.colors.warningText, R.string.ios_tabs_form_weakened_title,
                    R.string.ios_tabs_form_pins_dropped_text, "form.pins_dropped",
                )
                form.weakened.isNotEmpty() -> RefusedView(
                    R.drawable.ic_warning, FamilyHubTheme.colors.warningText, R.string.ios_tabs_form_weakened_title,
                    R.string.ios_tabs_form_weakened_text, "form.weakened",
                )
                !form.isDrawable -> UpdateAppView()
                form.gate == DeviceGate.HubCannot -> RefusedView(
                    R.drawable.ic_warning, FamilyHubTheme.colors.warningText, R.string.ios_tabs_form_device_hub_title,
                    R.string.ios_tabs_form_device_hub_text, "form.device.hub",
                )
                form.gate == DeviceGate.NeedsKeys -> RefusedView(
                    R.drawable.ic_lock, MaterialTheme.colorScheme.onSurfaceVariant, R.string.ios_tabs_form_device_title,
                    R.string.ios_tabs_form_device_text, "form.device.keys",
                ) {
                    Button(onClick = { form.showsKeys = true }, modifier = Modifier.semantics { testTag = "form.device.settings" }) {
                        Text(stringResource(R.string.ios_tabs_form_device_open), textAlign = TextAlign.Center)
                    }
                }
                // The saved values are being opened: no field is on the screen that they would then change.
                form.sealedMode == SealedMode.Opening -> PlaceholderRows()
                scanField != null -> ScanLayout(form, scanField, submit) { FormFields(form, it) }
                else -> FormFields(form)
            }
        }
    }
}

/**
 * What was opened from the module's bundle is covered while the app is not in front, and wiped once the form is not on the
 * screen: the app left it (the screen locking too), or the form itself did, as when a tapped notification opens another tab
 * and the form's model stays. A rotation is neither.
 */
@Composable
private fun OpenedValuesGuard(form: ModuleFormModel) {
    val activity = LocalActivity.current
    LifecycleEventEffect(Lifecycle.Event.ON_RESUME) { form.enterFront() }
    LifecycleEventEffect(Lifecycle.Event.ON_PAUSE) { form.leaveFront() }
    LifecycleEventEffect(Lifecycle.Event.ON_STOP) { if (activity?.isChangingConfigurations != true) form.leaveScreen() }
    DisposableEffect(form) { onDispose { if (activity?.isChangingConfigurations != true) form.leaveScreen() } }
}

/** The key of the «Notifications and calls» open over a form ([ActiveHub.kept]): the page of the Family tab is another. */
private const val FORM_KEYS_PAGE_KEY = "form.notify"

/**
 * «Notifications and calls» in the form's place, where the person makes this phone's confirmation keys. Back at the form
 * it is read again, for the keys the hub takes now.
 */
@Composable
private fun KeysPage(form: ModuleFormModel) {
    val hub = form.hub
    val model = remember(hub) { hub.kept(FORM_KEYS_PAGE_KEY) { NotifySettingsModel(hub) } }
    LaunchedEffect(model, hub.refreshEpoch) { model.load() }
    // The dialog covers the tabs and what is over them: «Back» is this page's own.
    CompositionLocalProvider(LocalBackOverPages provides null) {
        NotifySettingsContent(
            model,
            back = {
                form.showsKeys = false
                hub.forget(FORM_KEYS_PAGE_KEY)
                hub.launch { form.load() }
            },
        )
    }
}

/** Why the form is not drawn, and what the person can do ([action]); nothing is sent. */
@Composable
private fun RefusedView(
    @DrawableRes icon: Int,
    tint: Color,
    @StringRes title: Int,
    @StringRes text: Int,
    tag: String,
    action: (@Composable () -> Unit)? = null,
) {
    Column(
        Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(32.dp).semantics { testTag = tag },
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.spacedBy(12.dp, Alignment.CenterVertically),
    ) {
        Icon(
            painterResource(icon),
            contentDescription = null,
            modifier = Modifier.size(48.dp),
            tint = tint,
        )
        Text(stringResource(title), style = MaterialTheme.typography.titleLarge, textAlign = TextAlign.Center)
        Text(
            stringResource(text),
            style = MaterialTheme.typography.bodyMedium,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
            textAlign = TextAlign.Center,
        )
        action?.invoke()
    }
}

/** The form's fields, scrolling: the description, the notice, a problem above the fields, then the fields. */
@OptIn(ExperimentalFoundationApi::class)
@Composable
private fun FormFields(form: ModuleFormModel, footer: @Composable () -> Unit = {}) {
    val fields = form.fields
    val keys = fields.map { it.key }
    val focus = remember(keys) { keys.associateWith { FocusRequester() } }
    val views = remember(keys) { keys.associateWith { BringIntoViewRequester() } }
    val scroll = rememberScrollState()
    // The inputs of opened values are gone once those are wiped: «Open with fingerprint or face» is in their place.
    val locked = form.sealedMode == SealedMode.Locked
    fun hidden(field: FormField) = locked && field.sealsToDevice
    // Typed into, and not with an opened value in it: only the person's tap gives such an input the focus.
    fun takesFocus(field: FormField) = field.type.isTyped && !hidden(field) && !form.holdsOpened(field)
    // A new form opens on its first empty text field; a form being edited does not raise the keyboard.
    LaunchedEffect(keys) {
        if (!form.isEdit) {
            val first = fields.firstOrNull { takesFocus(it) && form.values[it.key].orEmpty().isEmpty() }
            first?.let { focus[it.key]?.requestFocus() }
        }
    }
    // A problem appeared: its field takes the focus and comes into view; one above the fields scrolls to the top.
    LaunchedEffect(form.problemCount) {
        val problem = form.problem ?: return@LaunchedEffect
        val field = fields.firstOrNull { it.key == problem.field && !hidden(it) }
        if (field == null) {
            scroll.animateScrollTo(0)
        } else {
            if (takesFocus(field)) focus[field.key]?.requestFocus()
            views[field.key]?.bringIntoView()
        }
    }
    Column(Modifier.fillMaxSize().verticalScroll(scroll).padding(bottom = 16.dp).semantics { testTag = "form.list" }) {
        form.description?.let {
            Text(
                it,
                modifier = Modifier.padding(horizontal = 32.dp, vertical = 8.dp),
                style = MaterialTheme.typography.bodyMedium.ownDirection(),
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
        }
        form.notice?.let { NoticeCard(R.drawable.ic_info, it, "form.notice") }
        val problem = form.problem
        if (problem != null && (problem.field == null || fields.any { it.key == problem.field && hidden(it) })) {
            NoticeCard(R.drawable.ic_warning, problem.text, "form.problem")
        }
        val header = form.headerFields
        val last = fields.lastOrNull { it.type.isTyped && !hidden(it) }?.key
        for (run in runs(fields)) {
            val device = run.first().sealsToDevice
            Section {
                for (field in run) {
                    if (hidden(field) || field.key == header?.second?.key) continue
                    if (field.key == header?.first?.key) {
                        EmojiTitleRow(form, header.first, header.second, focus, views)
                        continue
                    }
                    // A wipe makes the inputs of the opened values again: the old ones' undo history holds them.
                    key(field.key, if (device) form.wipeCount else 0) {
                        Column(Modifier.fillMaxWidth().bringIntoViewRequester(views.getValue(field.key))) {
                            Covered(device && form.covered) {
                                FormFieldView(form, field, focus[field.key], last = field.key == last)
                            }
                        }
                    }
                }
                if (device && form.canOpenAgain) OpenAgain(form)
            }
            if (device) SealedFooter(form.sealedMode, asksUnsaved = form.asksUnsaved)
        }
        footer()
    }
}

/** [fields] in runs: a run of fields sealed to the device has a card of its own, as it has a footer of its own. */
private fun runs(fields: List<FormField>): List<List<FormField>> {
    val out = mutableListOf<MutableList<FormField>>()
    for (field in fields) {
        val run = out.lastOrNull()
        if (run != null && run.first().sealsToDevice == field.sealsToDevice) run.add(field) else out.add(mutableListOf(field))
    }
    return out
}

/** A field with an opened value while the app is not in front ([on]): its room stays, and nothing of it shows or is read. */
@Composable
private fun Covered(on: Boolean, field: @Composable () -> Unit) {
    val words = stringResource(R.string.ios_forms_sealed_covered)
    Box {
        Box(if (on) Modifier.clearAndSetSemantics {} else Modifier) { field() }
        if (on) {
            Row(
                Modifier.matchParentSize().background(FamilyHubTheme.colors.surface1).clearAndSetSemantics {
                    testTag = "form.sealed.cover"
                    contentDescription = words
                },
                horizontalArrangement = Arrangement.spacedBy(8.dp, Alignment.CenterHorizontally),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                val color = MaterialTheme.colorScheme.onSurfaceVariant
                Icon(painterResource(R.drawable.ic_lock), contentDescription = null, tint = color)
                Text(words, style = MaterialTheme.typography.bodyMedium, color = color)
            }
        }
    }
}

/** «Open with fingerprint or face»: the saved values again, after they were wiped or the prompt was cancelled. */
@Composable
private fun OpenAgain(form: ModuleFormModel) {
    val scope = rememberCoroutineScope()
    TextButton(
        onClick = { scope.launch { form.openAgain() } },
        enabled = !form.saving,
        modifier = Modifier.padding(horizontal = 8.dp, vertical = 4.dp).semantics { testTag = "form.prefill.open" },
    ) {
        Icon(painterResource(R.drawable.ic_lock), contentDescription = null, modifier = Modifier.size(18.dp))
        Text(stringResource(R.string.ios_forms_prefill_open), modifier = Modifier.padding(start = 8.dp))
    }
}

/**
 * Under the card of fields sealed to the device: where they stay, or that the person's fingerprint or face opened them,
 * and why a saved value was not opened. While new values are asked for again ([asksUnsaved]) that line is not true, as it says
 * that empty fields stay as they are; where no field shows to say so, a line does.
 */
@Composable
private fun SealedFooter(mode: SealedMode, asksUnsaved: Boolean) {
    val opened = mode == SealedMode.Prefilled
    val words = stringResource(if (opened) R.string.ios_forms_prefill_footer else R.string.ios_forms_sealed_footer)
    val filled = if (opened) stringResource(R.string.ios_forms_prefill_filled) else null
    val reason = when {
        mode == SealedMode.Locked && asksUnsaved -> R.string.android_form_sealed_unsaved
        mode is SealedMode.Fallback && !asksUnsaved -> when (mode.why) {
            PrefillFallback.Cancel -> R.string.ios_forms_prefill_cancel
            PrefillFallback.Other -> R.string.ios_forms_prefill_other
            PrefillFallback.Gone -> R.string.ios_forms_prefill_gone
            PrefillFallback.Mismatch -> R.string.ios_forms_prefill_mismatch
            PrefillFallback.Fail -> R.string.ios_forms_prefill_fail
        }
        else -> null
    }?.let { stringResource(it) }
    val color = MaterialTheme.colorScheme.onSurfaceVariant
    Row(
        Modifier.fillMaxWidth().padding(horizontal = 32.dp, vertical = 8.dp),
        horizontalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        Icon(painterResource(R.drawable.ic_lock), contentDescription = null, modifier = Modifier.size(16.dp), tint = color)
        Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
            Text(
                words,
                modifier = Modifier.semantics {
                    testTag = "form.sealed.footer"
                    liveRegion = LiveRegionMode.Polite
                    if (filled != null) contentDescription = spoken(filled, words)
                },
                style = MaterialTheme.typography.bodySmall,
                color = color,
            )
            if (reason != null) {
                Text(
                    reason,
                    modifier = Modifier.semantics {
                        testTag = "form.prefill.reason"
                        liveRegion = LiveRegionMode.Polite
                    },
                    style = MaterialTheme.typography.bodySmall,
                    color = color,
                )
            }
        }
    }
}

/** The module's notice, or a problem that names no field, on a card of its own; a problem is read out. */
@Composable
internal fun NoticeCard(icon: Int, text: String, tag: String) {
    val problem = tag == "form.problem"
    Section {
        Row(
            Modifier.fillMaxWidth().padding(16.dp).semantics(mergeDescendants = true) {
                testTag = tag
                if (problem) liveRegion = LiveRegionMode.Polite
            },
            horizontalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            Icon(
                painterResource(icon),
                contentDescription = null,
                tint = if (problem) FamilyHubTheme.colors.warningText else MaterialTheme.colorScheme.onSurfaceVariant,
            )
            Text(text, style = MaterialTheme.typography.bodyMedium.ownDirection())
        }
    }
}

/** A field typed into: the keyboard can be asked for it. */
internal val SetupFieldType.isTyped: Boolean
    get() = this == SetupFieldType.Text || this == SetupFieldType.Secret || this == SetupFieldType.Sealed ||
        this == SetupFieldType.Textarea
