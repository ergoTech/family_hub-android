package familyhub.hubkit.tabs

import familyhub.hubkit.confirm.DeviceKeyring
import familyhub.hubkit.confirm.OpenedBundle
import familyhub.hubkit.confirm.SealedPrefill
import familyhub.hubkit.icons.PeoplePalette
import familyhub.hubkit.models.LocalizedText
import familyhub.hubkit.models.SealKey
import familyhub.hubkit.models.SetupFieldType

// A module's forms (`fh:docs/CONTRACT.md`, "Forms", family-hub v1.16.0): an action of its tab names one
// (`TabAction.form`), the app reads it from the hub (`GET /api/account/modules/{id}/forms/{form}`, the manifest's form
// with the module's key, prefill and notice), draws it natively and sends the values back; the module answers like an
// action (`fh:ios/HubKit/Sources/HubKit/Tabs/FormModels.swift`). Fields sealed to the device and the sealed prefill:
// family-hub v1.23.0.

/**
 * `GET /api/account/modules/{id}/forms/{form}`: the manifest's form, every text per language, merged with the module's
 * state for the action that opened it.
 */
data class ModuleForm(
    val id: String,
    val title: LocalizedText,
    val description: LocalizedText? = null,
    /** The submit button's label; null: the app's own "Save". */
    val submit: LocalizedText? = null,
    val fields: List<FormField>,
    /** The module's key for the form's sealed fields, while it has one. */
    val key: SealKey? = null,
    /** The module's plain text above the fields, already in the language asked for. */
    val notice: String? = null,
    /** The keys a bundle of this form may be sealed to; null from a hub that predates such forms. */
    val device: FormDevice? = null,
    /** The bundle the module stores for the row being edited: this phone may open it ([SealedPrefill]). Never sent. */
    val bundle: FormBundle? = null,
) {
    /**
     * Every field is one this app draws ([FieldRule]), and the field keys are unique and of the key form: otherwise the
     * form says "Update the app" and sends nothing.
     */
    val isDrawable: Boolean get() = hasValidKeys && fields.all { FieldRule.isDrawableInForm(it.type, it.seal) }

    /**
     * Every field key is of the key form and no two fields share one ([FieldRule.validKeys]). With a shared key a value
     * typed or opened into one field would be sent under the other: a secret sealed to the device in the clear.
     */
    val hasValidKeys: Boolean get() = FieldRule.validKeys(fields.map { it.key })

    /** The form has a field sealed to the person's own device: only this phone's own key may take its values. */
    val sealsToDevice: Boolean get() = fields.any { it.sealsToDevice }

    /**
     * The keys of the fields sealed to the device: a value under one of them never goes in the request's `values`, nor is it
     * bound as text, whatever other field shares the key.
     */
    val deviceFieldKeys: Set<String> get() = fields.filter { it.sealsToDevice }.map { it.key }.toSet()

    /** The keys of the `pins: receiver` fields. */
    val pinsFieldKeys: Set<String> get() = fields.filter { it.pinsReceiver }.map { it.key }.toSet()

    /**
     * The parts of a submission's bundle (`fh:docs/CONTRACT.md`, "Sealed to the device") from what is in the fields: the
     * values of the fields sealed to the device that have one, and every text field that has one, bound in.
     */
    fun bundleParts(values: Map<String, String>): OpenedBundle {
        val device = deviceFieldKeys
        fun filled(keys: Collection<String>) = keys.associateWith { values[it].orEmpty() }.filterValues { it.isNotEmpty() }
        return OpenedBundle(
            values = filled(device),
            bound = filled(fields.filter { it.type == SetupFieldType.Text && it.key !in device }.map { it.key }),
        )
    }

    /** The form's field with `pins: receiver` (at most one is allowed; the first is taken). */
    val pinsField: FormField? get() = fields.firstOrNull { it.pinsReceiver }

    /**
     * The scan layout (`fh:docs/DESIGN.md` 8.9, a generic rule with no flag): a form whose only field is a required
     * `text` field with `scan: qr` opens on the camera, and a recognised code submits by itself. Null for any other form.
     */
    val scanLayoutField: FormField? get() = fields.singleOrNull()?.takeIf { it.required && it.scansQR }
}

/** `device` of a form: the ids of the key agreement keys of the person's phones on this hub, none while no phone has keys. */
data class FormDevice(val agree: List<String>)

/** `bundle` of a form: a stored bundle ([value]) and the [form] whose submission it is. */
data class FormBundle(val form: String, val value: String)

