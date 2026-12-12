package familyhub.hubkit.client

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.net.URI

/**
 * The one rule for a hub's address, with the inputs a hostile link, QR code or discovery document would send.
 *
 * Ported from `ios/HubKit/Tests/HubKitTests/Client/HubOriginTests.swift` (family-hub v1.11.0): one test per Swift
 * test, the Swift arguments as the loop's cases.
 */
class HubOriginTest {
    private fun origin(text: String): HubOrigin = HubOrigin.parse(text) ?: throw AssertionError("not an origin: $text")

    private fun assertRefused(inputs: List<String>) {
        for (input in inputs) assertNull(input, HubOrigin.parse(input))
    }

    @Test
    fun accepted() {
        val cases = listOf(
            "https://hub.example.org" to "https://hub.example.org",
            "https://Hub.Example.ORG/" to "https://hub.example.org",
            "HTTPS://hub.example.org:443" to "https://hub.example.org",
            "HtTpS://hub.example.org:443/" to "https://hub.example.org",
            "https://hub.example.org:8443" to "https://hub.example.org:8443",
            "https://hub.example.org:1" to "https://hub.example.org:1",
            "https://hub.example.org:65535/" to "https://hub.example.org:65535",
            "https://example.org" to "https://example.org",
            "https://a-b.c1.example.org" to "https://a-b.c1.example.org",
            "https://1.example.org" to "https://1.example.org",
            "https://hub.example.xn--p1ai" to "https://hub.example.xn--p1ai",
        )
        for ((input, normal) in cases) {
            val origin = origin(input)
            assertEquals(input, normal, origin.string)
            assertEquals(input, normal, origin.toString())
            assertEquals(input, origin, HubOrigin.parse(normal))
        }
    }

    @Test
    fun refused() = assertRefused(
        listOf(
            "http://hub.example.org", "https://hub.example.org/join", "https://u:p@hub.example.org",
            "https://hub.example.org?x=1", "https://hub.example.org#t=abc", "https://", "hub.example.org",
            "familyhub://open?hub=x", "",
        ),
    )

    // Nothing is decoded

    /** The look-alike of apple.com that started this: Foundation's `host` shows it in Cyrillic. */
    @Test
    fun aPunycodeHomographStaysPunycode() {
        val origin = origin("https://xn--80ak6aa92e.com")
        assertEquals("xn--80ak6aa92e.com", origin.host)
        assertEquals("https://xn--80ak6aa92e.com", origin.string)
        // Swift checks `origin.url.absoluteString`; the Kotlin type has no URL, `string` is the URL text.
        assertEquals("https://xn--80ak6aa92e.com", URI(origin.string).toString())
        assertNotEquals(HubOrigin.parse("https://apple.com"), origin)
        assertTrue(origin.string.all { it.code < 0x80 })
        // The same name in any case is the same origin; the Unicode spelling is not an origin at all.
        assertEquals(origin, HubOrigin.parse("https://XN--80AK6AA92E.com"))
        assertNull(HubOrigin.parse("https://\u0430\u0440\u0440\u04CF\u0435.com"))
    }

    @Test
    fun aPercentEscapeIsRefused() = assertRefused(
        listOf(
            "https://hub.example.org%22x",
            "https://hub.example.org%2e",
            "https://hub%2eexample.org",
            "https://hub.example%2Eorg",
            "https://hub.example.org%00",
            "https://hub.example.org%2fevil.example",
            "https://hub.example.org%40evil.example",
            "https://hub.example.org%",
            "https://%68ub.example.org",
            "https://hub.example.org:%34%34%33",
        ),
    )

    @Test
    fun aNonAsciiCharacterIsRefused() = assertRefused(
        listOf(
            "https://hub.ex\u0430mple.org", // Cyrillic a
            "https://hub.example.org\u3002", // ideographic full stop
            "https://hub\uFF0Eexample.org", // fullwidth full stop
            "https://hub.example.\uFF4Frg", // fullwidth o
            "https://hub.example.org\u200B", // zero-width space
            "https://hub.\uFB01.org", // ligature
            "https://h\uFF1A443", // fullwidth colon
            "https://hub.example.org/\u202E",
            "https://h\u00FCb.example.org",
        ),
    )

    @Test
    fun whiteSpaceAndControlCharactersAreRefused() = assertRefused(
        listOf(
            " https://hub.example.org", "https://hub.example.org ", "https://hub.example.org\n",
            "\thttps://hub.example.org", "https://hub .example.org", "https://hub.example.org\u0000",
            "https://hub.example.org\r\n", "https:// hub.example.org", "https://hub.example.org:443 ",
        ),
    )

    // Hosts

