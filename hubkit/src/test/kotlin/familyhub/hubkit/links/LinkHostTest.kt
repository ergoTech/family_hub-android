package familyhub.hubkit.links

import familyhub.hubkit.client.HubOrigin
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * The host shown before a module's link opens: ASCII only, an internationalized name as punycode.
 *
 * Ported from `ios/HubKit/Tests/HubKitTests/Links/LinkHostTests.swift` (family-hub v1.11.0). The Swift tests build a
 * Foundation `URL` first; here the link is its text, as it arrives in a tab row or a notification.
 */
class LinkHostTest {
    private fun origin(text: String): HubOrigin = HubOrigin.parse(text) ?: throw AssertionError("not an origin: $text")

    @Test
    fun anAsciiHostShowsAsItIs() {
        val cases = listOf(
            "https://school.example.org/grades?x=1" to "school.example.org",
            "HTTPS://School.Example.ORG/a" to "school.example.org",
            "https://school.example.org:8443/a" to "school.example.org",
            "https://xn--80ak6aa92e.com/" to "xn--80ak6aa92e.com",
            "https://192.0.2.10/status" to "192.0.2.10",
        )
        for ((link, host) in cases) assertEquals(link, host, LinkHost.ascii(link))
    }

    /** A look-alike (a Cyrillic "a" in "example") and a whole Cyrillic name show as their punycode. */
    @Test
    fun anInternationalNameShowsAsPunycode() {
        val lookAlike = LinkHost.ascii("https://ex\u0430mple.com/login") ?: throw AssertionError("no host")
        assertTrue(lookAlike, lookAlike.startsWith("xn--"))
        assertNotEquals("example.com", lookAlike)
        assertTrue(lookAlike, lookAlike.all { it.code < 0x80 })
        assertEquals(
            "xn--e1afmkfd.xn--p1ai",
            LinkHost.ascii("https://\u043F\u0440\u0438\u043C\u0435\u0440.\u0440\u0444/"),
        )
    }

    /** A percent-escaped host would show other letters than the browser visits; user info would pass for the host. */
    @Test
    fun aHostThatCannotShowInAsciiIsNone() {
        val links = listOf(
            "https://ex%61mple.com/",
            "https://%D0%B0pple.com/",
            "https://alice@example.com/",
            "https://alice:pw@example.com/",
            "https:///path",
            "https:path",
        )
        for (link in links) assertNull(link, LinkHost.ascii(link))
    }

    @Test
    fun theHubsOwnLinkIsItsOrigin() {
        val hub = origin("https://hub.example.com")
        assertTrue(LinkHost.isOrigin("https://hub.example.com/s/school", hub))
        assertTrue(LinkHost.isOrigin("https://HUB.example.com:443/", hub))
        assertFalse(LinkHost.isOrigin("https://hub.example.com:8443/", hub))
        assertFalse(LinkHost.isOrigin("https://hub.example.com.evil.example/", hub))
        assertFalse(LinkHost.isOrigin("https://school.example.com/", hub))
        assertFalse(LinkHost.isOrigin("http://hub.example.com/", hub))
        val ported = origin("https://hub.example.com:8443")
        assertTrue(LinkHost.isOrigin("https://hub.example.com:8443/a", ported))
        assertFalse(LinkHost.isOrigin("https://hub.example.com/a", ported))
    }

    // `aTabRowWithAnEscapedHostHasNoLink` is not ported here: it tests `TabRow.httpsURL` (Tabs), which comes with the
    // tab models. Its rule, an escaped host has no link, is `aHostThatCannotShowInAsciiIsNone` above.

    // Not in LinkHostTests.swift. Swift receives a `URL` Foundation has already parsed and escaped; here the text
    // comes in as written, so what Foundation would have refused or escaped is checked to give no host.

    @Test
    fun aHostWithACharacterFoundationWouldEscapeIsNone() {
        val links = listOf(
            "https://ex\"ample.com/", "https://ex<ample.com/", "https://ex ample.com/", "https://ex\\ample.com/",
            "https://example.com:8x/", "https://ex`ample.com/", "https://ex{ample.com/",
        )
        for (link in links) assertNull(link, LinkHost.ascii(link))
    }

    /**
     * Not in LinkHostTests.swift. `java.net.IDN` implements IDNA2003, browsers and Foundation UTS #46; where the two
     * can give different hosts, no host is shown. Each Foundation result in the comments was taken from
     * `URLComponents.encodedHost` on macOS.
     */
    @Test
    fun aNameIdna2003AndUts46ReadDifferentlyIsNone() {
        val links = listOf(
            "https://cla\u00DF.com/", // Foundation: xn--cla-7ka.com; IDNA2003: class.com
            "https://a\u03C2b.com/", // final sigma; Foundation: xn--ab-sbc.com
            "https://a\u04C0b.com/", // Cyrillic palochka; Foundation: xn--ab-uyc.com
            "https://a\u10A0b.com/", // Georgian capital; Foundation: xn--ab-r51a.com
            "https://a\u115Fb.com/", // Hangul filler, default-ignorable; Foundation: ab.com
            "https://a\u17B4b.com/", // Khmer inherent vowel, default-ignorable; Foundation: ab.com
            "https://a\u00ADb.com/", // soft hyphen, default-ignorable; Foundation: ab.com
            "https://ex\u200Dample.com/", // zero-width joiner; Foundation: no URL
            "https://\uD83D\uDE00.example.com/", // not in Unicode 3.2: IDNA2003 refuses it
        )
        for (link in links) assertNull(link, LinkHost.ascii(link))
        // Names both read the same way keep working, in any case.
        assertEquals("xn--mnchen-3ya.example.com", LinkHost.ascii("https://M\u00DCNCHEN.example.com/"))
    }

    /**
     * Not in LinkHostTests.swift: UTS #46 checks IDNA2003 lacks (hyphens, a leading combining mark, the Bidi Rule of
     * RFC 5893). Each expected value is `URLComponents.encodedHost` on macOS, nil there being null here.
     */
    @Test
    fun aNameUts46RefusesIsNone() {
        val refused = listOf(
            "https://a\u0663b.com/", // Arabic-Indic digit inside a left-to-right label
            "https://\u05D0a\u05D1.com/", // Latin letter inside a right-to-left label
            "https://-\u00FC.com/", // leading hyphen
            "https://\u00FC-.com/", // trailing hyphen
            "https://\u0301a.com/", // leading combining mark
            // Foundation: xn--1-zhc.com. IDNA2003's own bidi check (RFC 3454, section 6) wants a right-to-left
            // label to end in a right-to-left letter; the name is refused here, never shown as another host.
            "https://\u05D01.com/",
        )
        for (link in refused) assertNull(link, LinkHost.ascii(link))
        val accepted = listOf(
            "https://\u05D0\u05D1.com/" to "xn--4dbc.com",
            "https://\u0645\u062B\u0627\u0644.com/" to "xn--mgbh0fb.com",
        )
        for ((link, host) in accepted) assertEquals(link, host, LinkHost.ascii(link))
    }
}
