package familyhub.app.ui.tabs

import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.relocation.BringIntoViewRequester
import androidx.compose.foundation.relocation.bringIntoViewRequester
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.ExposedDropdownMenu
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.ExposedDropdownMenuAnchorType
import androidx.compose.material3.ExposedDropdownMenuBox
import androidx.compose.material3.ExposedDropdownMenuDefaults
import androidx.compose.material3.FilterChip
import androidx.compose.material3.Icon
import androidx.compose.material3.LocalTextStyle
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.SegmentedButton
import androidx.compose.material3.SegmentedButtonDefaults
import androidx.compose.material3.SingleChoiceSegmentedButtonRow
import androidx.compose.material3.Text
import androidx.compose.material3.TextField
import androidx.compose.material3.TextFieldDefaults
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.error as errorSemantics
import androidx.compose.ui.semantics.hideFromAccessibility
import androidx.compose.ui.semantics.hintText
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.testTag
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import familyhub.app.R
import familyhub.app.model.ModuleFormModel
import familyhub.app.theme.FamilyHubTheme
import familyhub.app.ui.CappedText
import familyhub.app.ui.isLargeText
import familyhub.app.ui.ownDirection
import familyhub.app.ui.services.FieldRow
import familyhub.app.ui.services.FieldSpec
import familyhub.app.ui.services.spoken
import familyhub.hubkit.models.SetupFieldType
import familyhub.hubkit.tabs.FormEmoji
import familyhub.hubkit.tabs.FormField
import familyhub.hubkit.tabs.FormOption

// One field of a module's form: a text, a password, a sealed value, a date-time and a textarea are the setup form's
// [FieldRow]; an emoji, a choice and people are drawn here (`RichField` and `EmojiTile` of `ModuleFormSheet.swift`,
// family-hub v1.16.0).

/** The most the emoji and its tile grow. */
private const val EMOJI_SCALE = 1.5f

/** The error of [field]: the module's sentence about it, else that its value is too long. */
@Composable
private fun errorOf(form: ModuleFormModel, field: FormField): String? {
    val problem = form.problem
    return when {
        problem != null && problem.field == field.key -> problem.text
        field.key in form.tooLong -> stringResource(R.string.setup_sealed_long)
        else -> null
    }
}

@Composable
internal fun FormFieldView(form: ModuleFormModel, field: FormField, focus: FocusRequester?, last: Boolean) {
    // The scan layout has its own way to the camera, under its field.
    val camera = LocalQrCamera.current
    val context = LocalContext.current
    val focusManager = LocalFocusManager.current
    val scan = if (field.scansQR && form.scanField == null && camera.isAvailable(context)) {
        {
            focusManager.clearFocus()
            form.scanningKey = field.key
        }
    } else {
        null
    }
    val error = errorOf(form, field)
    when (field.type) {
        SetupFieldType.Emoji -> Titled(form, field, error, labelSpeaks = false) { EmojiInput(form, field, error) }
        SetupFieldType.Choice -> {
            // A menu is one element and says all of it; the segments are several, so their label does.
            val menu = isMenu(form.options(field))
            Titled(form, field, error, labelSpeaks = !menu) { ChoiceInput(form, field, error) }
        }
        SetupFieldType.People -> Titled(form, field, error, labelSpeaks = true) { PeopleInput(form, field) }
        // A field that became another kind of field is a new input: the old one's undo history holds what was in it.
        else -> key(field.type, field.seal, field.pins) {
            val asked = form.sealedPrompt(field)
            val wipes = form.wipeCount
            FieldRow(
                field = FieldSpec(
                    key = field.key,
                    label = form.label(field),
                    type = field.type,
                    required = field.required || asked == ModuleFormModel.SealedPrompt.Required,
                    // A receiver's code is only what the person scans or types: no autofill for it.
                    autocomplete = if (field.pinsReceiver) null else field.autocomplete,
                    sealedToDevice = field.sealsToDevice,
                    // An address the person changed is where the opened login and password go now.
                    help = if (form.urlChanged(field)) stringResource(R.string.ios_forms_prefill_url_changed) else form.help(field),
                    pins = field.pinsReceiver,
                    forcedMask = form.forcesMask(field),
                    prompt = when (asked) {
                        ModuleFormModel.SealedPrompt.Required -> stringResource(R.string.ios_forms_placeholder_required)
                        ModuleFormModel.SealedPrompt.Unchanged -> stringResource(R.string.ios_forms_prefill_unchanged)
                        null -> null
                    },
                    covered = form.covered,
                ),
                value = form.values[field.key].orEmpty(),
                onValueChange = { form.type(field, it, wipes) },
                error = error,
                focus = focus,
                last = last,
                onScan = scan,
            )
        }
    }
}

