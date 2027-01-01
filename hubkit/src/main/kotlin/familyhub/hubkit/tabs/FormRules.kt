package familyhub.hubkit.tabs

import familyhub.hubkit.models.SetupField
import familyhub.hubkit.models.SetupFieldType
import java.time.DateTimeException
import java.time.Instant
import java.time.LocalDateTime
import java.time.ZoneId
import java.time.ZoneOffset

// The rules every field of a module's own form follows, in a service's setup and in a module form alike
// (`fh:ios/HubKit/Sources/HubKit/Tabs/FormModels.swift`: `FieldRule`, `Autocomplete`, `FormDatetime`; family-hub
// v1.11.0, docs/CONTRACT.md "Field types").

/**
 * The client rule of the contract ("What a client does not know, it does not draw"): a form, or a setup step, is drawn
 * only when this app knows every field's `type` and every `seal` given. Otherwise it says "Update the app" and sends
 * nothing, so a value meant for somewhere else (the person's own device, say) is never sealed to the module or sent in
 * the clear.
 */
object FieldRule {
    /** The `seal` values this app knows for a setup field: absent, or "module" (the module's key, as `Sealed` does). */
    val knownSeals: Set<String> = setOf("module")

    /** `seal: device`: a form's sealed field sealed to the person's own device (never a setup field's). */
    const val DEVICE_SEAL = "device"

    private val formOnly: Set<SetupFieldType> =
        setOf(SetupFieldType.Textarea, SetupFieldType.Emoji, SetupFieldType.Choice, SetupFieldType.People)

    /** A field of a setup step: the form-only types are not drawn there. */
    fun isDrawable(type: SetupFieldType, seal: String?): Boolean =
        type !in formOnly && isKnown(type, seal)

    /**
     * A field of a module's form: every known type but a setup's `code`, and also a `sealed` one with `seal: device` (forms
     * only). A form with a `code` field breaks the contract, so it is drawn as one of a newer contract.
     */
    fun isDrawableInForm(type: SetupFieldType, seal: String?): Boolean =
        (type == SetupFieldType.Sealed && seal == DEVICE_SEAL) || (type != SetupFieldType.Code && isKnown(type, seal))

    private fun isKnown(type: SetupFieldType, seal: String?): Boolean =
        type !is SetupFieldType.Other && (seal == null || seal in knownSeals)

    /** Every field of a setup step is one this app draws, and their keys are unique and of the key form. */
    fun isDrawable(fields: List<SetupField>): Boolean = validKeys(fields.map { it.key }) && fields.all { isDrawable(it.type, it.seal) }

    private val keyForm = Regex("^[a-z][a-z0-9_]{0,31}$")

    /**
     * Every key is of the key form `^[a-z][a-z0-9_]{0,31}$` (the manifest's) and no two are the same. With a key two
     * fields share, a value typed into one would be sent under the other. Reference: `fh:docs/CONTRACT.md` (v1.16.0), "Forms".
     */
    fun validKeys(keys: List<String>): Boolean = keys.all { keyForm.matches(it) } && keys.toSet().size == keys.size
}

/**
 * The autofill hints a field may carry (`contract.AutocompleteTokens`, `docs/snippets/autocomplete.json`; a test keeps
 * them equal). A token this app does not know gets no autofill hint.
 */
object Autocomplete {
    /** Every token the contract knows. */
    val tokens: Set<String> = setOf(
        "address-level2", "bday", "country-name", "current-password", "email", "family-name", "given-name", "name",
        "new-password", "one-time-code", "organization", "postal-code", "street-address", "tel", "url", "username",
    )

    /** The tokens of a password: such a field is drawn as dots whatever its type. */
    val passwordTokens: Set<String> = setOf("current-password", "new-password", "one-time-code")

    /**
     * Whether a field is entered as dots, with a show button: a field with a password token, and a `secret` or `sealed`
     * field without a token of another kind (`username`, `email`, `tel`, `url`, `name`...). A sealed login is still
     * sealed on send, but it is typed as plain visible text.
     */
    fun isSecureEntry(type: SetupFieldType, autocomplete: String?): Boolean {
        if (autocomplete != null && autocomplete in passwordTokens) return true
        if (type != SetupFieldType.Secret && type != SetupFieldType.Sealed) return false
        return autocomplete == null || autocomplete !in tokens
    }

    /** What an empty text-like field shows inside its input, by its token. */
    enum class Prompt {
        /** A login or a password: it may be typed or picked from the person's saved passwords. */
        PASSWORDS,

        /** An address: the shape of one. */
        URL,
    }

