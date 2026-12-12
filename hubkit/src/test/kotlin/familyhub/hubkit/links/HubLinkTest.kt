package familyhub.hubkit.links

import familyhub.hubkit.client.HubOrigin
import familyhub.hubkit.links.HubLink.Kind
import familyhub.hubkit.links.HubLink.ParseError
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Assert.fail
import org.junit.Test
import java.net.URI

/**
 * The one link parser (`docs/NATIVE.md` of the gatekeeper, "One parser in the app").
 *
 * Ported from `ios/HubKit/Tests/HubKitTests/Links/HubLinkTests.swift` (family-hub v1.11.0): one test per Swift test,
 * the Swift arguments as the loop's cases.
 */
class HubLinkTest {
    private companion object {
        const val SCHEME = "familyhub"

        /** A made-up token: 43 base64url characters. */
        const val TOKEN = "Zm9vYmFyLXRlc3QtdG9rZW4tMDEyMzQ1Njc4OWFiY2Q"

        /** 42 characters. */
        val SHORT_TOKEN = TOKEN.dropLast(1)

        fun parse(text: String): HubLink = HubLink.parse(text, SCHEME)

        fun origin(text: String): HubOrigin = HubOrigin.parse(text) ?: throw AssertionError("not an origin: $text")

        /** The parse error [block] throws, null when it returns. Any other exception fails the test. */
        fun errorOf(block: () -> Any?): ParseError? {
            val thrown = runCatching(block).exceptionOrNull() ?: return null
            return (thrown as? HubLink.ParseException)?.error ?: throw thrown
        }

        fun assertThrows(expected: ParseError, label: String, block: () -> Any?) {
            assertEquals(label, expected, errorOf(block))
        }
    }

    // Web links: https://<host>[:port]/join#t=<token>

    @Test
    fun aJoinLinkGivesTheHubAndTheToken() {
        val cases = listOf(
            "https://hub.example.org/join#t=$TOKEN" to "https://hub.example.org",
            "https://hub.example.org:8443/join#t=$TOKEN" to "https://hub.example.org:8443",
            "https://hub.example.org:443/join#t=$TOKEN" to "https://hub.example.org",
            "HTTPS://Hub.Example.ORG/join#t=$TOKEN" to "https://hub.example.org",
            "https://hub.example.org/join#x=1&t=$TOKEN&y" to "https://hub.example.org",
            "https://hub.example.org/join#&&t=$TOKEN&" to "https://hub.example.org",
            "https://hub.example.org/join?utm_source=chat#t=$TOKEN" to "https://hub.example.org",
            "  https://hub.example.org/join#t=$TOKEN\n" to "https://hub.example.org",
            "https://demo.example.net:8443/join#t=$TOKEN" to "https://demo.example.net:8443",
            // A look-alike that is plain ASCII is read as the host it really is, which the app shows before saving.
            "https://hub.example.org.evil.example/join#t=$TOKEN" to "https://hub.example.org.evil.example",
        )
        for ((text, hub) in cases) {
            val link = parse(text)
            assertEquals(text, HubLink.Join(origin(hub), HubLink.Token(TOKEN)), link)
            assertEquals(text, hub, link.hub.string)
            assertEquals(text, TOKEN, link.token?.value)
        }
    }

    /** Swift parses a Foundation `URL`; on Android the system's link reaches the parser as its text. */
    @Test
    fun aLinkUrlIsParsedTheSameWay() {
        val url = URI("https://hub.example.org/join#t=$TOKEN")
        val link = HubLink.parse(url.toString(), SCHEME)
        assertEquals(HubLink.Join(origin("https://hub.example.org"), HubLink.Token(TOKEN)), link)
    }

    @Test
    fun otherSchemesAreRefused() {
        val cases = listOf(
            "http://hub.example.org/join#t=$TOKEN" to ParseError.NOT_HTTPS,
            "ftp://hub.example.org/join#t=$TOKEN" to ParseError.UNSUPPORTED,
            "hub.example.org/join#t=$TOKEN" to ParseError.UNSUPPORTED,
            "https:/hub.example.org/join#t=$TOKEN" to ParseError.UNSUPPORTED,
            "https:hub.example.org/join#t=$TOKEN" to ParseError.UNSUPPORTED,
            "mailto:alice@example.com" to ParseError.UNSUPPORTED,
            "javascript://hub.example.org/join#t=$TOKEN" to ParseError.UNSUPPORTED,
            "" to ParseError.UNSUPPORTED,
            "   \n" to ParseError.UNSUPPORTED,
        )
        for ((text, error) in cases) assertThrows(error, text) { parse(text) }
    }

