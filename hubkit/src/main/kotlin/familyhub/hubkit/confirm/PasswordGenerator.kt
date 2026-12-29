package familyhub.hubkit.confirm

import java.security.SecureRandom

// The phone's password generator for a mint (docs/CONTRACT.md "Minting a bundle", Go's `confirm.Generate`), byte for byte
// as Go makes it from the same random stream: docs/snippets/generate-vector.json proves it. Every character is drawn
// uniformly (rejection sampling, no modulo bias); the site's constraints and the class check only reject whole
// candidates, so a lying module or hub can shorten a value down to the floor, never choose it.
//
// Ported from ios/HubKit/Sources/HubKit/Confirm/PasswordGenerator.swift (family-hub v1.23.0). The pattern's check is
// [SitePattern], where iOS's is `NSRegularExpression`.

/** Where the generator's random bytes come from, one at a time: 0 to 255. */
fun interface RandomSource {
    fun nextByte(): Int
}

/** The platform's [SecureRandom] through a small buffer; every byte is overwritten once it is handed out. */
class SystemRandomSource(private val random: SecureRandom = SecureRandom()) : RandomSource {
    private val buffer = ByteArray(64)
    private var index = buffer.size

    override fun nextByte(): Int {
        if (index == buffer.size) {
            random.nextBytes(buffer)
            index = 0
        }
        val byte = buffer[index].toInt() and 0xFF
        buffer[index++] = 0
        return byte
    }
}

/**
 * The rule cannot be met: the floor, `min` and `max` leave no length, the symbol set is unknown, no candidate passed in
 * [GenerateRule.MAX_TRIES], or the pattern took too long. The phone answers `failed`/`rules`.
 */
class PasswordRulesException : Exception("rules")

/** Go's `GenerateLength` and `Generate`. */
object PasswordGenerator {
    private const val LOWER = "abcdefghijklmnopqrstuvwxyz"
    private const val UPPER = "ABCDEFGHIJKLMNOPQRSTUVWXYZ"
    private const val DIGIT = "0123456789"
    private const val SYMBOL = "!#$%&*+-=?@^_"

    /** `basic` puts a dash at every place that ends a group of this many. */
    private const val GROUP = 7

    /** The alphabets by their names in Go's vector. */
    val alphabets: Map<String, String> = mapOf("lower" to LOWER, "upper" to UPPER, "digit" to DIGIT, "symbol" to SYMBOL)

    /**
     * How long the value will be: the length asked for, raised to the floor (12, or the site's `max` when it is lower,
     * never under 8) and the site's `min`, capped at the site's `max` (else 64). Whether an item may carry the rule is
     * the mint's check ([ConfirmMint.allows]), as in Go.
     *
     * @throws PasswordRulesException when no length is left.
     */
    fun length(rule: GenerateRule): Int {
        val floor = if (rule.max > 0) {
            maxOf(GenerateRule.MIN_LENGTH, minOf(GenerateRule.FLOOR, rule.max))
        } else {
            GenerateRule.FLOOR
        }
        val low = maxOf(floor, rule.min)
        val high = if (rule.max > 0) rule.max else GenerateRule.MAX_LENGTH
        if (low > high) throw PasswordRulesException()
        return rule.length.coerceIn(low, high)
    }

    /**
     * A value under [rule] from [random]: the first of up to [GenerateRule.MAX_TRIES] uniformly random candidates that
     * holds a lower and an upper case letter and a digit (and a symbol for `extended`), no run longer than the rule
     * allows, and matches the rule's pattern, when it has one this phone can read. Once [expired] is true, a candidate
     * that still needs the pattern's check is a [PasswordRulesException] too: a page's pattern must not hang the phone.
     *
     * What [random] throws passes through.
     */
    fun generate(rule: GenerateRule, random: RandomSource, expired: () -> Boolean = { false }): String {
        val basic = rule.symbols == GenerateRule.BASIC
        val extended = rule.symbols == GenerateRule.EXTENDED
        if (!basic && !extended && rule.symbols != GenerateRule.NONE) throw PasswordRulesException()
        val alphabet = LOWER + UPPER + DIGIT + if (extended) SYMBOL else ""
        val pattern = SitePattern.read(rule.pattern)
        val value = CharArray(length(rule))
        try {
            repeat(GenerateRule.MAX_TRIES) {
                for (i in value.indices) {
                    val dash = basic && i % GROUP == GROUP - 1 && i != value.lastIndex
                    value[i] = if (dash) '-' else alphabet[pick(alphabet.length, random)]
                }
                if (!holdsClasses(value, extended) || !runsFit(value, rule.maxConsecutive)) return@repeat
                val candidate = String(value)
                if (pattern != null) {
                    if (expired()) throw PasswordRulesException()
                    if (!pattern.matches(candidate, expired)) return@repeat
                }
                return candidate
            }
        } finally {
            value.fill('\u0000')
        }
        throw PasswordRulesException()
    }

    /** A uniform index below [count]: bytes of `256 - 256 mod count` and above are skipped. */
    internal fun pick(count: Int, random: RandomSource): Int {
        val limit = 256 - 256 % count
        while (true) {
            val byte = random.nextByte()
            if (byte < limit) return byte % count
        }
    }

    internal fun holdsClasses(value: CharArray, symbol: Boolean): Boolean =
        listOf(LOWER, UPPER, DIGIT).all { set -> value.any { it in set } } && (!symbol || value.any { it in SYMBOL })

    /** No run of one character is longer than [max] (0: no limit). */
    private fun runsFit(value: CharArray, max: Int): Boolean {
        if (max == 0) return true
        var run = 0
        for (i in value.indices) {
            run = if (i > 0 && value[i] == value[i - 1]) run + 1 else 1
            if (run > max) return false
        }
        return true
    }
}