    /** The prompt of a field with this token; null for any other (or none). */
    fun prompt(autocomplete: String?): Prompt? = when (autocomplete) {
        "username", "email", "tel", "current-password", "new-password" -> Prompt.PASSWORDS
        "url" -> Prompt.URL
        else -> null
    }

    /**
     * The text a `url` field sends: trimmed, and with `https://` in front when it names no scheme (`ipko.pl` becomes
     * `https://ipko.pl`; a value with `://` is left as it is, the module judges it). Any other field, and an empty value,
     * come back unchanged. Applied before sealing or binding, so that what the phone binds and what the module stores
     * are the same text.
     */
    fun normalized(value: String, type: SetupFieldType, autocomplete: String?): String {
        if (autocomplete != "url" || type == SetupFieldType.Datetime) return value
        val text = value.trim { it.isWhitespace() }
        if (text.isEmpty()) return value
        return if (hasScheme(text)) text else "https://$text"
    }

    /** `scheme://` at the start (RFC 3986's scheme syntax). */
    private fun hasScheme(text: String): Boolean {
        val end = text.indexOf("://")
        if (end <= 0 || !text[0].isAsciiLetter()) return false
        return text.substring(0, end).all { it.isAsciiLetter() || it in '0'..'9' || it == '+' || it == '-' || it == '.' }
    }

    private fun Char.isAsciiLetter(): Boolean = this in 'a'..'z' || this in 'A'..'Z'
}

/**
 * The value of a `datetime` field (`contract.ParseDatetime`): an RFC 3339 date-time with its UTC offset, the seconds
 * optional, no fraction of a second, e.g. "2026-12-12T09:00:00+01:00", "2026-12-12T09:00+01:00" or "2026-12-12T08:00Z".
 * The app shows it in the person's time zone and writes what they pick with that zone's offset at that moment.
 */
object FormDatetime {
    /**
     * The moment a value names, null for anything that is not such a date-time (or out of range: February 30, hour 24,
     * an offset past ±23:59).
     */
    fun parse(value: String): Instant? {
        val b = value.toByteArray(Charsets.UTF_8)

        fun digits(at: Int, count: Int): Int? {
            if (at + count > b.size) return null
            var n = 0
            for (i in at until at + count) {
                val d = b[i] - '0'.code.toByte()
                if (d !in 0..9) return null
                n = n * 10 + d
            }
            return n
        }

        fun at(i: Int, c: Char): Boolean = i < b.size && b[i] == c.code.toByte()

        val year = digits(0, 4)
        val month = if (at(4, '-')) digits(5, 2) else null
        val day = if (at(7, '-')) digits(8, 2) else null
        val hour = if (at(10, 'T')) digits(11, 2) else null
        val minute = if (at(13, ':')) digits(14, 2) else null
        if (year == null || month == null || day == null || hour == null || minute == null) return null
        var i = 16
        var second = 0
        if (at(i, ':')) {
            second = digits(i + 1, 2) ?: return null
            i += 3
        }
        val offset: Int
        if (at(i, 'Z') && i + 1 == b.size) {
            offset = 0
        } else if ((at(i, '+') || at(i, '-')) && i + 6 == b.size && at(i + 3, ':')) {
            val oh = digits(i + 1, 2)
            val om = digits(i + 4, 2)
            if (oh == null || om == null || oh > 23 || om > 59) return null
            offset = (oh * 3600 + om * 60) * (if (at(i, '-')) -1 else 1)
        } else {
            return null
        }
        if (month !in 1..12 || hour > 23 || minute > 59 || second > 59) return null
        return try {
            // LocalDateTime refuses a day that does not exist (February 30) instead of rolling it over.
            LocalDateTime.of(year, month, day, hour, minute, second).toInstant(ZoneOffset.ofTotalSeconds(offset))
        } catch (_: DateTimeException) {
            null
        }
    }

    /**
     * [moment] as the value of a `datetime` field in [zone]: "2026-12-12T09:00:00+01:00", the offset the zone has at that
     * moment ("+00:00" for UTC, as the web writes it). Fractions of a second are dropped.
     */
    fun format(moment: Instant, zone: ZoneId): String {
        val offset = zone.rules.getOffset(moment).totalSeconds
        val local = LocalDateTime.ofEpochSecond(moment.epochSecond, 0, ZoneOffset.ofTotalSeconds(offset))
        val abs = kotlin.math.abs(offset)
        fun pad(n: Int, width: Int = 2) = n.toString().padStart(width, '0')
        return "${pad(local.year, 4)}-${pad(local.monthValue)}-${pad(local.dayOfMonth)}T" +
            "${pad(local.hour)}:${pad(local.minute)}:${pad(local.second)}" +
            "${if (offset < 0) "-" else "+"}${pad(abs / 3600)}:${pad(abs % 3600 / 60)}"
    }
}