    @Test
    fun userInfoIsRefused() {
        val texts = listOf(
            "https://alice@hub.example.org/join#t=$TOKEN",
            "https://alice:secret@hub.example.org/join#t=$TOKEN",
            "https://hub.example.org@evil.example/join#t=$TOKEN",
            "https://hub.example.org:443@evil.example/join#t=$TOKEN",
            "https://evil.example\\@hub.example.org/join#t=$TOKEN",
        )
        for (text in texts) assertThrows(ParseError.USER_INFO, text) { parse(text) }
    }

    @Test
    fun everyOtherPathIsRefused() {
        val texts = listOf(
            "https://hub.example.org/join/#t=$TOKEN",
            "https://hub.example.org/JOIN#t=$TOKEN",
            "https://hub.example.org//join#t=$TOKEN",
            "https://hub.example.org/join;x#t=$TOKEN",
            "https://hub.example.org/j%6Fin#t=$TOKEN",
            "https://hub.example.org/join/extra#t=$TOKEN",
            "https://hub.example.org/joinx#t=$TOKEN",
            "https://hub.example.org/setup#t=$TOKEN",
            "https://hub.example.org/#t=$TOKEN",
            "https://hub.example.org#t=$TOKEN",
            "https://hub.example.org/./join#t=$TOKEN",
            "https://evil.example#@hub.example.org/join#t=$TOKEN",
        )
        for (text in texts) assertThrows(ParseError.WRONG_PATH, text) { parse(text) }
    }

    @Test
    fun aJoinLinkWithoutATokenIsRefused() {
        val texts = listOf(
            "https://hub.example.org/join",
            "https://hub.example.org/join#",
            "https://hub.example.org/join#x=1&y=2",
            "https://hub.example.org/join?t=$TOKEN", // in the query, where proxies and logs see it: not a token
            "https://hub.example.org/join#T=$TOKEN",
            "https://hub.example.org/join#%74=$TOKEN",
        )
        for (text in texts) assertThrows(ParseError.MISSING_TOKEN, text) { parse(text) }
    }

    @Test
    fun aBadTokenIsRefused() {
        val fragments = listOf(
            "t=$SHORT_TOKEN",
            "t=${TOKEN}A", // 44 characters
            "t=",
            "t",
            "t=$SHORT_TOKEN+",
            "t=$SHORT_TOKEN/",
            "t=$SHORT_TOKEN=",
            "t=$SHORT_TOKEN.",
            "t=${TOKEN.dropLast(3)}%41",
            "t=$TOKEN&t=$TOKEN",
            "t=$TOKEN#t=$TOKEN",
        )
        for (fragment in fragments) {
            assertThrows(ParseError.BAD_TOKEN, fragment) { parse("https://hub.example.org/join#$fragment") }
        }
    }