/**
 * The emoji tile and the title field side by side, at the top of a form that starts with the two; one under another at
 * the large sizes, where the title needs the row's width (the `AdaptiveHStack` of `EmojiTitleHeader`).
 */
@OptIn(ExperimentalFoundationApi::class)
@Composable
internal fun EmojiTitleRow(
    form: ModuleFormModel,
    emoji: FormField,
    title: FormField,
    focus: Map<String, FocusRequester>,
    views: Map<String, BringIntoViewRequester>,
) {
    val emojiError = errorOf(form, emoji)
    val tile: @Composable () -> Unit = {
        Column(Modifier.padding(start = 16.dp, top = 8.dp).bringIntoViewRequester(views.getValue(emoji.key))) {
            EmojiInput(form, emoji, emojiError)
        }
    }
    val name: @Composable (Modifier) -> Unit = { modifier ->
        Column(modifier.bringIntoViewRequester(views.getValue(title.key))) {
            FormFieldView(form, title, focus[title.key], last = false)
        }
    }
    val problem: @Composable (Modifier) -> Unit = { modifier ->
        emojiError?.let { FieldError(it, modifier.padding(horizontal = 16.dp)) }
    }
    Column(Modifier.fillMaxWidth()) {
        if (isLargeText()) {
            tile()
            problem(Modifier.padding(top = 6.dp))
            name(Modifier.fillMaxWidth())
        } else {
            Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.Top) {
                tile()
                name(Modifier.weight(1f))
            }
            // Under the whole row: beside the tile a long sentence would leave the title no width.
            problem(Modifier)
        }
    }
}

/** A field's problem, read out when it appears: these fields take no focus. */
@Composable
private fun FieldError(text: String, modifier: Modifier = Modifier) {
    Text(
        text,
        modifier = modifier.semantics { liveRegion = LiveRegionMode.Polite },
        style = MaterialTheme.typography.bodySmall.ownDirection(),
        color = FamilyHubTheme.colors.dangerText,
    )
}

/**
 * The label, the input, then the problem and the help line. With [labelSpeaks] a screen reader gets the problem and the
 * help with the label; without it the input says all three.
 */
