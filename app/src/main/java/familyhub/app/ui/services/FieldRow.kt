package familyhub.app.ui.services

import androidx.compose.foundation.background
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.DatePicker
import androidx.compose.material3.DatePickerDialog
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LocalTextStyle
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TextField
import androidx.compose.material3.TextFieldDefaults
import androidx.compose.material3.TimePicker
import androidx.compose.material3.rememberDatePickerState
import androidx.compose.material3.rememberTimePickerState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.ReadOnlyComposable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.autofill.ContentDataType
import androidx.compose.ui.autofill.ContentType
import androidx.compose.ui.autofill.FillableData
import androidx.compose.ui.autofill.createFromText
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.lerp
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.SemanticsPropertyReceiver
import androidx.compose.ui.semantics.contentDataType
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.contentType
import androidx.compose.ui.semantics.error as errorSemantics
import androidx.compose.ui.semantics.fillableData
import androidx.compose.ui.semantics.hintText
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.hideFromAccessibility
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.onFillData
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
import familyhub.app.ui.CappedText
import familyhub.app.ui.ownDirection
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
     * weakened field is never drawn at all). It takes no part in the system's autofill ([leaveAutofill]).
     */
    val sealedToDevice: Boolean = false,
    /** The module's help line in the app's language (a form's or a setup's `help`): under the input, and read with it. */
    val help: String? = null,
    /** A receiver's code (`pins: receiver`): typed in capitals, with no autofill. */
    val pins: Boolean = false,
    /** Drawn in dots whatever its autofill hint says: it holds an opened value this phone first drew so. */
    val forcedMask: Boolean = false,
    /** What the empty input says, in place of its hint's prompt; null: that one. */
    val prompt: String? = null,
    /** The app is not in front: a value the person had shown is in dots again. */
    val covered: Boolean = false,
) {
    /** Dots and a show button ([Autocomplete.isSecureEntry]). */
    val isSecure: Boolean get() = forcedMask || Autocomplete.isSecureEntry(type, autocomplete)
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

/**
 * Takes an input out of the system's autofill. To give it no content type is not enough: Compose gives an input with a
 * password keyboard one by itself, and puts the text of every input into what it hands the autofill service once any field of
 * the screen asks for it. Each of these is set over Compose's own.
 */
private fun SemanticsPropertyReceiver.leaveAutofill() {
    // No session starts here, and no change of the text is told.
    contentDataType = ContentDataType.None
    contentType = ContentType("")
    // What the service reads in place of the text, and takes for a save.
    FillableData.createFromText("")?.let { fillableData = it }
    onFillData { false }
}

/** What a screen reader says of a field, one part a line. */
internal fun spoken(vararg parts: String?): String = parts.filterNot { it.isNullOrEmpty() }.joinToString("\n")

/**
 * The secondary words inside a field's box: the label colour moved a step towards the text colour, as on that fill the
 * accessibility check finds it short of the contrast of small text.
 */
@Composable
@ReadOnlyComposable
internal fun onFieldBox(): Color = lerp(MaterialTheme.colorScheme.onSurfaceVariant, MaterialTheme.colorScheme.onSurface, 0.15f)

/** The start of the next hour in [zone]: the picker's first value. */
internal fun nextHour(now: Instant = Instant.now(), zone: ZoneId): Instant =
    now.atZone(zone).truncatedTo(ChronoUnit.HOURS).plusHours(1).toInstant()

/**
 * One field: its label and the "optional" badge, the input by type in a visible box with a prompt (text; a password in
 * dots with a show button; a date and time in the person's time zone), its autofill hint, and its problem. The whole row
 * takes a tap into the input. A screen reader gets the label, the badge, the problem and the help with the input.
 *
 * @param error the field's problem; null shows none. The module's help line stays under it.
 * @param focus asks for the input's focus; null for a field that is never focused from outside.
 * @param last the last field of its form: its keyboard says «Done», the others' «Next».
 * @param zone the person's time zone, where a date and time is shown and picked.
 * @param onScan opens the camera that fills a `scan: qr` text field; null: no button.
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
    onScan: (() -> Unit)? = null,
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
        val device = field.type == SetupFieldType.Sealed && field.sealedToDevice
        val optional = if (field.required) null else stringResource(R.string.common_optional)
        val deviceLabel = if (device) stringResource(R.string.ios_tabs_form_sealed_device_label) else null
        // Where a sealed value without a help line of its own goes.
        val sealedHint = if (field.help == null && error == null && field.type == SetupFieldType.Sealed && !device) {
            stringResource(R.string.setup_sealed_hint)
        } else {
            null
        }
        // That an empty field keeps its saved value is otherwise only in the placeholder.
        val kept = if (field.isSet && value.isEmpty()) stringResource(R.string.setup_placeholder_set) else null
        val asked = if (value.isEmpty()) field.prompt else null
        val about = spoken(field.label, optional, deviceLabel, kept, asked, field.help ?: sealedHint)
        // The badge takes the next line when the label leaves it no room.
        FlowRow(horizontalArrangement = Arrangement.spacedBy(6.dp), itemVerticalAlignment = Alignment.CenterVertically) {
            Text(
                field.label,
                // The input says it.
                modifier = Modifier.semantics { hideFromAccessibility() },
                style = MaterialTheme.typography.labelLarge.ownDirection(),
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
            if (device) {
                Icon(
                    painterResource(R.drawable.ic_lock),
                    contentDescription = deviceLabel,
                    modifier = Modifier.size(16.dp).semantics {
                        testTag = "field.${field.key}.device"
                        hideFromAccessibility()
                    },
                    tint = FamilyHubTheme.colors.successText,
                )
            }
            if (optional != null) {
                Text(
                    optional,
                    modifier = Modifier
                        .background(FamilyHubTheme.colors.surface3, RoundedCornerShape(50))
                        .padding(horizontal = 6.dp, vertical = 2.dp)
                        .semantics { hideFromAccessibility() },
                    style = MaterialTheme.typography.labelSmall,
                    color = onFieldBox(),
                )
            }
        }
        if (field.type == SetupFieldType.Datetime) {
            DatetimeInput(field, value, onValueChange, zone, about, error)
        } else {
            TextInput(field, value, onValueChange, about, error, focus, last, onScan)
        }
        if (error != null) {
            Text(
                error,
                modifier = Modifier.semantics { liveRegion = LiveRegionMode.Polite },
                style = MaterialTheme.typography.bodySmall.ownDirection(),
                color = FamilyHubTheme.colors.dangerText,
            )
        }
        if (field.help != null) {
            Text(
                field.help,
                // The input says the line itself, so it is not read twice.
                modifier = Modifier.semantics {
                    testTag = "field.${field.key}.help"
                    hideFromAccessibility()
                },
                style = MaterialTheme.typography.bodySmall.ownDirection(),
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
        } else if (sealedHint != null) {
            Row(
                Modifier.semantics(mergeDescendants = true) { hideFromAccessibility() },
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(6.dp),
            ) {
                Icon(
                    painterResource(R.drawable.ic_lock),
                    contentDescription = null,
                    modifier = Modifier.size(14.dp),
                    tint = MaterialTheme.colorScheme.onSurfaceVariant,
                )
                Text(
                    sealedHint,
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
    about: String,
    error: String?,
    focus: FocusRequester?,
    last: Boolean,
    onScan: (() -> Unit)?,
) {
    // A value sealed to the device is in dots again after a rotation, and once the app was not in front.
    var shows by if (field.sealedToDevice) {
        remember(field.key, field.covered) { mutableStateOf(false) }
    } else {
        rememberSaveable(field.key) { mutableStateOf(false) }
    }
    val secure = field.isSecure
    val hidden = secure && !shows
    val prompt = when {
        field.isSet -> stringResource(R.string.setup_placeholder_set)
        field.prompt != null -> field.prompt
        else -> when (Autocomplete.prompt(field.autocomplete)) {
            // It offers saved passwords: a field sealed to the device has none to offer.
            Autocomplete.Prompt.PASSWORDS ->
                if (field.sealedToDevice) null else stringResource(R.string.ios_tabs_form_field_prompt_passwords)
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
                // The label above the box and the help under it are separate texts: a screen reader says them as the
                // input's hint, after what is typed (a content description would be said instead of it).
                hintText = about
                if (error != null) errorSemantics(error)
                if (field.sealedToDevice) leaveAutofill() else if (contentType != null) this.contentType = contentType
            },
        textStyle = LocalTextStyle.current.ownDirection(),
        placeholder = prompt?.let { { Text(it, style = LocalTextStyle.current.ownDirection()) } },
        singleLine = !multiline,
        minLines = if (multiline) 3 else 1,
        maxLines = if (multiline) 8 else 1,
        isError = error != null,
        visualTransformation = if (hidden) PasswordVisualTransformation() else VisualTransformation.None,
        keyboardOptions = KeyboardOptions(
            capitalization = when {
                field.pins -> KeyboardCapitalization.Characters
                multiline -> KeyboardCapitalization.Sentences
                else -> KeyboardCapitalization.None
            },
            autoCorrectEnabled = multiline,
            keyboardType = when {
                field.pins -> KeyboardType.Ascii
                field.forcedMask -> KeyboardType.Password
                else -> AutofillHint.keyboard(field.autocomplete, secure)
            },
            // A multi-line field keeps the keyboard's new-line key.
            imeAction = if (multiline) ImeAction.Default else if (last) ImeAction.Done else ImeAction.Next,
        ),
        trailingIcon = if (secure) {
            {
                IconButton(onClick = { shows = !shows }) {
                    val action = stringResource(if (shows) R.string.common_hide else R.string.common_show)
                    Icon(
                        painterResource(if (shows) R.drawable.ic_visibility_off else R.drawable.ic_visibility),
                        // With the field's name: a form may have several secrets.
                        contentDescription = "$action, ${field.label}",
                    )
                }
            }
        } else if (onScan != null) {
            {
                IconButton(onClick = onScan, modifier = Modifier.semantics { testTag = "field.${field.key}.scan" }) {
                    Icon(
                        painterResource(R.drawable.ic_qr_scan),
                        contentDescription = "${stringResource(R.string.ios_scan_title)}, ${field.label}",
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
            focusedPlaceholderColor = onFieldBox(),
            unfocusedPlaceholderColor = onFieldBox(),
            errorPlaceholderColor = onFieldBox(),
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
private fun DatetimeInput(
    field: FieldSpec,
    value: String,
    onValueChange: (String) -> Unit,
    zone: ZoneId,
    about: String,
    error: String?,
) {
    val moment = FormDatetime.parse(value)
    var picking by remember(field.key) { mutableStateOf<Picking?>(null) }

    // The button says the field and its value together.
    fun tag(shown: String) = Modifier.semantics {
        testTag = "field.${field.key}"
        contentDescription = spoken(shown, about, error)
    }
    if (moment == null) {
        val choose = stringResource(R.string.ios_tabs_form_datetime_choose)
        TextButton(
            onClick = { onValueChange(FormDatetime.format(nextHour(zone = zone), zone)) },
            modifier = tag(choose),
        ) {
            Icon(painterResource(R.drawable.ic_clock), contentDescription = null, modifier = Modifier.size(18.dp))
            // The button's description says it already.
            Text(choose, modifier = Modifier.padding(start = 8.dp).semantics { hideFromAccessibility() })
        }
        return
    }
    val local = moment.atZone(zone).toLocalDateTime()
    val shown = DateTimeFormatter.ofLocalizedDateTime(FormatStyle.MEDIUM, FormatStyle.SHORT).format(local)
    Row(verticalAlignment = Alignment.CenterVertically) {
        // The value wraps and leaves the clear button its place.
        TextButton(onClick = { picking = Picking.Date }, modifier = tag(shown).weight(1f, fill = false)) {
            Text(shown, modifier = Modifier.semantics { hideFromAccessibility() })
        }
        if (!field.required) {
            IconButton(onClick = { onValueChange("") }) {
                val clear = stringResource(R.string.ios_tabs_form_datetime_clear)
                Icon(painterResource(R.drawable.ic_close), contentDescription = "$clear, ${field.label}")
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
                // The dial has one size, so its numbers run into each other when they grow far; a short screen scrolls.
                text = { Box(Modifier.verticalScroll(rememberScrollState())) { CappedText { TimePicker(state) } } },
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