    @Test
    fun aHostThatIsNotAPlainDnsNameIsRefused() {
        val cases = listOf(
            "https://hub.ex\u0430mple.org/join#t=$TOKEN" to ParseError.INVALID_CHARACTERS, // Cyrillic a
            "https://hub\u3002example\u3002org/join#t=$TOKEN" to ParseError.INVALID_CHARACTERS, // ideographic stops
            "https://hub.example.org /join#t=$TOKEN" to ParseError.INVALID_CHARACTERS,
            "https://hub.example.org/join#t=$TOKEN\u0000" to ParseError.INVALID_CHARACTERS,
            "https://hub.example.org./join#t=$TOKEN" to ParseError.BAD_HOST,
            "https://hub..example.org/join#t=$TOKEN" to ParseError.BAD_HOST,
            "https://.hub.example.org/join#t=$TOKEN" to ParseError.BAD_HOST,
            "https://-hub.example.org/join#t=$TOKEN" to ParseError.BAD_HOST,
            "https://hub-.example.org/join#t=$TOKEN" to ParseError.BAD_HOST,
            "https://hub_1.example.org/join#t=$TOKEN" to ParseError.BAD_HOST,
            "https://hub%22x.example.org/join#t=$TOKEN" to ParseError.BAD_HOST,
            "https://hub.example.org%22x/join#t=$TOKEN" to ParseError.BAD_HOST,
            "https://hub.example.org%/join#t=$TOKEN" to ParseError.BAD_HOST,
            "https://hub.example.org..:8443/join#t=$TOKEN" to ParseError.BAD_HOST,
            "https://hub.example.org.:8443/join#t=$TOKEN" to ParseError.BAD_HOST,
            "https://localhost/join#t=$TOKEN" to ParseError.BAD_HOST, // one label
            "https://hub/join#t=$TOKEN" to ParseError.BAD_HOST,
            "https://hub.example.org%2eevil.example/join#t=$TOKEN" to ParseError.BAD_HOST,
            "https://hub.example.org\\.evil.example/join#t=$TOKEN" to ParseError.BAD_HOST,
            "https://192.168.1.10/join#t=$TOKEN" to ParseError.BAD_HOST,
            "https://2130706433/join#t=$TOKEN" to ParseError.BAD_HOST,
            "https://0x7f.1/join#t=$TOKEN" to ParseError.BAD_HOST,
            "https://hub.0x7f/join#t=$TOKEN" to ParseError.BAD_HOST,
            "https://[::1]/join#t=$TOKEN" to ParseError.BAD_HOST,
            "https://[::1]:8443/join#t=$TOKEN" to ParseError.BAD_HOST,
            "https:///join#t=$TOKEN" to ParseError.BAD_HOST,
            "https://:8443/join#t=$TOKEN" to ParseError.BAD_HOST,
            "https://${"a".repeat(64)}.example.org/join#t=$TOKEN" to ParseError.BAD_HOST,
            "https://${List(26) { "abcdefghi" }.joinToString(".")}.org/join#t=$TOKEN" to ParseError.BAD_HOST,
        )
        for ((text, error) in cases) assertThrows(error, text) { parse(text) }
    }

    @Test
    fun aBadPortIsRefused() {
        val ports = listOf("", "0", "08443", "65536", "99999", "123456", "abc", "-1", "+443", "84 43")
        for (port in ports) {
            val expected = if (port == "84 43") ParseError.INVALID_CHARACTERS else ParseError.BAD_PORT
            assertThrows(expected, port) { parse("https://hub.example.org:$port/join#t=$TOKEN") }
        }
    }

    @Test
    fun theLongestHostAndLabelAreAccepted() {
        val label = "a".repeat(63)
        assertEquals("$label.example.org", parse("https://$label.example.org/join#t=$TOKEN").hub.host)
        val host = List(25) { "abcdefghi" }.joinToString(".") + ".org" // 253 characters
        assertEquals(253, host.length)
        assertEquals(host, parse("https://$host/join#t=$TOKEN").hub.host)
        assertEquals(65535, parse("https://hub.example.org:65535/join#t=$TOKEN").hub.port)
        assertEquals(1, parse("https://hub.example.org:1/join#t=$TOKEN").hub.port)
    }

    // App links: <scheme>://open?hub=<origin>[&kind=…]

    @Test
    fun anAppLinkGivesTheHubAndAKindHint() {
        val cases = listOf(
            Triple("familyhub://open?hub=https%3A%2F%2Fhub.example.org&kind=device", "https://hub.example.org", Kind.DEVICE),
            Triple("familyhub://open?hub=https%3A%2F%2Fhub.example.org&kind=invite", "https://hub.example.org", Kind.INVITE),
            Triple("familyhub://open?kind=recovery&hub=https%3A%2F%2Fhub.example.org", "https://hub.example.org", Kind.RECOVERY),
            Triple("familyhub://open?hub=https%3A%2F%2Fhub.example.org&kind=connect", "https://hub.example.org", Kind.CONNECT),
            Triple("familyhub://open?hub=https%3A%2F%2Fhub.example.org", "https://hub.example.org", null),
            Triple("familyhub://open?hub=https://hub.example.org:8443", "https://hub.example.org:8443", null),
            Triple("familyhub://open?hub=https%3A%2F%2Fhub.example.org%3A443", "https://hub.example.org", null),
            Triple("FamilyHub://OPEN?hub=HTTPS%3A%2F%2FHub.Example.org", "https://hub.example.org", null),
            Triple("familyhub://open?hub=https%3A%2F%2Fhub.example.org&utm=1&&x", "https://hub.example.org", null),
            Triple("  familyhub://open?hub=https%3A%2F%2Fhub.example.org&kind=device\n", "https://hub.example.org", Kind.DEVICE),
        )
        for ((text, hub, kind) in cases) {
            val link = parse(text)
            assertEquals(text, HubLink.Open(origin(hub), kind), link)
            assertNull(text, link.token)
        }
    }

