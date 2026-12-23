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
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.SegmentedButton
import androidx.compose.material3.SegmentedButtonDefaults
import androidx.compose.material3.SingleChoiceSegmentedButtonRow
import androidx.compose.material3.Text
import androidx.compose.material3.TextField
import androidx.compose.material3.TextFieldDefaults
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.testTag
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import familyhub.app.R
import familyhub.app.model.ModuleFormModel
import familyhub.app.theme.FamilyHubTheme
import familyhub.app.ui.family.AvatarTile
import familyhub.app.ui.services.FieldRow
import familyhub.app.ui.services.FieldSpec
import familyhub.hubkit.models.SetupFieldType
import familyhub.hubkit.tabs.FormEmoji
import familyhub.hubkit.tabs.FormField
import familyhub.hubkit.tabs.FormOption

// One field of a module's form: a text, a password, a sealed value, a date-time and a textarea are the setup form's
// [FieldRow]; an emoji, a choice and people are drawn here (`RichField` and `EmojiTile` of `ModuleFormSheet.swift`,
// family-hub v1.16.0).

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
    val error = errorOf(form, field)
    when (field.type) {
        SetupFieldType.Emoji -> Titled(form, field, error) { EmojiInput(form, field) }
        SetupFieldType.Choice -> Titled(form, field, error) { ChoiceInput(form, field) }
        SetupFieldType.People -> Titled(form, field, error) { PeopleInput(form, field) }
        else -> FieldRow(
            field = FieldSpec(
                key = field.key,
                label = form.label(field),
                type = field.type,
                required = field.required,
                // A receiver's code is only what the person scans or types: no autofill for it.
                autocomplete = if (field.pinsReceiver) null else field.autocomplete,
                help = form.help(field),
                pins = field.pinsReceiver,
            ),
            value = form.values[field.key].orEmpty(),
            onValueChange = { form.type(field.key, it) },
            error = error,
            focus = focus,
            last = last,
        )
    }
}

/** The emoji tile and the title field side by side, at the top of a form that starts with the two. */
@OptIn(ExperimentalFoundationApi::class)
@Composable
internal fun EmojiTitleRow(
    form: ModuleFormModel,
    emoji: FormField,
    title: FormField,
    focus: Map<String, FocusRequester>,
    views: Map<String, BringIntoViewRequester>,
) {
    Column(Modifier.fillMaxWidth()) {
        Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.Top) {
            Column(Modifier.padding(start = 16.dp, top = 8.dp).bringIntoViewRequester(views.getValue(emoji.key))) {
                EmojiInput(form, emoji)
            }
            Column(Modifier.weight(1f).bringIntoViewRequester(views.getValue(title.key))) {
                FormFieldView(form, title, focus[title.key], last = false)
            }
        }
        // Under the whole row: beside the tile a long sentence would leave the title no width.
        errorOf(form, emoji)?.let { FieldError(it, Modifier.padding(horizontal = 16.dp)) }
    }
}

/** A field's problem, read out when it appears: these fields take no focus. */
@Composable
private fun FieldError(text: String, modifier: Modifier = Modifier) {
    Text(
        text,
        modifier = modifier.semantics { liveRegion = LiveRegionMode.Polite },
        style = MaterialTheme.typography.bodySmall,
        color = FamilyHubTheme.colors.dangerText,
    )
}

/** The label, the input, then the problem and the help line. */
@Composable
private fun Titled(form: ModuleFormModel, field: FormField, error: String?, input: @Composable () -> Unit) {
    Column(Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 8.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
        Text(form.label(field), style = MaterialTheme.typography.labelLarge, color = MaterialTheme.colorScheme.onSurfaceVariant)
        input()
        if (error != null) FieldError(error)
        form.help(field)?.let {
            Text(it, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
        }
    }
}

/** One emoji, typed with the keyboard's emoji page: what is not an emoji is not taken. */
@Composable
private fun EmojiInput(form: ModuleFormModel, field: FormField) {
    val value = form.values[field.key].orEmpty()
    val label = form.label(field)
    TextField(
        value = value,
        onValueChange = { form.type(field.key, FormEmoji.pick(value, it)) },
        modifier = Modifier.width(72.dp).semantics {
            testTag = "field.${field.key}"
            contentDescription = label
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

private fun FormOption.title(): String = emoji?.let { "$it $label" } ?: label

/** Up to 3 options a segmented control, more a menu; an optional choice can be taken back. */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun ChoiceInput(form: ModuleFormModel, field: FormField) {
    val options = form.options(field)
    val value = form.values[field.key].orEmpty()
    val label = form.label(field)
    if (options.size <= 3) {
        SingleChoiceSegmentedButtonRow(Modifier.fillMaxWidth().semantics { testTag = "field.${field.key}" }) {
            options.forEachIndexed { index, option ->
                val chosen = option.id == value
                SegmentedButton(
                    selected = chosen,
                    onClick = { form.type(field.key, if (chosen && !field.required) "" else option.id) },
                    shape = SegmentedButtonDefaults.itemShape(index, options.size),
                ) { Text(option.title()) }
            }
        }
        return
    }
    var open by remember { mutableStateOf(false) }
    ExposedDropdownMenuBox(expanded = open, onExpandedChange = { open = it }) {
        TextField(
            value = options.firstOrNull { it.id == value }?.title().orEmpty(),
            onValueChange = {},
            readOnly = true,
            modifier = Modifier.fillMaxWidth().menuAnchor(ExposedDropdownMenuAnchorType.PrimaryNotEditable).semantics {
                testTag = "field.${field.key}"
                contentDescription = label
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
                    text = { Text(option.title()) },
                    onClick = {
                        form.type(field.key, option.id)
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
    FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        form.options(field).forEach { option ->
            val on = option.id in chosen
            FilterChip(
                selected = on,
                onClick = { form.toggle(option.id, field) },
                label = { Text(option.label) },
                modifier = Modifier.semantics { testTag = "people.${field.key}.${option.id}" },
                leadingIcon = { AvatarTile(option.id, option.initial ?: option.label, colorIndex = null, size = 24.dp) },
                trailingIcon = if (on) {
                    { Icon(painterResource(R.drawable.ic_check), contentDescription = null) }
                } else {
                    null
                },
            )
        }
    }
}
