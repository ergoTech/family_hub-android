package familyhub.app.ui.tabs

import androidx.annotation.DrawableRes
import androidx.annotation.StringRes
import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.layout.Arrangement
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
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.SideEffect
import androidx.compose.runtime.getValue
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
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.testTag
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import androidx.compose.ui.window.DialogWindowProvider
import androidx.core.view.WindowCompat
import familyhub.app.R
import familyhub.app.model.ModuleFormModel
import familyhub.app.theme.FamilyHubTheme
import familyhub.app.ui.BarTitle
import familyhub.app.ui.CappedText
import familyhub.app.ui.HapticOnce
import familyhub.app.ui.family.CompactError
import familyhub.app.ui.family.ErrorDialog
import familyhub.app.ui.family.PlaceholderRows
import familyhub.app.ui.family.Section
import familyhub.app.ui.failure
import familyhub.app.ui.ownDirection
import familyhub.app.ui.services.UpdateAppView
import familyhub.hubkit.models.SetupFieldType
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
            form.isDirty -> asksDiscard = true
            else -> close()
        }
    }
    Dialog(
        onDismissRequest = attemptClose,
        properties = DialogProperties(usePlatformDefaultWidth = false, decorFitsSystemWindows = false, dismissOnClickOutside = false),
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
                        !form.saving && form.form != null && !form.pinsDropped && form.isDrawable && !form.needsIPhone && !onCamera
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
                !form.isDrawable -> UpdateAppView()
                // A field sealed to the person's own device: only an iPhone can fill it for now.
                form.needsIPhone -> RefusedView(
                    R.drawable.ic_lock, MaterialTheme.colorScheme.onSurfaceVariant, R.string.android_form_iphone_title,
                    R.string.android_form_iphone_text, "form.iphone",
                )
                scanField != null -> ScanLayout(form, scanField, submit) { FormFields(form, it) }
                else -> FormFields(form)
            }
        }
    }
}

/** Why the form is not drawn; nothing is sent. */
@Composable
private fun RefusedView(@DrawableRes icon: Int, tint: Color, @StringRes title: Int, @StringRes text: Int, tag: String) {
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
    // A new form opens on its first empty text field; a form being edited does not raise the keyboard.
    LaunchedEffect(keys) {
        if (!form.isEdit) {
            val first = fields.firstOrNull { it.type.isTyped && form.values[it.key].orEmpty().isEmpty() }
            first?.let { focus[it.key]?.requestFocus() }
        }
    }
    // A problem appeared: its field takes the focus and comes into view; one above the fields scrolls to the top.
    LaunchedEffect(form.problemCount) {
        val problem = form.problem ?: return@LaunchedEffect
        val field = fields.firstOrNull { it.key == problem.field }
        if (field == null) {
            scroll.animateScrollTo(0)
        } else {
            if (field.type.isTyped) focus[field.key]?.requestFocus()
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
        if (problem != null && problem.field == null) NoticeCard(R.drawable.ic_warning, problem.text, "form.problem")
        Section {
            val header = form.headerFields
            val skipped = header?.let { setOf(it.first.key, it.second.key) }.orEmpty()
            val last = fields.lastOrNull { it.type.isTyped }?.key
            if (header != null) {
                EmojiTitleRow(form, header.first, header.second, focus, views)
            }
            for (field in fields) {
                if (field.key in skipped) continue
                Column(Modifier.fillMaxWidth().bringIntoViewRequester(views.getValue(field.key))) {
                    FormFieldView(form, field, focus[field.key], last = field.key == last)
                }
            }
        }
        footer()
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