    @Test
    fun anAppLinkNeverCarriesAToken() {
        val texts = listOf(
            "familyhub://open?hub=https%3A%2F%2Fhub.example.org&kind=device&t=$TOKEN",
            "familyhub://open?t=$TOKEN&hub=https%3A%2F%2Fhub.example.org",
            "familyhub://open?hub=https%3A%2F%2Fhub.example.org#t=$TOKEN",
            "familyhub://open?hub=https%3A%2F%2Fhub.example.org&t=$TOKEN&t=$TOKEN",
        )
        for (text in texts) {
            val link = parse(text)
            assertNull(text, link.token)
            assertEquals(text, "https://hub.example.org", link.hub.string)
            assertFalse(text, link.toString().contains(TOKEN))
        }
    }

    /** Swift parses a Foundation `URL`; on Android the system's link reaches the parser as its text. */
    @Test
    fun anAppLinkUrlIsParsedTheSameWay() {
        val url = URI("familyhub://open?hub=https%3A%2F%2Fhub.example.org&kind=device")
        assertEquals(
            HubLink.Open(origin("https://hub.example.org"), Kind.DEVICE),
            HubLink.parse(url.toString(), SCHEME),
        )
    }

    @Test
    fun aBadAppLinkIsRefused() {
        val cases = listOf(
            "otherapp://open?hub=https%3A%2F%2Fhub.example.org" to ParseError.UNSUPPORTED,
            "familyhubx://open?hub=https%3A%2F%2Fhub.example.org" to ParseError.UNSUPPORTED,
            "familyhub:open?hub=https%3A%2F%2Fhub.example.org" to ParseError.UNSUPPORTED,
            "familyhub://join?hub=https%3A%2F%2Fhub.example.org" to ParseError.BAD_APP_LINK,
            "familyhub://alice@open?hub=https%3A%2F%2Fhub.example.org" to ParseError.BAD_APP_LINK,
            "familyhub://open:80?hub=https%3A%2F%2Fhub.example.org" to ParseError.BAD_APP_LINK,
            "familyhub://open/?hub=https%3A%2F%2Fhub.example.org" to ParseError.BAD_APP_LINK,
            "familyhub://open/join?hub=https%3A%2F%2Fhub.example.org" to ParseError.BAD_APP_LINK,
            "familyhub:///open?hub=https%3A%2F%2Fhub.example.org" to ParseError.BAD_APP_LINK,
            "familyhub://open?hub=https%3A%2F%2Fhub.example.org&hub=https%3A%2F%2Fevil.example" to ParseError.BAD_APP_LINK,
            "familyhub://open" to ParseError.MISSING_HUB,
            "familyhub://open?" to ParseError.MISSING_HUB,
            "familyhub://open?kind=device" to ParseError.MISSING_HUB,
            "familyhub://open#hub=https%3A%2F%2Fhub.example.org" to ParseError.MISSING_HUB,
            "familyhub://open?HUB=https%3A%2F%2Fhub.example.org" to ParseError.MISSING_HUB,
            "familyhub://open?hub=http%3A%2F%2Fhub.example.org" to ParseError.NOT_HTTPS,
            "familyhub://open?hub=https%3A%2F%2Fhub.example.org%2F" to ParseError.NOT_AN_ORIGIN,
            "familyhub://open?hub=https%3A%2F%2Fhub.example.org%2Fjoin" to ParseError.NOT_AN_ORIGIN,
            "familyhub://open?hub=https%3A%2F%2Fhub.example.org%3Fx%3D1" to ParseError.NOT_AN_ORIGIN,
            "familyhub://open?hub=https%3A%2F%2Fhub.example.org%23t%3Dx" to ParseError.NOT_AN_ORIGIN,
            "familyhub://open?hub=hub.example.org" to ParseError.NOT_AN_ORIGIN,
            "familyhub://open?hub=" to ParseError.NOT_AN_ORIGIN,
            "familyhub://open?hub=%ZZ" to ParseError.NOT_AN_ORIGIN,
            "familyhub://open?hub=https%3A%2F%2Falice%40hub.example.org" to ParseError.USER_INFO,
            "familyhub://open?hub=https%3A%2F%2F192.168.1.10" to ParseError.BAD_HOST,
            "familyhub://open?hub=https%3A%2F%2Fhub.ex%D0%B0mple.org" to ParseError.INVALID_CHARACTERS,
            "familyhub://open?hub=https%3A%2F%2Fhub.example.org%20" to ParseError.INVALID_CHARACTERS,
            "familyhub://open?hub=https%3A%2F%2Fhub.example.org%3A0" to ParseError.BAD_PORT,
            "familyhub://open?hub=https%3A%2F%2Fhub.example.org&kind=admin" to ParseError.BAD_KIND,
            "familyhub://open?hub=https%3A%2F%2Fhub.example.org&kind=Device" to ParseError.BAD_KIND,
            "familyhub://open?hub=https%3A%2F%2Fhub.example.org&kind=" to ParseError.BAD_KIND,
            "familyhub://open?hub=https%3A%2F%2Fhub.example.org&kind" to ParseError.BAD_KIND,
            "familyhub://open?hub=https%3A%2F%2Fhub.example.org&kind=device&kind=device" to ParseError.BAD_KIND,
        )
        for ((text, error) in cases) assertThrows(error, text) { parse(text) }
    }

