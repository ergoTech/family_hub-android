package familyhub.hubkit.android

import android.icu.text.IDNA
import familyhub.hubkit.links.HubAddress
import familyhub.hubkit.links.LinkHost
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.util.Random

/**
 * `:hubkit` turns a Unicode host into ASCII with `java.net.IDN`, which on Android is libcore over ICU, not the JDK's
 * implementation the unit tests run on. This checks on the device the rule `LinkHost.ascii` and `HubAddress.read`
 * rely on: **a host is either refused or exactly the one UTS #46 gives**, never another host.
 *
 * The oracle is the device's own UTS #46 (`android.icu.text.IDNA`, nontransitional, with the Bidi and ContextJ checks
 * as Foundation applies them; ICU also always checks hyphens, as Foundation does and browsers do not), not a list of
 * expected values recorded on the JVM: a refusal on one platform and not the other is allowed (it is safe, and the
 * Unicode data differs between Android versions), a different host is not. Values recorded on the JVM would turn
 * every such refusal into a failure, and would not tell whether a difference is the safe or the unsafe kind.
 *
 * Run: `ANDROID_SERIAL=<emulator> ./gradlew :hubkit-android:connectedDebugAndroidTest`. Without `ANDROID_SERIAL`
 * Gradle installs the test on every attached device.
 */
class IdnOnDeviceTest {
    private val uts46 = IDNA.getUTS46Instance(
        IDNA.NONTRANSITIONAL_TO_ASCII or IDNA.CHECK_BIDI or IDNA.CHECK_CONTEXTJ,
    )

    /** The host UTS #46 gives for [host], or null when it refuses the name. */
    private fun uts46Ascii(host: String): String? {
        val out = StringBuilder()
        val info = IDNA.Info()
        uts46.nameToASCII(host, out, info)
        return if (info.hasErrors()) null else out.toString()
    }

    /**
     * The two results for [host] when `LinkHost.ascii` gives one that UTS #46 does not; null when the rule holds.
     * Only a name with a non-ASCII character goes through IDN: an ASCII host is shown as written, as on iOS, and
     * UTS #46 would refuse some of those (`-.com`) for reasons that are not about IDN.
     */
    private fun violation(host: String): String? {
        if (host.all { it.code < 0x80 }) return null
        val ours = LinkHost.ascii("https://$host/") ?: return null
        val theirs = uts46Ascii(host)
        if (theirs != null && theirs.equals(ours, ignoreCase = true)) return null
        val codes = host.codePoints().toArray().joinToString(" ") { Integer.toHexString(it) }
        return "$codes -> ours $ours, UTS #46 ${theirs ?: "refuses"}"
    }

    private fun assertNoViolations(hosts: Sequence<String>, minAccepted: Int) {
        var accepted = 0
        val violations = mutableListOf<String>()
        for (host in hosts) {
            // An ASCII host never goes through IDN, so it does not count towards the floor.
            if (host.any { it.code >= 0x80 } && LinkHost.ascii("https://$host/") != null) accepted++
            violation(host)?.let { if (violations.size < 20) violations += it }
        }
        assertTrue(violations.joinToString("\n"), violations.isEmpty())
        // Guards against a rule that refuses everything and so passes the check above.
        assertTrue("accepted $accepted", accepted >= minAccepted)
    }

    private fun text(vararg codePoints: Int): String = String(codePoints, 0, codePoints.size)

    /**
     * Every code point from U+0080 to U+10FFFF (surrogates excepted) as `a<cp>b.com`. On 2026-12-12 about 90 230 of
     * them were accepted on JDK 25 and on emulators API 30 and API 36.
     */
    @Test
    fun everyCodePointGivesTheUts46HostOrNone() {
        val hosts = (0x80..0x10FFFF).asSequence()
            .filter { it !in 0xD800..0xDFFF }
            .map { "a" + text(it) + "b.com" }
        assertNoViolations(hosts, minAccepted = 80_000)
    }

    /** 50 000 names of 1 to 4 code points, from a fixed seed: letters, the BMP and the other planes. */
    @Test
    fun seededNamesGiveTheUts46HostOrNone() {
        val random = Random(42)
        val hosts = generateSequence {
            val label = IntArray(1 + random.nextInt(4)) {
                val cp = when (random.nextInt(4)) {
                    0 -> 'a'.code + random.nextInt(26)
                    1 -> 0x80 + random.nextInt(0x3000 - 0x80)
                    2 -> 0x80 + random.nextInt(0xFFFF - 0x80)
                    else -> 0x10000 + random.nextInt(0x10FFFF - 0x10000)
                }
                if (cp in 0xD800..0xDFFF) 'x'.code else cp
            }
            text(*label) + if (random.nextBoolean()) ".com" else ".example.org"
        }.take(50_000)
        assertNoViolations(hosts, minAccepted = 10_000)
    }

    /** 50 000 names mixing right-to-left letters, Arabic and European digits, marks and Latin, from a fixed seed. */
    @Test
    fun seededBidiNamesGiveTheUts46HostOrNone() {
        val random = Random(7)
        val rtl = intArrayOf(0x5D0, 0x5D1, 0x5E9, 0x627, 0x628, 0x645, 0x660, 0x663, 0x6F0, 0x6F3, 0x64B, 0x651, 0x5B0)
        val other = intArrayOf('a'.code, 'x'.code, '0'.code, '5'.code, '-'.code, 0xE9, 0xFC, 0x430, 0x3B1, 0x300, 0x94D)
        val hosts = generateSequence {
            val labels = List(1 + random.nextInt(2)) {
                val label = IntArray(1 + random.nextInt(5)) {
                    if (random.nextBoolean()) rtl[random.nextInt(rtl.size)] else other[random.nextInt(other.size)]
                }
                text(*label)
            }
            labels.joinToString(".") + ".com"
        }.take(50_000)
        assertNoViolations(hosts, minAccepted = 7_000)
    }

    /** The names of the reference tests and their hosts, which must not change on the device. */
    @Test
    fun referenceNamesKeepTheirHosts() {
        assertEquals("xn--mnchen-3ya.example.com", LinkHost.ascii("https://m" + text(0xFC) + "nchen.example.com/"))
        assertEquals(
            "xn--e1afmkfd.xn--p1ai",
            LinkHost.ascii("https://" + text(0x43F, 0x440, 0x438, 0x43C, 0x435, 0x440) + "." + text(0x440, 0x444) + "/"),
        )
        assertEquals("xn--exmple-4nf.com", LinkHost.ascii("https://ex" + text(0x430) + "mple.com/"))
        assertEquals("xn--4dbc.com", LinkHost.ascii("https://" + text(0x5D0, 0x5D1) + ".com/"))
        assertNull(LinkHost.ascii("https://cla" + text(0xDF) + ".com/"))
        assertNull(LinkHost.ascii("https://a" + text(0x663) + "b.com/"))
        assertEquals(
            HubAddress.Outcome.Refused,
            HubAddress.read("fa" + text(0xDF) + ".de", appScheme = "familyhub"),
        )
        val upper = HubAddress.read("M" + text(0xDC) + "NCHEN.example.com", appScheme = "familyhub")
        assertEquals("https://xn--mnchen-3ya.example.com", (upper as HubAddress.Outcome.Origin).origin.string)
    }
}