/** A field of a module's form: a setup field without `step` and `set`, with the module's prefill. */
data class FormField(
    val key: String,
    val label: LocalizedText,
    val type: SetupFieldType,
    val required: Boolean = false,
    /** An autofill hint, one of [Autocomplete.tokens]; null: none. */
    val autocomplete: String? = null,
    /** The module's prefill; never of a `secret` or `sealed` field. */
    val value: String? = null,
    /** As of a setup field, and also `device` (forms only). */
    val seal: String? = null,
    /** `qr` on a `text` field: a client may offer its camera next to it ([scansQR]). */
    val scan: String? = null,
    /** `receiver` on a `text` field: a fingerprint of a receiver the person is pairing. */
    val pins: String? = null,
    /** The options of a `choice` or `people` field for this opening, labels already in the language asked for. */
    val options: List<FormOption> = emptyList(),
    /** One line of plain text under the input, per language. */
    val help: LocalizedText? = null,
) {
    /** A `text` field with `scan: qr`. */
    val scansQR: Boolean get() = type == SetupFieldType.Text && scan == SCAN_QR

    /** A `text` field with `pins: receiver`: never prefilled and no autofill. */
    val pinsReceiver: Boolean get() = type == SetupFieldType.Text && pins == PINS_RECEIVER

    /** A `sealed` field with `seal: device`: its value goes only into a bundle sealed to the person's own device. */
    val sealsToDevice: Boolean get() = type == SetupFieldType.Sealed && seal == FieldRule.DEVICE_SEAL

    private companion object {
        const val SCAN_QR = "qr"
        const val PINS_RECEIVER = "receiver"
    }
}

/** An option of a `choice` or `people` field; for a `people` field it is a person. */
data class FormOption(
    val id: String,
    val label: String,
    val emoji: String? = null,
    val initial: String? = null,
    val me: Boolean = false,
    /** Of a person of the family: the palette index the hub gives them; null: by the hash of [id] ([colorIndex]). */
    val color: Int? = null,
) {
    /** The letter in a person's circle. */
    val displayInitial: String get() = PeoplePalette.initial(initial, label)

    /** The index into [PeoplePalette.entries]. */
    val colorIndex: Int get() = PeoplePalette.index(id, color)
}

/**
 * The body of `POST /api/account/modules/{id}/forms/{form}`: the values (sealed ones only sealed) and the action that
 * opened the form (`section` and `row` "" for a document action).
 *
 * @param bundle the values of the fields sealed to the device, sealed ([DeviceKeyring.sealBundle]); none of those fields is
 *   in [values]. Null or "": no such field has a value, and nothing is sent for them.
 */
data class FormRequest(val values: Map<String, String>, val opener: TabActionRequest, val bundle: String? = null)

/**
 * The value of an `emoji` field (`contract.ValidEmoji`, `fh:pkg/contract/tab_parse.go`): "" or one emoji of at most 16
 * UTF-8 bytes, with no ASCII, control or bidirectional characters.
 */
object FormEmoji {
    private const val MAX_BYTES = 16

    private val bidiControls = setOf(0x061C, 0x200E, 0x200F) + (0x202A..0x202E) + (0x2066..0x2069)

    /** "", or a string the hub takes that holds a pictograph (letters of other scripts pass the hub, not this app). */
    fun isValid(value: String): Boolean {
        if (value.isEmpty()) return true
        if (value.toByteArray(Charsets.UTF_8).size > MAX_BYTES) return false
        var pictograph = false
        var i = 0
        while (i < value.length) {
            val c = value.codePointAt(i)
            i += Character.charCount(c)
            if (c < 0x80 || Character.isISOControl(c) || c == 0xFFFD || c in bidiControls) return false
            if (c in 0x1F000..0x1FAFF || Character.getType(c) == Character.OTHER_SYMBOL.toInt()) pictograph = true
        }
        return pictograph
    }

    /**
     * The value after the person typed [typed] into a field that held [old]: the last emoji typed, "" once everything is
     * erased, and [old] when what was typed is not one.
     */
    fun pick(old: String, typed: String): String {
        if (typed.isEmpty()) return ""
        // The new characters may be anywhere (the cursor may stand before the old emoji): the newest cluster wins.
        val clusters = graphemes(typed).filter { it.isNotEmpty() && isValid(it) }
        return clusters.lastOrNull { it != old } ?: clusters.lastOrNull() ?: old
    }
}