    @Test
    fun theAppSchemeMustBeACustomScheme() {
        val appLink = "familyhub://open?hub=https%3A%2F%2Fhub.example.org"
        assertThrows(ParseError.UNSUPPORTED, "empty") { HubLink.parse(appLink, "") }
        assertThrows(ParseError.UNSUPPORTED, "space") { HubLink.parse(appLink, "family hub") }
        assertThrows(ParseError.UNSUPPORTED, "digit first") { HubLink.parse(appLink, "1familyhub") }
        // https is never the app's scheme: an https link is always a web link (`open` is no host).
        assertThrows(ParseError.BAD_HOST, "https") {
            HubLink.parse("https://open?hub=https%3A%2F%2Fhub.example.org", "https")
        }
        assertEquals(
            "https://hub.example.org",
            HubLink.parse("fh.app-1+x://open?hub=https%3A%2F%2Fhub.example.org", "fh.app-1+x").hub.string,
        )
    }

    // QR codes

    @Test
    fun aQrCodeHoldsEitherForm() {
        val web = "https://hub.example.org/join#t=$TOKEN"
        val app = "familyhub://open?hub=https%3A%2F%2Fhub.example.org&kind=invite"
        assertEquals(TOKEN, parse(web).token?.value)
        assertEquals(HubLink.Open(origin("https://hub.example.org"), Kind.INVITE), parse(app))
        assertThrows(ParseError.UNSUPPORTED, "wifi") { parse("WIFI:S:home;T:WPA;P:secret;;") }
        assertThrows(ParseError.INVALID_CHARACTERS, "prose") { parse("Alice's hub: $web") }
    }

