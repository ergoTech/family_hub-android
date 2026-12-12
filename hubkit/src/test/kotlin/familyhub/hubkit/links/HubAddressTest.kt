package familyhub.hubkit.links

import familyhub.hubkit.client.HubOrigin
import org.junit.Assert.assertEquals
import org.junit.Test

/**
 * O1a: what the address field takes.
 *
 * Ported from the `HubAddressTests` suite in `ios/FamilyHubTests/AppConnectTests.swift` (family-hub v1.11.0). The
 * rest of that file tests the App connect flow and its screens, which are not part of this port.
 */
class HubAddressTest {
    private fun read(text: String): HubAddress.Outcome = HubAddress.read(text, appScheme = "familyhub")

    private fun origin(text: String): HubAddress.Outcome =
        HubAddress.Outcome.Origin(HubOrigin.parse(text) ?: throw AssertionError("not an origin: $text"))

    @Test
    fun anAddressGivesTheOrigin() {
        val cases = listOf(
            "family.example.com" to "https://family.example.com", // a bare host
            "https://family.example.com" to "https://family.example.com",
            "HTTPS://Family.Example.COM" to "https://family.example.com", // upper case
            "  family.example.com \n" to "https://family.example.com", // spaces and newlines around
            "https://family.example.com/connect" to "https://family.example.com", // a path
            "family.example.com/" to "https://family.example.com", // a trailing slash
            "https://family.example.com/a?b=1#c" to "https://family.example.com", // a query and a fragment
            "https://family.example.com:443" to "https://family.example.com", // :443 dropped
            "family.example.com:8443" to "https://family.example.com:8443", // another port kept
            "m\u00FCnchen.example.com" to "https://xn--mnchen-3ya.example.com", // punycode (java.net.IDN)
        )
        for ((text, expected) in cases) assertEquals(text, origin(expected), read(text))
    }

    @Test
    fun anythingElseIsRefused() {
        val texts = listOf(
            "", "   \n", // blank
            "http://family.example.com", // not https
            "familyhub://open?hub=https%3A%2F%2Ffamily.example.com", // the app's own scheme
            "ftp://family.example.com",
            "192.168.1.10", "https://[::1]", // an IP
            "localhost", "https://family", // a single label
            "https://alice@family.example.com", "alice:secret@family.example.com", // user info
            "family example.com", // a space inside
        )
        for (text in texts) assertEquals(text, HubAddress.Outcome.Refused, read(text))
    }

    @Test
    fun aJoinLinkIsALink() {
        val link = "https://family.example.com/join#t=${"A".repeat(43)}"
        assertEquals(HubAddress.Outcome.Link(link), read(" $link "))
    }

    /**
     * Not in the Swift suite: the address is converted with `java.net.IDN` (IDNA2003), Foundation uses UTS #46. A
     * name the two read differently is refused rather than taken to another server than iOS would open.
     */
    @Test
    fun aNameIdna2003AndUts46ReadDifferentlyIsRefused() {
        // Foundation: https://xn--fa-hia.de; IDNA2003 would give https://fass.de.
        assertEquals(HubAddress.Outcome.Refused, read("fa\u00DF.de"))
        assertEquals(HubAddress.Outcome.Refused, read("fam\u200Dily.example.com"))
        assertEquals(origin("https://xn--mnchen-3ya.example.com"), read("M\u00DCNCHEN.example.com"))
        // The Bidi Rule (RFC 5893), as Foundation applies it: refused there, refused here.
        assertEquals(HubAddress.Outcome.Refused, read("a\u0663b.example.com"))
        assertEquals(origin("https://xn--4dbc.com"), read("\u05D0\u05D1.com"))
    }
}
