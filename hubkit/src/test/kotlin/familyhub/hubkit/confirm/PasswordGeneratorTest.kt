package familyhub.hubkit.confirm

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Test

/** A known byte stream: running past its end throws, so a test that needs more bytes than it was given fails. */
internal class StreamRandom(private val bytes: List<Int>) : RandomSource {
    var used = 0
        private set

    override fun nextByte(): Int = bytes[used].also { used++ }
}

/**
 * The generator's length rule and algorithm, the cases of `PasswordGeneratorTests.swift`
 * (`fh:ios/HubKit/Tests/HubKitTests/Confirm`, family-hub v1.23.0), and the pattern reader, which is Android's own. Go's
 * vector is checked in :vectors.
 */
class PasswordGeneratorTest {
    private fun generate(rule: GenerateRule, random: RandomSource = SystemRandomSource(), expired: () -> Boolean = { false }) =
        PasswordGenerator.generate(rule, random, expired)

    @Test
    fun theLengthIsTheAskedOneWithinTheFloorAndTheSite() {
        for ((rule, length) in listOf(
            GenerateRule(20, "basic") to 20, GenerateRule(8, "basic") to 12, GenerateRule(11, "none") to 12,
            GenerateRule(20, "basic", max = 10) to 10, GenerateRule(8, "basic", max = 9) to 9,
            GenerateRule(8, "basic", max = 11) to 11, GenerateRule(8, "none", max = 8) to 8,
            GenerateRule(8, "basic", max = 30) to 12, GenerateRule(20, "none", max = 16) to 16,
            GenerateRule(20, "extended", min = 30) to 30, GenerateRule(64, "basic") to 64,
            GenerateRule(40, "basic", min = 12, max = 32) to 32, GenerateRule(8, "basic", min = 4, max = 12) to 12,
            GenerateRule(70, "basic") to 64,
        )) {
            assertEquals("$rule", length, PasswordGenerator.length(rule))
        }
    }

    @Test
    fun aRuleThatLeavesNoLengthOrNamesNoSymbolsIsRules() {
        for (rule in listOf(
            GenerateRule(20, "basic", min = 40, max = 30), GenerateRule(8, "none", min = 12, max = 10),
            GenerateRule(20, "basic", max = 7), GenerateRule(20, "basic", min = 65), GenerateRule(20, "emoji"),
        )) {
            assertThrows("$rule", PasswordRulesException::class.java) { generate(rule) }
        }
    }

    @Test
    fun basicPutsADashAtEverySeventhPlaceButTheLast() {
        for (length in listOf(12, 14, 20, 21, 64)) {
            val value = generate(GenerateRule(length, "basic"))
            assertEquals(length, value.length)
            for (i in value.indices) assertEquals("$value at $i", i % 7 == 6 && i != length - 1, value[i] == '-')
        }
    }

    @Test
    fun everyValueHoldsTheClassesAndOnlyItsAlphabet() {
        val letters = PasswordGenerator.alphabets.filterKeys { it != "symbol" }.values.joinToString("")
        val also = mapOf("none" to "", "basic" to "-", "extended" to PasswordGenerator.alphabets.getValue("symbol"))
        for ((symbols, more) in also) {
            repeat(200) {
                val value = generate(GenerateRule(12, symbols))
                assertTrue(value, PasswordGenerator.holdsClasses(value.toCharArray(), symbols == "extended"))
                assertTrue(value, value.all { it in letters + more })
            }
        }
    }

    @Test
    fun bytesAtTheTopAreSkippedWithoutBias() {
        val picks = listOf(248, 255, 0, 26, 52, 61, 62, 1, 27, 53, 2, 28, 54, 3)
        val random = StreamRandom(picks)
        assertEquals("aA09abB1cC2d", generate(GenerateRule(12, "none"), random))
        assertEquals(picks.size, random.used)
        assertEquals(224 % 75, PasswordGenerator.pick(75, StreamRandom(listOf(225, 250, 224))))
    }

    @Test
    fun aCandidateWithoutADigitOrWithALongRunIsRejectedAndTheNextTaken() {
        val good = listOf(0, 26, 52, 1, 27, 53, 2, 28, 54, 3, 29, 55)
        val random = StreamRandom(List(12) { 0 } + good)
        assertEquals("aA0bB1cC2dD3", generate(GenerateRule(12, "none"), random))
        assertEquals(24, random.used)

        val run = listOf(0, 0, 26, 52, 1, 27, 53, 2, 28, 54, 3, 29)
        assertEquals("aA0bB1cC2dD3", generate(GenerateRule(12, "none", maxConsecutive = 1), StreamRandom(run + good)))
        assertEquals("aaA0bB1cC2dD", generate(GenerateRule(12, "none", maxConsecutive = 2), StreamRandom(run)))
    }

