package familyhub.app.ui.services

import androidx.compose.foundation.background
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.DatePicker
import androidx.compose.material3.DatePickerDialog
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TextField
import androidx.compose.material3.TextFieldDefaults
import androidx.compose.material3.TimePicker
import androidx.compose.material3.rememberDatePickerState
import androidx.compose.material3.rememberTimePickerState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.autofill.ContentType
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.contentType
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.hideFromAccessibility
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.testTag
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.KeyboardCapitalization
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.text.input.VisualTransformation
import androidx.compose.ui.unit.dp
import familyhub.app.R
import familyhub.app.theme.FamilyHubTheme
import familyhub.hubkit.models.SetupFieldType
import familyhub.hubkit.tabs.Autocomplete
import familyhub.hubkit.tabs.FormDatetime
import java.time.Instant
import java.time.LocalDate
import java.time.LocalDateTime
import java.time.ZoneId
import java.time.ZoneOffset
import java.time.format.DateTimeFormatter
import java.time.format.FormatStyle
import java.time.temporal.ChronoUnit

// One field of a module's own form, drawn the same way in a service's setup page and in a module form's page
// (`fh:docs/CONTRACT.md`, "Field types"; `FieldRow.swift` of `fh:ios/FamilyHub/UI/Services/`, family-hub v1.11.0): its
// label and the "optional" badge, the input by type, its autofill hint, and under it its problem and the module's help
// line (or, sealed without one, the app's hint); a field sealed to the device has a small lock beside its label.

/** What a field row needs to know of a setup field or a form field. */
data class FieldSpec(
    val key: String,
    /** The label in the app's language (the key when the manifest gives none). */
    val label: String,
    val type: SetupFieldType,
    val required: Boolean,
    /** An autofill hint of [Autocomplete.tokens]. */
    val autocomplete: String?,
    /** The service keeps a value for it (setup only): the placeholder says so. */
    val isSet: Boolean = false,
    /**
     * A form's `sealed` field with `seal: device`: a small lock sits beside its label, which no other field ever shows (a
     * weakened field is never drawn at all).
     */
    val sealedToDevice: Boolean = false,
    /** The module's help line in the app's language (a form's or a setup's `help`): under the input, and read with it. */
    val help: String? = null,
    /** A receiver's code (`pins: receiver`): typed in capitals, with no autofill. */
    val pins: Boolean = false,
) {
    /** Dots and a show button ([Autocomplete.isSecureEntry]). */
    val isSecure: Boolean get() = Autocomplete.isSecureEntry(type, autocomplete)
}

/** The autofill hints as Android's autofill content types: a password manager fills a `username` and a `current-password` field in one go. */
internal object AutofillHint {
    /** The content type of an autofill token; null for none, for a token this app does not know, or one Android has no type for. */
    fun contentType(token: String?): ContentType? = when (token) {
        "address-level2" -> ContentType.AddressLocality
        "bday" -> ContentType.BirthDateFull
        "country-name" -> ContentType.AddressCountry
        "current-password" -> ContentType.Password
        "email" -> ContentType.EmailAddress
        "family-name" -> ContentType.PersonLastName
        "given-name" -> ContentType.PersonFirstName
        "name" -> ContentType.PersonFullName
        "new-password" -> ContentType.NewPassword
        "one-time-code" -> ContentType.SmsOtpCode
        "postal-code" -> ContentType.PostalCode
        "street-address" -> ContentType.AddressStreet
        "tel" -> ContentType.PhoneNumber
        "username" -> ContentType.Username
        else -> null
    }

    /** The keyboard a text field with this hint shows; [secure] fields type a password. */
    fun keyboard(token: String?, secure: Boolean): KeyboardType = when {
        token == "url" -> KeyboardType.Uri
        token == "email" -> KeyboardType.Email
        token == "tel" -> KeyboardType.Phone
        secure -> KeyboardType.Password
        else -> KeyboardType.Text
    }
}

/** The start of the next hour in [zone]: the picker's first value. */
internal fun nextHour(now: Instant = Instant.now(), zone: ZoneId): Instant =
    now.atZone(zone).truncatedTo(ChronoUnit.HOURS).plusHours(1).toInstant()

/**
 * One field: its label and the "optional" badge, the input by type in a visible box with a prompt (text; a password in
 * dots with a show button; a date and time in the person's time zone), its autofill hint, and its problem. The whole row
 * takes a tap into the input.
 *
 * @param error the field's problem; null shows none. The module's help line stays under it.
 * @param focus asks for the input's focus; null for a field that is never focused from outside.
 * @param last the last field of its form: its keyboard says «Done», the others' «Next».
 * @param zone the person's time zone, where a date and time is shown and picked.
 */