    @Test
    fun anIpAddressIsRefused() = assertRefused(
        listOf(
            "https://127.0.0.1", "https://127.0.0.1:8443", "https://10.0.0.1/", "https://192.168.1.10",
            "https://2130706433", "https://0x7f.1", "https://0x7f.0.0.1", "https://0177.0.0.1", "https://1.2.3.4.5",
            "https://hub.0x7f", "https://hub.123", "https://[::1]", "https://[::1]:8443", "https://[::ffff:127.0.0.1]",
            "https://[2001:db8::1]/", "https://::1", "https://[::1", "https://::1]", "https://[hub.example.org]",
        ),
    )

    @Test
    fun aHostThatIsNotAPlainDnsNameIsRefused() = assertRefused(
        listOf(
            "https://localhost", "https://hub", "https://.", "https://..", "https://.hub.example.org",
            "https://hub.example.org.", "https://hub.example.org./", "https://hub.example.org.:8443",
            "https://hub..example.org", "https://.example.org", "https://hub.example.", "https://-hub.example.org",
            "https://hub-.example.org", "https://hub.-example.org", "https://hub.example-.org",
            "https://hub_1.example.org", "https://hub.example.org\\", "https://hub.example.org\\.evil.example",
            "https://hub!.example.org", "https://hub*.example.org", "https://hub.example.org,evil.example",
            "https://hub.example.org;x", "https://hub example.org", "https://hub.example.org'",
            "https://hub.example.org\"", "https://hub.example.org<", "https://:8443", "https://:", "https:///",
            "https:///hub.example.org", "https://hub.example.org:8443:9", "https://hub.example.org::8443",
        ),
    )

    @Test
    fun labelAndHostLengthsAreBounded() {
        val sixtyThree = "a".repeat(63)
        assertNotNull(HubOrigin.parse("https://$sixtyThree.example.org"))
        assertNull(HubOrigin.parse("https://${sixtyThree}a.example.org"))
        assertNull(HubOrigin.parse("https://hub.${sixtyThree}a"))

        // 253 bytes in all is the limit: 3 labels of 63 + a label of 61 + 3 dots = 253.
        val ok = listOf(sixtyThree, sixtyThree, sixtyThree, "b".repeat(61)).joinToString(".")
        assertEquals(253, ok.encodeToByteArray().size)
        assertNotNull(HubOrigin.parse("https://$ok"))
        assertNull(HubOrigin.parse("https://${ok}c"))
        val many = List(26) { "abcdefghi" }.joinToString(".") + ".org"
        assertTrue(many.encodeToByteArray().size > 253)
        assertNull(HubOrigin.parse("https://$many"))
    }

    @Test
    fun aHostIsLowercasedOnlyAsAscii() {
        assertEquals("hub.example.org", origin("https://HuB.ExAmPlE.OrG").host)
        assertEquals("hub.example.xn--p1ai", origin("https://HUB.EXAMPLE.XN--P1AI").host)
        // The Kelvin sign lowercases to "k" in Unicode; it is not ASCII, so it is not a host.
        assertNull(HubOrigin.parse("https://\u212A.example.org"))
    }

    // Scheme

    @Test
    fun onlyHttpsIsAnOrigin() = assertRefused(
        listOf(
            "http://hub.example.org", "HTTP://hub.example.org", "ftp://hub.example.org", "wss://hub.example.org",
            "https:hub.example.org", "https:/hub.example.org", "https:\\\\hub.example.org", "//hub.example.org",
            "https//hub.example.org", "https ://hub.example.org", "httpss://hub.example.org",
            "xhttps://hub.example.org", "javascript://hub.example.org", "file:///hub.example.org",
            "hub.example.org:443",
        ),
    )

    // Ports

    @Test
    fun aPortIsReadAndDefaultsAreDropped() {
        val cases = listOf(
            "https://hub.example.org:443" to null, "https://hub.example.org:443/" to null,
            "https://hub.example.org:8443" to 8443, "https://hub.example.org:1" to 1,
            "https://hub.example.org:65535" to 65535, "https://hub.example.org:444" to 444,
        )
        for ((input, port) in cases) {
            val origin = origin(input)
            assertEquals(input, port, origin.port)
            assertEquals(input, "hub.example.org", origin.host)
            // Swift checks `origin.url.port`; here the URL text is read back by java.net.URI (-1: no port).
            assertEquals(input, port ?: -1, URI(origin.string).port)
        }
    }

    @Test
    fun aBadPortIsRefused() {
        val ports = listOf(
            "", "0", "00443", "0443", "08443", "65536", "99999", "123456", "abc", "-1", "+443", "4 43",
            "0x1BB", "443.0", "4_43", "\u0664\u0664\u0663",
        )
        for (port in ports) {
            assertNull(port, HubOrigin.parse("https://hub.example.org:$port"))
            assertNull(port, HubOrigin.parse("https://hub.example.org:$port/"))
        }
    }

    // User info and what follows the authority

