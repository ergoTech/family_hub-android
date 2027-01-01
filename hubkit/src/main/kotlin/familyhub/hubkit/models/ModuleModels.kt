package familyhub.hubkit.models

/**
 * A text a module's manifest gives per language (`{"uk": …, "en": …}`), or one plain string
 * (`fh:ios/HubKit/Sources/HubKit/Models/ModuleModels.swift`, `LocalizedText`, family-hub v1.11.0).
 */
data class LocalizedText(
    /** Language code → text; a plain string is stored under "". */
    val values: Map<String, String>,
) {
    /**
     * The text in [language]: that language, else English (the contract asks for it in every label), else any (the first by
     * key, so the pick is stable). A plain string is used as is. "" when there is none.
     */
    fun text(language: String): String {
        values[""]?.let { return it }
        return values[language] ?: values["en"] ?: values.keys.minOrNull()?.let { values[it] } ?: ""
    }

    companion object {
        /** A plain string, the same in every language. */
        fun plain(text: String) = LocalizedText(mapOf("" to text))
    }
}

/** A step of a stepped setup form, with the static note above its fields. */
data class SetupStep(val id: String, val note: LocalizedText? = null)

/**
 * A setup or form field's type (`fh:docs/CONTRACT.md`, "Field types"). A type of a newer contract reads as [Other]: a
 * client draws no form or setup step that has one.
 */
sealed interface SetupFieldType {
    /** The type as the contract writes it. */
    val wire: String

    data object Text : SetupFieldType { override val wire = "text" }

    data object Secret : SetupFieldType { override val wire = "secret" }

    /** Encrypted on the device to the module's key ([SetupState.key]). */
    data object Sealed : SetupFieldType { override val wire = "sealed" }

    /** A date and time, sent as RFC 3339 with the UTC offset; form fields only. */
    data object Datetime : SetupFieldType { override val wire = "datetime" }

    /** A multi-line text; form fields only, as the three below. */
    data object Textarea : SetupFieldType { override val wire = "textarea" }

    /** One emoji. */
    data object Emoji : SetupFieldType { override val wire = "emoji" }

    /** One option id. */
    data object Choice : SetupFieldType { override val wire = "choice" }

    /** Option ids joined by ",". */
    data object People : SetupFieldType { override val wire = "people" }

    /**
     * A short code the module shows at a setup step (its value in [SetupState.codes]), e.g. one the person types on another
     * device: read-only, never sent back. Setup fields of a stepped setup only, never a form's (`contract.FieldCode`,
     * `fh:docs/CONTRACT.md`, "Setup codes").
     */
    data object Code : SetupFieldType { override val wire = "code" }

    /** A type this app does not know, as the hub wrote it. */
    data class Other(override val wire: String) : SetupFieldType

    companion object {
        fun fromWire(wire: String): SetupFieldType = when (wire) {
            "text" -> Text
            "secret" -> Secret
            "sealed" -> Sealed
            "datetime" -> Datetime
            "textarea" -> Textarea
            "emoji" -> Emoji
            "choice" -> Choice
            "people" -> People
            "code" -> Code
            else -> Other(wire)
        }
    }
}

/** A field of a module's setup form, and whether it holds a value (never the value). */
data class SetupField(
    val key: String,
    val label: LocalizedText,
    val type: SetupFieldType,
    val required: Boolean,
    /** The field holds a value on the hub. */
    val set: Boolean,
    /** The step the field belongs to, when the module declares steps. */
    val step: String? = null,
    /** An autofill hint (e.g. "username"); null: none. */
    val autocomplete: String? = null,
    /** Where a sealed value is sealed to: null or "module" (the module's key); any other value is a newer contract's. */
    val seal: String? = null,
    /** One line of plain text under the input, per language (`help`, family-hub v1.16.0); null: none. */
    val help: LocalizedText? = null,
)

/**
 * A module's public key for sealed fields (`contract.SealKey`): RSA 3072 as standard base64 of the DER
 * SubjectPublicKeyInfo. [Sealed][familyhub.hubkit.sealed.Sealed] checks it before it encrypts to it; [toSealKey] is the
 * form that takes.
 */
data class SealKey(
    /** 1-64 characters of `[A-Za-z0-9_-]`. */
    val kid: String,
    /** "RSA-OAEP-256". */
    val alg: String,
    /** Standard base64, padded, of the DER SubjectPublicKeyInfo. */
    val spki: String,
) {
    /** The same key as [familyhub.hubkit.sealed.Sealed] takes it; nothing is checked here. */
    fun toSealKey(): familyhub.hubkit.sealed.SealKey = familyhub.hubkit.sealed.SealKey(kid, alg, spki)
}

/** `GET` and `PUT /api/account/modules/{id}/setup`. */
data class SetupState(
    val fields: List<SetupField>,
    val configured: Boolean,
    /** The module's error code after a failed check, e.g. "invalid_credentials". */
    val error: String? = null,
    /** The step to show. */
    val step: String? = null,
    /** The key to seal the current step's sealed fields to. */
    val key: SealKey? = null,
    /** The manifest's note of [step]. */
    val note: LocalizedText? = null,
    /** The manifest's text of [error]. */
    val errorText: LocalizedText? = null,
    /**
     * The values of the current step's [SetupFieldType.Code] fields: key -> code (`codes`, family-hub v1.24.0). Shown,
     * never sent, logged or kept.
     */
    val codes: Map<String, String> = emptyMap(),
) {
    /** The code of the field [key] when it is one the app may show ([SetupCode.isValid]); null otherwise. */
    fun code(key: String): String? = codes[key]?.takeIf(SetupCode::isValid)
}

/** The rules of setup codes (`contract.SetupCodeMax`, `contract.SetupWaitSeconds`, `contract.ValidSetupCode`). */
object SetupCode {
    /** The most characters of a code. */
    const val MAX = 32

    /** How often the apps read the setup again while a step of only code fields is open. */
    const val WAIT_SECONDS = 3

    /** 1..[MAX] characters of A-Z, 0-9 and "-", starting and ending with a letter or digit. */
    fun isValid(code: String): Boolean {
        if (code.isEmpty() || code.length > MAX || code.first() == '-' || code.last() == '-') return false
        return code.all { it in 'A'..'Z' || it in '0'..'9' || it == '-' }
    }
}

/** `GET /api/account/modules/{id}/status`: the module's own view of the family's (or, personal, the viewer's) setup. */
data class ModuleStatus(
    val configured: Boolean,
    val healthy: Boolean,
    /** The module's short words for what is wrong (at most 200 bytes). */
    val detail: String? = null,
)