    @Test
    fun aStreamThatRunsOutIsNoValue() {
        assertThrows(IndexOutOfBoundsException::class.java) { generate(GenerateRule(12, "none"), StreamRandom(listOf(0, 1))) }
    }

    @Test
    fun theSystemSourceGivesDifferentValues() {
        val source = SystemRandomSource()
        assertEquals(50, List(50) { generate(GenerateRule(20, "basic"), source) }.toSet().size)
    }

    // The pattern

    @Test
    fun thePatternFiltersAndOneThisPhoneCannotReadIsIgnored() {
        repeat(20) {
            val value = generate(GenerateRule(20, "basic", pattern = "[a-z]{3}.*"))
            assertTrue(value, value.take(3).all { it in 'a'..'z' })
        }
        assertThrows(PasswordRulesException::class.java) { generate(GenerateRule(20, "basic", pattern = "x")) }
        generate(GenerateRule(20, "basic", pattern = "[a-"))
        // Past the time a candidate that needs the check is rules; without a pattern the time does not matter.
        assertThrows(PasswordRulesException::class.java) { generate(GenerateRule(20, "basic", pattern = ".*")) { true } }
        generate(GenerateRule(20, "basic")) { true }
    }

    /** What the reader takes gives the same answers as the platform's regular expressions. */
    @Test
    fun aPatternMatchesAsTheRegularExpressionDoes() {
        val patterns = listOf(
            "a", "abc|b", "a*", "a+b?", "(ab)+", "(?:ab|a)(c|bcd)", "(?<name>a)b", "[a-c]{2}", "[^a-c]+", "[a-c0-2_-]*", "[-a]+",
            "a{2,}", "a{1,3}?b", "a{0}b", "(a|b)*c{0,1}", "(?=.*[0-9])(?=.*[a-z]).{3,5}", "(?!.*aa)[a-z0-9]+", "(?!a)\\w+",
            "\\d+\\D*", "[\\w-]+", "\\W", "\\S*", "a\\.b", "a.b", "^a$", "a^b", "(a*)*b", "(a*b*)+", "(|a)b", "", "\\bab\\b.*", "a\\Bb",
            "[.]a", "[a\\]]+", "\\(a\\)", "(^a|b)+", "((a{1,2}){1,2}){2}", "a]", "(?=a)*b", "[A-Za-z0-9!@#\$%^&*()_+=-]{4,}",
            "a{2}{2}".take(4),
        )
        val values = listOf(
            "", "a", "b", "ab", "aa", "aaa", "aaaa", "aab", "abab", "abc", "abcd", "acbcd", "aabb", "a1b", "a.b", "a-b", "a_b", "1", "12a",
            "a12", "c", "ba", "bca", "-", "!", "(a)", "a]", "]", ".a", " ", "Aa1!", "ab c", "aaaaab", "z9",
        )
        for (pattern in patterns.filter { it.isNotEmpty() }) {
            val read = assertNotNullPattern(pattern)
            val regex = Regex("^(?:$pattern)$")
            for (value in values) assertEquals("«$pattern» on «$value»", regex.matches(value), read.matches(value))
        }
    }

    private fun assertNotNullPattern(pattern: String): SitePattern =
        SitePattern.read(pattern).also { assertNotNull("«$pattern» reads", it) }!!

    @Test
    fun whatTheReaderDoesNotKnowIsNoPattern() {
        for (pattern in listOf(
            "", "[a-", "(a", "a)", "*a", "a**", "a++", "a{2", "a{,2}", "a{3,2}", "{", "a}", "(a)\\1", "(?<=a)b", "(?<!a)b", "(?>a)", "(?i)a",
            "\\p{L}", "\\x41", "\\", "[z-a]", "[]", "[]a]", "[a[b]]", "[a&&b]", "[a--b]", "[\\p{L}]", "[a-\\d]", "(?<1>a)", "a{99999999999}",
        )) {
            assertNull("«$pattern»", SitePattern.read(pattern))
        }
    }

    @Test
    fun noPatternOfAPageHangsThePhone() {
        val value = "aB3".repeat(21)
        val deep = "(".repeat(100) + "[a-zA-Z0-9]{1,64}" + "){1,64}".repeat(100) + "!"
        for (pattern in listOf("(([A-Za-z0-9-])+)+!", "(a|aB|aB3|.)*!", "(.*)*(.*)*(.*)*!", "(.{0,2000000000}){2000000000}!", deep)) {
            val end = System.nanoTime() + 50_000_000
            val start = System.nanoTime()
            assertFalse(assertNotNullPattern(pattern).matches(value) { System.nanoTime() >= end })
            assertTrue(pattern.take(40), System.nanoTime() - start < 2_000_000_000)
        }
        assertFalse(assertNotNullPattern(".*").matches("a") { true })
    }
}