    @Test
    fun userInfoIsRefused() = assertRefused(
        listOf(
            "https://alice@hub.example.org", "https://alice:secret@hub.example.org", "https://@hub.example.org",
            "https://:@hub.example.org", "https://hub.example.org@evil.example",
            "https://hub.example.org:443@evil.example", "https://hub.example.org:pw@evil.example",
            "https://alice@hub.example.org/", "https://a@b@hub.example.org",
        ),
    )

    @Test
    fun anythingAfterTheAuthorityButASlashIsRefused() = assertRefused(
        listOf(
            "https://hub.example.org//", "https://hub.example.org/join", "https://hub.example.org/x/",
            "https://hub.example.org/?", "https://hub.example.org?", "https://hub.example.org?x=1",
            "https://hub.example.org/?x=1", "https://hub.example.org#", "https://hub.example.org#x",
            "https://hub.example.org/#x", "https://hub.example.org:8443/join#t=abc", "https://hub.example.org/.",
            "https://hub.example.org/..", "https://hub.example.org/%2f", "https://hub.example.org\\",
            "https://hub.example.org/\\",
        ),
    )

    // The URL

    /**
     * Swift: `url` never force-unwraps. The Kotlin type has no URL property, so this checks that every origin's
     * `string` is a URL that `java.net.URI` reads back to the same scheme, host, port and an empty path, and that
     * parsing that URL's text gives the same origin. Hosts built from every allowed character and every port shape.
     */
    @Test
    fun everyOriginHasItsUrl() {
        val hosts = mutableListOf(
            "hub.example.org", "a.b", "0.a", "9-9.zz", "xn--80ak6aa92e.com", "a--b.example.org", "xn--.example.org",
            "z".repeat(63) + ".org",
        )
        for (char in "abcdefghijklmnopqrstuvwxyz0123456789-") {
            hosts += "a${char}a.example.org"
            hosts += "${char}a.example.org"
        }
        var valid = 0
        for (host in hosts) {
            for (port in listOf("", ":1", ":443", ":8443", ":65535")) {
                val origin = HubOrigin.parse("https://$host$port") ?: continue
                valid++
                val uri = URI(origin.string)
                assertEquals(origin.string, uri.toString())
                assertEquals(origin.host, uri.host)
                assertEquals("https", uri.scheme)
                assertTrue(uri.path.isEmpty())
                assertEquals(origin, HubOrigin.parse(uri.toString()))
            }
        }
        assertTrue("valid = $valid", valid > 100)
    }

    /** Swift reads a Foundation `URL`; here the text a `java.net.URI` gives back, under the same rules. */
    @Test
    fun aUrlIsReadUnderTheSameRules() {
        fun origin(text: String): HubOrigin? = HubOrigin.parse(URI(text).toString())
        assertEquals(HubOrigin.parse("https://hub.example.org"), origin("https://Hub.Example.org:443/"))
        assertNull(origin("https://hub.example.org/join#t=x"))
        assertNull(origin("http://hub.example.org"))
        assertNull(origin("https://hub.example.org%22x"))
        assertNull(origin("https://127.0.0.1"))
        assertNull(origin("https://[::1]/"))
        assertEquals("xn--80ak6aa92e.com", origin("https://xn--80ak6aa92e.com")?.host)
    }

    // Coding

    /**
     * Swift codes an origin as its string through `Codable`. The JSON serializer comes with the models
     * (kotlinx.serialization, T1.3); what it relies on is checked here: the coded form is [HubOrigin.string] and
     * reading it back gives the same origin.
     */
    @Test
    fun itCodesAsItsString() {
        val origin = origin("https://Hub.Example.org:8443/")
        assertEquals("https://hub.example.org:8443", origin.string)
        assertEquals(origin, HubOrigin.parse(origin.string))
    }

    /** The strings a decoder must refuse (Swift: a `DecodingError`); the serializer of T1.3 decodes with [HubOrigin.parse]. */
    @Test
    fun aBadOriginDoesNotDecode() = assertRefused(
        listOf(
            "https://hub.example.org%22x", "https://xn--80ak6aa92e.com/path", "https://127.0.0.1",
            "http://hub.example.org", "",
        ),
    )

    // Not in HubOriginTests.swift: `allows(rpID:)` is exercised there through DiscoveryTests (T1.2). The
    // label-boundary rule is checked here so the ported function is not untested until then.

    @Test
    fun anRpIdIsTheHostOrAParentAtALabelBoundary() {
        val origin = origin("https://hub.example.org")
        assertTrue(origin.allows("hub.example.org"))
        assertTrue(origin.allows("example.org"))
        assertTrue(!origin.allows("ample.org"))
        assertTrue(!origin.allows("evil.net"))
        assertTrue(!origin.allows("org"))
        assertTrue(!origin.allows("Example.org"))
        assertTrue(!origin.allows("example.org."))
    }
}