    /**
     * An internationalized host is kept as the `xn--` text it was written in: Foundation's `host` would decode it
     * into the letters it imitates, so the app never asks Foundation.
     */
    @Test
    fun punycodeStaysPunycode() {
        val cases = listOf(
            "https://xn--80ak6aa92e.com/join#t=$TOKEN" to "https://xn--80ak6aa92e.com", // a look-alike of apple.com
            "https://XN--80AK6AA92E.COM:8443/join#t=$TOKEN" to "https://xn--80ak6aa92e.com:8443",
            "https://xn--hb-1ka.example.org/join#t=$TOKEN" to "https://xn--hb-1ka.example.org",
            "https://hub.XN--e1afmkfd.org/join#t=$TOKEN" to "https://hub.xn--e1afmkfd.org",
            "familyhub://open?hub=https%3A%2F%2Fxn--80ak6aa92e.com" to "https://xn--80ak6aa92e.com",
        )
        for ((text, canonical) in cases) {
            val hub = parse(text).hub
            assertEquals(text, canonical, hub.string)
            assertTrue(text, hub.host.all { it.code < 0x80 })
            // Swift checks `hub.url.absoluteString`; here the URL text is read back by java.net.URI.
            assertEquals(text, canonical, URI(hub.string).toString())
            assertNotEquals(text, HubOrigin.parse("https://apple.com"), hub)
        }
    }

    @Test
    fun anEscapedHostInAnAppLinkIsRefused() {
        val texts = listOf(
            "familyhub://open?hub=https%3A%2F%2Fhub.example.org%2522x",
            "familyhub://open?hub=https%3A%2F%2Fhub.example.org%252e",
            "familyhub://open?hub=https%3A%2F%2Fhub.example.org%22x",
        )
        for (text in texts) {
            if (errorOf { parse(text) } == null) fail("parsed: $text")
        }
    }

    /**
     * Swift goes through `DiscoveryTests.doc(…).origin`, which is `HubOrigin(gatekeeper.publicURL)`
     * (`Discovery.swift:142`). Discovery is ported in T1.2; until then `published` reads `public_url` the way
     * `Discovery.origin` does.
     */
    @Test
    fun aLinkAndDiscoveryAgreeOnlyOnTheCanonicalOrigin() {
        fun published(publicUrl: String): HubOrigin? = HubOrigin.parse(publicUrl)
        val link = parse("HTTPS://Hub.Example.ORG:443/join#t=$TOKEN").hub
        assertEquals(link, published("https://hub.example.org"))
        assertEquals(link, published("https://HUB.example.org:443/"))
        // Another hub, or an origin that is no origin: never equal to a link's.
        assertNotEquals(link, published("https://hub.example.org:8443"))
        assertNull(published("https://hub.example.org."))
        assertNull(published("https://hub.example.org%22x"))
        assertNull(published("https://127.0.0.1"))
        assertNull(published("https://[::1]"))
        // Punycode matches punycode and only that: the Unicode spelling is no origin to compare with.
        val punycode = parse("https://xn--80ak6aa92e.com/join#t=$TOKEN").hub
        assertEquals(punycode, published("https://xn--80ak6aa92e.com"))
        assertEquals(punycode, published("https://XN--80AK6AA92E.com/"))
        assertNull(published("https://\u0430\u0440\u0440\u04CF\u0435.com"))
    }

    /** Whatever the link parser accepts, `HubOrigin.parse` accepts in the same form, and the other way round: one
     *  rule. */
    @Test
    fun theLinkParserAndHubOriginAgree() {
        val texts = listOf(
            "https://hub.example.org", "HTTPS://HUB.EXAMPLE.ORG:443", "https://hub.example.org:8443",
            "https://xn--80ak6aa92e.com", "https://a.b", "https://%68ub.example.org", "https://hub.example.org%22x",
            "https://127.0.0.1", "https://[::1]", "https://hub.example.org.", "https://hub", "https://a_b.example.org",
            "https://hub.example.org:0", "https://hub.example.org:65536", "https://u@hub.example.org",
            "http://hub.example.org", "https://hub.example.org/x", "https://",
        )
        for (text in texts) {
            val fromLink = try {
                HubLink.origin(text)
            } catch (_: HubLink.ParseException) {
                null
            }
            assertEquals(text, HubOrigin.parse(text), fromLink)
        }
    }

    /** The one difference, on purpose: `HubOrigin.parse` takes a single trailing `/` (a stored or published origin),
     *  the link parser's origin means no path at all. */
    @Test
    fun onlyATrailingSlashSetsThemApart() {
        assertEquals(HubOrigin.parse("https://hub.example.org"), HubOrigin.parse("https://hub.example.org/"))
        assertThrows(ParseError.NOT_AN_ORIGIN, "slash") { HubLink.origin("https://hub.example.org/") }
    }