@Composable
fun FieldRow(
    field: FieldSpec,
    value: String,
    onValueChange: (String) -> Unit,
    modifier: Modifier = Modifier,
    error: String? = null,
    focus: FocusRequester? = null,
    last: Boolean = false,
    zone: ZoneId = ZoneId.systemDefault(),
) {
    Column(
        modifier
            .fillMaxWidth()
            // The whole row is the tap area (its label, its box, the space around them), not only the text in the box.
            .then(
                if (focus != null && field.type != SetupFieldType.Datetime) {
                    Modifier.pointerInput(focus) { detectTapGestures { focus.requestFocus() } }
                } else {
                    Modifier
                },
            )
            .padding(horizontal = 16.dp, vertical = 8.dp),
        verticalArrangement = Arrangement.spacedBy(6.dp),
    ) {
        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(6.dp)) {
            Text(field.label, style = MaterialTheme.typography.labelLarge, color = MaterialTheme.colorScheme.onSurfaceVariant)
            if (field.type == SetupFieldType.Sealed && field.sealedToDevice) {
                Icon(
                    painterResource(R.drawable.ic_lock),
                    contentDescription = stringResource(R.string.ios_tabs_form_sealed_device_label),
                    modifier = Modifier.size(16.dp).semantics { testTag = "field.${field.key}.device" },
                    tint = FamilyHubTheme.colors.successText,
                )
            }
            if (!field.required) {
                Text(
                    stringResource(R.string.common_optional),
                    modifier = Modifier
                        .background(FamilyHubTheme.colors.surface3, RoundedCornerShape(50))
                        .padding(horizontal = 6.dp, vertical = 2.dp),
                    style = MaterialTheme.typography.labelSmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
        }
        if (field.type == SetupFieldType.Datetime) {
            DatetimeInput(field, value, onValueChange, zone)
        } else {
            TextInput(field, value, onValueChange, error != null, focus, last)
        }
        if (error != null) {
            Text(
                error,
                modifier = Modifier.semantics { liveRegion = LiveRegionMode.Polite },
                style = MaterialTheme.typography.bodySmall,
                color = FamilyHubTheme.colors.dangerText,
            )
        }
        if (field.help != null) {
            Text(
                field.help,
                // A typed input says the line itself, so it is not read twice; a date-time's button does not.
                modifier = Modifier.semantics {
                    testTag = "field.${field.key}.help"
                    if (field.type != SetupFieldType.Datetime) hideFromAccessibility()
                },
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
        } else if (error == null && field.type == SetupFieldType.Sealed && !field.sealedToDevice) {
            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                Icon(
                    painterResource(R.drawable.ic_lock),
                    contentDescription = null,
                    modifier = Modifier.size(14.dp),
                    tint = MaterialTheme.colorScheme.onSurfaceVariant,
                )
                Text(
                    stringResource(R.string.setup_sealed_hint),
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
        }
    }
}

@Composable
private fun TextInput(
    field: FieldSpec,
    value: String,
    onValueChange: (String) -> Unit,
    isError: Boolean,
    focus: FocusRequester?,
    last: Boolean,
) {
    var shows by rememberSaveable(field.key) { mutableStateOf(false) }
    val secure = field.isSecure
    val hidden = secure && !shows
    val prompt = when {
        field.isSet -> stringResource(R.string.setup_placeholder_set)
        else -> when (Autocomplete.prompt(field.autocomplete)) {
            Autocomplete.Prompt.PASSWORDS -> stringResource(R.string.ios_tabs_form_field_prompt_passwords)
            Autocomplete.Prompt.URL -> "https://example.com"
            null -> null
        }
    }
    val contentType = if (field.pins) null else AutofillHint.contentType(field.autocomplete)
    val multiline = field.type == SetupFieldType.Textarea
    TextField(
        value = value,
        onValueChange = onValueChange,
        modifier = Modifier
            .fillMaxWidth()
            .then(if (focus != null) Modifier.focusRequester(focus) else Modifier)
            .semantics {
                testTag = "field.${field.key}"
                // The label above the box and the help under it are separate texts: a screen reader says both with the
                // input (Compose has no hint of its own for one).
                contentDescription = listOfNotNull(field.label, field.help).joinToString("\n")
                if (contentType != null) this.contentType = contentType
            },
        placeholder = prompt?.let { { Text(it) } },
        singleLine = !multiline,
        minLines = if (multiline) 3 else 1,
        maxLines = if (multiline) 8 else 1,
        isError = isError,
        visualTransformation = if (hidden) PasswordVisualTransformation() else VisualTransformation.None,
        keyboardOptions = KeyboardOptions(
            capitalization = when {
                field.pins -> KeyboardCapitalization.Characters
                multiline -> KeyboardCapitalization.Sentences
                else -> KeyboardCapitalization.None
            },
            autoCorrectEnabled = multiline,
            keyboardType = if (field.pins) KeyboardType.Ascii else AutofillHint.keyboard(field.autocomplete, secure),
            // A multi-line field keeps the keyboard's new-line key.
            imeAction = if (multiline) ImeAction.Default else if (last) ImeAction.Done else ImeAction.Next,
        ),
        trailingIcon = if (secure) {
            {
                IconButton(onClick = { shows = !shows }) {
                    Icon(
                        painterResource(if (shows) R.drawable.ic_visibility_off else R.drawable.ic_visibility),
                        contentDescription = stringResource(if (shows) R.string.common_hide else R.string.common_show),
                    )
                }
            }
        } else {
            null
        },
        shape = RoundedCornerShape(10.dp),
        colors = TextFieldDefaults.colors(
            focusedContainerColor = FamilyHubTheme.colors.surface3,
            unfocusedContainerColor = FamilyHubTheme.colors.surface3,
            errorContainerColor = FamilyHubTheme.colors.surface3,
        ),
    )
}

/**
 * A date-time: a button with the value in the person's time zone once there is one (the module's prefill, or the next
 * full hour after «Choose date and time»), which opens the date and the time pickers, and a way back to no value when the
 * field may stay empty. The value is RFC 3339 with the zone's offset at the moment picked ([FormDatetime]).
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun DatetimeInput(field: FieldSpec, value: String, onValueChange: (String) -> Unit, zone: ZoneId) {
    val moment = FormDatetime.parse(value)
    var picking by remember(field.key) { mutableStateOf<Picking?>(null) }
    val tag = Modifier.semantics { testTag = "field.${field.key}" }
    if (moment == null) {
        TextButton(
            onClick = { onValueChange(FormDatetime.format(nextHour(zone = zone), zone)) },
            modifier = tag,
        ) {
            Icon(painterResource(R.drawable.ic_clock), contentDescription = null, modifier = Modifier.size(18.dp))
            Text(stringResource(R.string.ios_tabs_form_datetime_choose), modifier = Modifier.padding(start = 8.dp))
        }
        return
    }
    val local = moment.atZone(zone).toLocalDateTime()
    Row(verticalAlignment = Alignment.CenterVertically) {
        TextButton(onClick = { picking = Picking.Date }, modifier = tag) {
            Text(DateTimeFormatter.ofLocalizedDateTime(FormatStyle.MEDIUM, FormatStyle.SHORT).format(local))
        }
        if (!field.required) {
            IconButton(onClick = { onValueChange("") }) {
                Icon(painterResource(R.drawable.ic_close), contentDescription = stringResource(R.string.ios_tabs_form_datetime_clear))
            }
        }
    }
    when (picking) {
        Picking.Date -> {
            val state = rememberDatePickerState(initialSelectedDateMillis = local.toLocalDate().atStartOfDay(ZoneOffset.UTC).toInstant().toEpochMilli())
            DatePickerDialog(
                onDismissRequest = { picking = null },
                confirmButton = {
                    TextButton(onClick = { picking = Picking.Time(state.selectedDateMillis?.let { dateOf(it) } ?: local.toLocalDate()) }) {
                        Text(stringResource(R.string.common_next))
                    }
                },
                dismissButton = { TextButton(onClick = { picking = null }) { Text(stringResource(R.string.common_cancel)) } },
            ) { DatePicker(state) }
        }
        is Picking.Time -> {
            val day = (picking as Picking.Time).day
            val state = rememberTimePickerState(initialHour = local.hour, initialMinute = local.minute, is24Hour = true)
            AlertDialog(
                onDismissRequest = { picking = null },
                text = { TimePicker(state) },
                confirmButton = {
                    TextButton(
                        onClick = {
                            val picked = LocalDateTime.of(day, java.time.LocalTime.of(state.hour, state.minute)).atZone(zone).toInstant()
                            onValueChange(FormDatetime.format(picked, zone))
                            picking = null
                        },
                    ) { Text(stringResource(R.string.common_done)) }
                },
                dismissButton = { TextButton(onClick = { picking = null }) { Text(stringResource(R.string.common_cancel)) } },
            )
        }
        null -> Unit
    }
}

private fun dateOf(utcMillis: Long): LocalDate = Instant.ofEpochMilli(utcMillis).atZone(ZoneOffset.UTC).toLocalDate()

/** Which picker of a date-time field is open. */
private sealed interface Picking {
    data object Date : Picking

    data class Time(val day: LocalDate) : Picking
}