@Composable
private fun Titled(form: ModuleFormModel, field: FormField, error: String?, labelSpeaks: Boolean, input: @Composable () -> Unit) {
    val label = form.label(field)
    val help = form.help(field)
    Column(Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 8.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
        Text(
            label,
            modifier = Modifier.semantics {
                if (labelSpeaks) contentDescription = spoken(label, error, help) else hideFromAccessibility()
            },
            style = MaterialTheme.typography.labelLarge.ownDirection(),
            color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
        input()
        if (error != null) FieldError(error)
        help?.let {
            Text(
                it,
                modifier = Modifier.semantics { hideFromAccessibility() },
                style = MaterialTheme.typography.bodySmall.ownDirection(),
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
        }
    }
}

/** One emoji, typed with the keyboard's emoji page: what is not an emoji is not taken. */
@Composable
private fun EmojiInput(form: ModuleFormModel, field: FormField, error: String?) {
    val value = form.values[field.key].orEmpty()
    val about = spoken(form.label(field), form.help(field))
    // The tile grows with the text up to where the title still has its room beside it.
    val scale = LocalDensity.current.fontScale.coerceIn(1f, EMOJI_SCALE)
    CappedText(EMOJI_SCALE) {
        TextField(
            value = value,
            onValueChange = { form.type(field, FormEmoji.pick(value, it)) },
            modifier = Modifier.width(72.dp * scale).semantics {
                testTag = "field.${field.key}"
                hintText = about
                if (error != null) errorSemantics(error)
            },
            textStyle = MaterialTheme.typography.headlineMedium.copy(textAlign = TextAlign.Center),
            singleLine = true,
            keyboardOptions = KeyboardOptions(imeAction = ImeAction.Done),
            colors = TextFieldDefaults.colors(
                focusedContainerColor = FamilyHubTheme.colors.surface3,
                unfocusedContainerColor = FamilyHubTheme.colors.surface3,
            ),
        )
    }
}

private fun FormOption.title(): String = emoji?.let { "$it $label" } ?: label

/** More than 3 options do not fit segments; neither do the words of any at the large sizes. */
@Composable
private fun isMenu(options: List<FormOption>): Boolean = options.size > 3 || isLargeText()

/** Up to 3 options a segmented control, more (and any at the large sizes) a menu; an optional choice can be taken back. */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun ChoiceInput(form: ModuleFormModel, field: FormField, error: String?) {
    val options = form.options(field)
    val value = form.values[field.key].orEmpty()
    val label = form.label(field)
    if (!isMenu(options)) {
        SingleChoiceSegmentedButtonRow(Modifier.fillMaxWidth().semantics { testTag = "field.${field.key}" }) {
            options.forEachIndexed { index, option ->
                val chosen = option.id == value
                SegmentedButton(
                    selected = chosen,
                    onClick = { form.type(field, if (chosen && !field.required) "" else option.id) },
                    shape = SegmentedButtonDefaults.itemShape(index, options.size),
                ) { Text(option.title(), style = LocalTextStyle.current.ownDirection()) }
            }
        }
        return
    }
    var open by remember { mutableStateOf(false) }
    val chosenTitle = options.firstOrNull { it.id == value }?.title().orEmpty()
    val about = spoken(label, chosenTitle, error, form.help(field))
    ExposedDropdownMenuBox(expanded = open, onExpandedChange = { open = it }) {
        TextField(
            value = chosenTitle,
            onValueChange = {},
            readOnly = true,
            textStyle = LocalTextStyle.current.ownDirection(),
            modifier = Modifier.fillMaxWidth().menuAnchor(ExposedDropdownMenuAnchorType.PrimaryNotEditable).semantics {
                testTag = "field.${field.key}"
                contentDescription = about
            },
            trailingIcon = { ExposedDropdownMenuDefaults.TrailingIcon(open) },
            colors = ExposedDropdownMenuDefaults.textFieldColors(
                focusedContainerColor = FamilyHubTheme.colors.surface3,
                unfocusedContainerColor = FamilyHubTheme.colors.surface3,
            ),
        )
        ExposedDropdownMenu(expanded = open, onDismissRequest = { open = false }) {
            val choices = if (field.required) options else listOf(FormOption("", "–")) + options
            choices.forEach { option ->
                DropdownMenuItem(
                    text = { Text(option.title(), style = LocalTextStyle.current.ownDirection()) },
                    onClick = {
                        form.type(field, option.id)
                        open = false
                    },
                )
            }
        }
    }
}

/** People as chips with their circle; a chosen one is tinted and checked. */
@Composable
private fun PeopleInput(form: ModuleFormModel, field: FormField) {
    val chosen = form.chosen(field)
    FlowRow(
        horizontalArrangement = Arrangement.spacedBy(8.dp),
        // At the large sizes a chip is taller than its touch target, which otherwise keeps the rows apart.
        verticalArrangement = if (isLargeText()) Arrangement.spacedBy(8.dp) else Arrangement.Top,
    ) {
        form.options(field).forEach { option ->
            val on = option.id in chosen
            FilterChip(
                selected = on,
                onClick = { form.toggle(option.id, field) },
                label = { Text(option.label, style = LocalTextStyle.current.ownDirection()) },
                modifier = Modifier.semantics { testTag = "people.${field.key}.${option.id}" },
                leadingIcon = { PersonCircle(option.displayInitial, option.colorIndex, 24.dp) },
                trailingIcon = if (on) {
                    { Icon(painterResource(R.drawable.ic_check), contentDescription = null) }
                } else {
                    null
                },
            )
        }
    }
}