    // Origins

    @Test
    fun anOriginIsReadStrictly() {
        val cases = listOf(
            "https://hub.example.org" to "https://hub.example.org",
            "HTTPS://HUB.EXAMPLE.ORG" to "https://hub.example.org",
            "https://hub.example.org:443" to "https://hub.example.org",
            "https://hub.example.org:8443" to "https://hub.example.org:8443",
            "HtTpS://HuB.ExAmPlE.OrG:8443" to "https://hub.example.org:8443",
            "https://xn--80ak6aa92e.com" to "https://xn--80ak6aa92e.com",
            "https://XN--80AK6AA92E.COM:443" to "https://xn--80ak6aa92e.com",
        )
        for ((text, canonical) in cases) {
            val origin = HubLink.origin(text)
            assertEquals(text, canonical, origin.string)
            assertEquals(text, HubOrigin.parse(canonical), origin)
        }
    }

    @Test
    fun anOriginWithAnythingElseIsRefused() {
        val cases = listOf(
            "https://hub.example.org/" to ParseError.NOT_AN_ORIGIN,
            "https://hub.example.org/join" to ParseError.NOT_AN_ORIGIN,
            "https://hub.example.org?x" to ParseError.NOT_AN_ORIGIN,
            "https://hub.example.org#x" to ParseError.NOT_AN_ORIGIN,
            "hub.example.org" to ParseError.NOT_AN_ORIGIN,
            "wss://hub.example.org" to ParseError.NOT_AN_ORIGIN,
            "http://hub.example.org" to ParseError.NOT_HTTPS,
            "https://alice@hub.example.org" to ParseError.USER_INFO,
            "https://hub.example.org:" to ParseError.BAD_PORT,
            "https://10.0.0.1" to ParseError.BAD_HOST,
            "https://hub.ex\u0430mple.org" to ParseError.INVALID_CHARACTERS,
            "https://[::1]" to ParseError.BAD_HOST,
            "https://[::1]:8443" to ParseError.BAD_HOST,
            "https://127.0.0.1:8443" to ParseError.BAD_HOST,
            "https://hub.example.org." to ParseError.BAD_HOST,
            "https://hub..example.org" to ParseError.BAD_HOST,
            "https://hub.example.org%22x" to ParseError.BAD_HOST,
            "https://hub.example.org%2e" to ParseError.BAD_HOST,
            "https://hub%2eexample.org" to ParseError.BAD_HOST,
            "https://hub.example.org:%34%34%33" to ParseError.BAD_PORT,
            "https://hub.example.org:0" to ParseError.BAD_PORT,
            "https://hub.example.org:08443" to ParseError.BAD_PORT,
            "https://hub.example.org:65536" to ParseError.BAD_PORT,
            "https://hub.example.org:443/" to ParseError.NOT_AN_ORIGIN,
            "https://alice:pw@hub.example.org" to ParseError.USER_INFO,
            "https://hub.example.org@evil.example" to ParseError.USER_INFO,
            " https://hub.example.org" to ParseError.INVALID_CHARACTERS,
            "https://hub.example.org " to ParseError.INVALID_CHARACTERS,
            "https://hub.example.org\n" to ParseError.INVALID_CHARACTERS,
            "https://${"a".repeat(64)}.example.org" to ParseError.BAD_HOST,
            "https://hub.example.org/?" to ParseError.NOT_AN_ORIGIN,
            "HTTP://hub.example.org" to ParseError.NOT_HTTPS,
        )
        for ((text, error) in cases) assertThrows(error, text) { HubLink.origin(text) }
    }

    // The token is a secret

    /** Swift also checks `String(reflecting:)` and `dump`; Kotlin has `toString` only, on the link and the token. */
    @Test
    fun printingALinkNeverShowsItsToken() {
        val link = parse("https://hub.example.org/join#t=$TOKEN")
        val token = link.token ?: throw AssertionError("no token")
        assertFalse(link.toString().contains(TOKEN))
        assertFalse("$token".contains(TOKEN))
        assertFalse(listOf(link).toString().contains(TOKEN))
    }
}
