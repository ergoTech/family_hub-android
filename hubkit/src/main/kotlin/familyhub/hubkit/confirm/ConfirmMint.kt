package familyhub.hubkit.confirm

// Minting a bundle (docs/CONTRACT.md "Minting a bundle"): a confirmation that asks the phone to make values (a site's
// password) and seal them as a new bundle, instead of opening a stored one.
//
// Ported from `GenerateRule` and `ConfirmMint` of ios/HubKit/Sources/HubKit/Confirm/ConfirmModels.swift (family-hub
// v1.23.0).

/** How one value of a mint is made (`contract.GenerateRule`); 0 is no limit. [PasswordGenerator] follows it. */
data class GenerateRule(
    val length: Int,
    /** [NONE], [BASIC] or [EXTENDED]. */
    val symbols: String,
    val min: Int = 0,
    val max: Int = 0,
    /** The longest run of one character. */
    val maxConsecutive: Int = 0,
    /** The site's HTML `pattern`, or "". */
    val pattern: String = "",
) {
    /** An item may carry it. */
    internal val isValid: Boolean
        get() = length in MIN_LENGTH..MAX_LENGTH && symbols in listOf(NONE, BASIC, EXTENDED) &&
            min in 0..MAX_LENGTH && (max == 0 || max in MIN_LENGTH..MAX_LENGTH && min <= max) &&
            maxConsecutive in 0..MAX_CONSECUTIVE && pattern.length <= MAX_PATTERN && isPrintable(pattern)

    companion object {
        /** Letters and digits. */
        const val NONE = "none"

        /** Letters and digits with a dash at every seventh place. */
        const val BASIC = "basic"

        /** Letters, digits and symbols. */
        const val EXTENDED = "extended"

        const val MIN_LENGTH = 8
        const val MAX_LENGTH = 64

        /** The shortest value the phone makes, unless the site allows no such length. */
        const val FLOOR = 12

        /** How many candidates are tried. */
        const val MAX_TRIES = 1000

        internal const val MAX_PATTERN = 512
        internal const val MAX_CONSECUTIVE = 9
    }
}

/** Values for the phone to make and seal as a new bundle of the form [form] (`mint`). */
data class ConfirmMint(
    val form: String,
    /** Field key → a value that is given: the sheet shows each in full. */
    val values: Map<String, String> = emptyMap(),
    /** Field key → how its value is made. */
    val generate: Map<String, GenerateRule>,
    /** Text field key → the value bound into the bundle. */
    val bound: Map<String, String> = emptyMap(),
    /** Who gets the same values in an envelope, if anyone. */
    val receiver: ConfirmReceiver? = null,
    /** The module's own, with a receiver only: the phone copies it into the envelope. */
    val context: String = "",
) {
    /** The phone's own copy of the hub's rules for the [item] this mint is in (Go's `confirm.CheckItem`). */
    fun allows(item: ConfirmItem): Boolean {
        val keys = values.keys + generate.keys + bound.keys
        return item.requires == "device" && item.bundle == null && item.trust == null &&
            (keys + form).all(DeviceBundle::isKey) && keys.size == values.size + generate.size + bound.size &&
            values.size <= MAX_VALUES && generate.size in 1..MAX_GENERATE && bound.size <= MAX_BOUND &&
            (values.values + bound.values).all(::isClean) && generate.values.all { it.isValid } &&
            context.length <= MAX_CONTEXT && isPrintable(context) &&
            (if (receiver == null) context.isEmpty() else isReceiver(receiver))
    }

    companion object {
        /** What a registration lists under `confirm_features` when the app can mint. */
        const val FEATURE = "mint"

        internal const val MAX_VALUES = 8
        internal const val MAX_BOUND = 8
        internal const val MAX_GENERATE = 2

        /** Bytes of one given or bound value. */
        internal const val MAX_VALUE = 512
        internal const val MAX_CONTEXT = 1024

        private val receiverId = Regex("[A-Za-z0-9._:-]{1,64}")
        private val nonce = Regex("[A-Za-z0-9._:-]{0,64}")

        /** 1 to [MAX_VALUE] bytes of clean text, not blank. */
        private fun isClean(text: String): Boolean {
            val size = try {
                ConfirmFormat.utf8(text).size
            } catch (_: ConfirmException) {
                return false
            }
            return size in 1..MAX_VALUE && ConfirmCrypto.isCleanText(text)
        }

        private fun isReceiver(receiver: ConfirmReceiver): Boolean = try {
            receiverId.matches(receiver.id) && nonce.matches(receiver.keyNonce) && receiver.keyExp > 0 &&
                ConfirmCrypto.isCleanName(receiver.name) &&
                !ConfirmFormat.decodeKey(receiver.identity).contentEquals(ConfirmFormat.decodeKey(receiver.key)) &&
                ConfirmFormat.decode(receiver.keySig)?.size == ConfirmFormat.SIGNATURE_LENGTH
        } catch (_: ConfirmException) {
            false
        }
    }
}

/** Printable ASCII only. */
private fun isPrintable(text: String): Boolean = text.all { it in ' '..'~' }
