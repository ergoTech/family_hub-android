package familyhub.hubkit.auth

import familyhub.hubkit.auth.AppConnectCallback.ParseError
import familyhub.hubkit.client.HubOrigin
import familyhub.hubkit.links.HubLink
import kotlinx.coroutines.runBlocking
import kotlinx.serialization.json.JsonObject
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Test
import java.time.Instant

/**
 * App connect: PKCE, the page's URLs, the callback. `AppConnectTests` of
 * `fh:ios/HubKit/Tests/HubKitTests/AppConnect/AppConnectTests.swift` (family-hub `8b0179f`), case by case, without
 * `aRandomSourceFailureIsAnError` (`SecureRandom` does not fail) and `anOpenLinkHasNoTokenSoNoJoinURL` (here the type says it:
 * the page takes a `HubLink.Join`).
 */
class AppConnectTest {
    private val verifier = "dBjftJeZ4CVP-mB92K27uhbUJU1p1r_wW1gFWFOEjXk"
    private val challenge = "E9Melhoa2OwvFrEMTJguCHaoeK1t8URWbuGJSstw-cM"
    private val state = "c3RhdGUtMTYtYnl0ZXM"
    private val code = "A".repeat(43)
    private val issuer = "https%3A%2F%2Fhub.example.org"
    private val hub = HubOrigin.parse("https://hub.example.org")!!
    private val pkce = AppConnectPkce.of(verifier, state)!!

    // PKCE

    @Test
    fun theChallengeIsRfc7636AppendixB() {
        assertEquals(challenge, AppConnectPkce.challenge(verifier))
        assertEquals(challenge, pkce.challenge)
    }

    @Test
    fun aMadeSetHasTheRightShapes() {
        val a = AppConnectPkce.make()
        val b = AppConnectPkce.make()
        assertTrue(AppConnectPkce.isBase64Url(a.verifier, 43..43))
        assertTrue(AppConnectPkce.isBase64Url(a.challenge, 43..43))
        assertTrue(AppConnectPkce.isBase64Url(a.state, 22..22))
        assertEquals(AppConnectPkce.challenge(a.verifier), a.challenge)
        assertNotEquals(a.verifier, b.verifier)
        assertNotEquals(a.state, b.state)
    }

    @Test
    fun theRandomBytesAreThirtyTwoAndSixteen() {
        val asked = mutableListOf<Int>()
        AppConnectPkce.make { count ->
            asked += count
            ByteArray(count) { -1 }
        }
        assertEquals(listOf(32, 16), asked)
    }

    @Test
    fun aKnownSetIsChecked() {
        assertNull(AppConnectPkce.of(verifier.dropLast(1), state))
        assertNull(AppConnectPkce.of(verifier + "A", state))
        assertNull(AppConnectPkce.of(verifier, "short"))
        assertNull(AppConnectPkce.of(verifier.dropLast(1) + "+", state))
    }

    @Test
    fun theVerifierIsNeverPrinted() {
        assertFalse("$pkce".contains(verifier))
    }

    // The page's URLs

    @Test
    fun theConnectUrlCarriesTheValuesInTheFragment() {
        val url = AppConnect.pageUrl(hub, pkce)
        assertEquals("https://hub.example.org/connect-app#c=$challenge&s=$state", url)
        assertFalse(url.contains(verifier))
    }

    @Test
    fun aPortStaysInTheUrl() {
        val url = AppConnect.pageUrl(HubOrigin.parse("https://hub.example.org:8443")!!, pkce)
        assertTrue(url, url.startsWith("https://hub.example.org:8443/connect-app#"))
    }

    @Test
    fun aJoinLinkContinuesOnThePageWithItsToken() {
        val token = "t".repeat(43)
        val link = HubLink.parse("https://hub.example.org/join#t=$token", "familyhub") as HubLink.Join
        assertEquals("https://hub.example.org/join#t=$token&c=$challenge&s=$state", AppConnect.pageUrl(link, pkce))
    }

    // The callback

    private fun read(url: String, state: String = this.state, issuer: HubOrigin = hub) =
        AppConnectCallback.read(url, "familyhub", state, issuer)

    private fun refusal(url: String): ParseError =
        assertThrows(url, AppConnectCallback.ParseException::class.java) { read(url) }.error

    @Test
    fun anApprovalGivesTheCodeAndTheIssuer() {
        val callback = read("familyhub://connect?code=$code&state=$state&iss=$issuer")
        assertEquals(code, (callback as AppConnectCallback.Approved).code.value)
        assertEquals(hub, callback.issuer)
        // The order of the parameters does not matter; the scheme and host are case-insensitive.
        assertEquals(callback, read("FamilyHub://Connect?iss=$issuer&state=$state&code=$code"))
    }

    @Test
    fun aCancelIsQuiet() {
        assertEquals(AppConnectCallback.Cancelled(hub), read("familyhub://connect?error=cancelled&state=$state&iss=$issuer"))
    }

    @Test
    fun theIssuerIsReadLikeAHubOrigin() {
        // Upper case and a raw (not percent-encoded) origin read the same; a port is part of the origin.
        assertEquals(hub, read("familyhub://connect?error=cancelled&state=$state&iss=HTTPS%3A%2F%2FHub.Example.ORG").issuer)
        assertEquals(hub, read("familyhub://connect?error=cancelled&state=$state&iss=https://hub.example.org").issuer)
        val port = HubOrigin.parse("https://hub.example.org:8443")!!
        val url = "familyhub://connect?error=cancelled&state=$state&iss=https%3A%2F%2Fhub.example.org%3A8443"
        assertEquals(port, read(url, issuer = port).issuer)
    }

    @Test
    fun aWrongStateIsRefusedForBothForms() {
        val other = "b3RoZXItc3RhdGUtMTY"
        assertEquals(ParseError.STATE_MISMATCH, refusal("familyhub://connect?code=$code&state=$other&iss=$issuer"))
        assertEquals(ParseError.STATE_MISMATCH, refusal("familyhub://connect?error=cancelled&state=$other&iss=$issuer"))
    }

    @Test
    fun anotherIssuerIsRefusedForBothForms() {
        val others = listOf(
            "https%3A%2F%2Fhub.example.net", // another hub
            "https%3A%2F%2Fhub.example.org%3A8443", // the same host on another port
            "https%3A%2F%2Fsub.hub.example.org", // a subdomain
            "https%3A%2F%2Fexample.org", // a parent domain
            "https%3A%2F%2Fhub.example.org.evil.net", // a look-alike
        )
        for (other in others) {
            assertEquals(ParseError.ISSUER_MISMATCH, refusal("familyhub://connect?code=$code&state=$state&iss=$other"))
            assertEquals(ParseError.ISSUER_MISMATCH, refusal("familyhub://connect?error=cancelled&state=$state&iss=$other"))
        }
    }

    @Test
    fun theStateIsCheckedBeforeTheIssuer() {
        val url = "familyhub://connect?code=$code&state=b3RoZXItc3RhdGUtMTY&iss=https%3A%2F%2Fhub.example.net"
        assertEquals(ParseError.STATE_MISMATCH, refusal(url))
    }

    /** The malformed callbacks, `%CODE`, `%STATE` and `%ISS` standing for the good values. */
    private val malformed = listOf(
        "other://connect?code=%CODE&state=%STATE&iss=%ISS" to ParseError.NOT_A_CONNECT_CALLBACK,
        "https://connect?code=%CODE&state=%STATE&iss=%ISS" to ParseError.NOT_A_CONNECT_CALLBACK,
        "familyhub://open?code=%CODE&state=%STATE&iss=%ISS" to ParseError.NOT_A_CONNECT_CALLBACK,
        "familyhub://connect/?code=%CODE&state=%STATE&iss=%ISS" to ParseError.NOT_A_CONNECT_CALLBACK,
        "familyhub://connect/x?code=%CODE&state=%STATE&iss=%ISS" to ParseError.NOT_A_CONNECT_CALLBACK,
        "familyhub://connect.evil?code=%CODE&state=%STATE&iss=%ISS" to ParseError.NOT_A_CONNECT_CALLBACK,
        "familyhub://user@connect?code=%CODE&state=%STATE&iss=%ISS" to ParseError.NOT_A_CONNECT_CALLBACK,
        "familyhub://connect:1?code=%CODE&state=%STATE&iss=%ISS" to ParseError.NOT_A_CONNECT_CALLBACK,
        "familyhub://connect" to ParseError.NOT_A_CONNECT_CALLBACK,
        "familyhub://connect#code=%CODE&state=%STATE&iss=%ISS" to ParseError.NOT_A_CONNECT_CALLBACK,
        "familyhub://connect?code=%CODE&state=%STATE&iss=%ISS#x" to ParseError.NOT_A_CONNECT_CALLBACK,
        "familyhub:connect?code=%CODE&state=%STATE&iss=%ISS" to ParseError.NOT_A_CONNECT_CALLBACK,
        // A missing `iss`, in either form, is refused: no callback without an issuer.
        "familyhub://connect?code=%CODE&state=%STATE" to ParseError.BAD_PARAMETERS,
        "familyhub://connect?error=cancelled&state=%STATE" to ParseError.BAD_PARAMETERS,
        "familyhub://connect?code=%CODE&iss=%ISS" to ParseError.BAD_PARAMETERS,
        "familyhub://connect?state=%STATE&iss=%ISS" to ParseError.BAD_PARAMETERS,
        // A repeated `iss` is refused, even with the same value.
        "familyhub://connect?code=%CODE&state=%STATE&iss=%ISS&iss=%ISS" to ParseError.BAD_PARAMETERS,
        "familyhub://connect?code=%CODE&state=%STATE&iss=%ISS&iss=https%3A%2F%2Fhub.example.net" to ParseError.BAD_PARAMETERS,
        "familyhub://connect?error=cancelled&state=%STATE&iss=%ISS&iss=%ISS" to ParseError.BAD_PARAMETERS,
        "familyhub://connect?code=%CODE&state=%STATE&iss=%ISS&x=1" to ParseError.BAD_PARAMETERS,
        "familyhub://connect?code=%CODE&code=%CODE&state=%STATE&iss=%ISS" to ParseError.BAD_PARAMETERS,
        "familyhub://connect?code=%CODE&error=cancelled&state=%STATE" to ParseError.BAD_PARAMETERS,
        "familyhub://connect?code=%CODE&error=cancelled&state=%STATE&iss=%ISS" to ParseError.BAD_PARAMETERS,
        "familyhub://connect?code=%CODE&state=%STATE&state=%STATE&iss=%ISS" to ParseError.BAD_PARAMETERS,
        "familyhub://connect?code=%CODE&&state=%STATE&iss=%ISS" to ParseError.BAD_PARAMETERS,
        "familyhub://connect?code&state=%STATE&iss=%ISS" to ParseError.BAD_PARAMETERS,
        "familyhub://connect?error=cancelled&state=%STATE&iss=%ISS&" to ParseError.BAD_PARAMETERS,
        "familyhub://connect?Code=%CODE&state=%STATE&iss=%ISS" to ParseError.BAD_PARAMETERS,
        "familyhub://connect?code=%CODE&state=%STATE&ISS=%ISS" to ParseError.BAD_PARAMETERS,
        "familyhub://connect?code=short&state=%STATE&iss=%ISS" to ParseError.BAD_CODE,
        "familyhub://connect?code=%CODE0&state=%STATE&iss=%ISS" to ParseError.BAD_CODE,
        "familyhub://connect?code=%CODE%2B&state=%STATE&iss=%ISS" to ParseError.BAD_CODE,
        "familyhub://connect?code=%CODE&state=short&iss=%ISS" to ParseError.BAD_STATE,
        "familyhub://connect?error=denied&state=%STATE&iss=%ISS" to ParseError.UNKNOWN_ERROR,
        "familyhub://connect?error=&state=%STATE&iss=%ISS" to ParseError.UNKNOWN_ERROR,
        // A malformed `iss`: empty, not https, not an origin, an IP address, a path, a bad escape, escaped twice.
        "familyhub://connect?code=%CODE&state=%STATE&iss=" to ParseError.BAD_ISSUER,
        "familyhub://connect?code=%CODE&state=%STATE&iss=hub.example.org" to ParseError.BAD_ISSUER,
        "familyhub://connect?code=%CODE&state=%STATE&iss=http%3A%2F%2Fhub.example.org" to ParseError.BAD_ISSUER,
        "familyhub://connect?code=%CODE&state=%STATE&iss=https%3A%2F%2Fhub.example.org%2F" to ParseError.BAD_ISSUER,
        "familyhub://connect?code=%CODE&state=%STATE&iss=https%3A%2F%2Fhub.example.org%2Fconnect-app" to ParseError.BAD_ISSUER,
        "familyhub://connect?code=%CODE&state=%STATE&iss=https%3A%2F%2F192.168.1.10" to ParseError.BAD_ISSUER,
        "familyhub://connect?code=%CODE&state=%STATE&iss=https%3A%2F%2Flocalhost" to ParseError.BAD_ISSUER,
        "familyhub://connect?code=%CODE&state=%STATE&iss=https%3A%2F%2Fu%40hub.example.org" to ParseError.BAD_ISSUER,
        "familyhub://connect?code=%CODE&state=%STATE&iss=https%3A%2F%2Fhub.example.org%3Fx%3D1" to ParseError.BAD_ISSUER,
        "familyhub://connect?code=%CODE&state=%STATE&iss=https%253A%252F%252Fhub.example.org" to ParseError.BAD_ISSUER,
        "familyhub://connect?code=%CODE&state=%STATE&iss=https%3A%2F%2Fhub.example.org%2" to ParseError.BAD_ISSUER,
        "familyhub://connect?code=%CODE&state=%STATE&iss=https%3A%2F%2Fhub.example.org%20" to ParseError.BAD_ISSUER,
        "familyhub://connect?code=%CODE&state=%STATE&iss=https%3A%2F%2Fh%C3%BCb.example.org" to ParseError.BAD_ISSUER,
        "familyhub://connect?error=cancelled&state=%STATE&iss=%00" to ParseError.BAD_ISSUER,
    )

    /** [text] with its placeholders filled in. */
    private fun filled(text: String): String = text
        .replace("%CODE0", code + "A")
        .replace("%CODE%2B", code.dropLast(1) + "%2B")
        .replace("%CODE", code)
        .replace("%STATE", state)
        .replace("%ISS", issuer)

    @Test
    fun aMalformedCallbackIsRefused() {
        for ((text, expected) in malformed) assertEquals(text, expected, refusal(filled(text)))
    }

    @Test
    fun theParserAloneLeavesTheStateAndTheIssuerToTheCaller() {
        val parsed = AppConnectCallback.parse("familyhub://connect?code=$code&state=$state&iss=$issuer", "familyhub")
        assertEquals(state, parsed.state)
        assertEquals(hub, parsed.callback.issuer)
    }

    @Test
    fun anEmptySchemeMatchesNothing() {
        val e = assertThrows(AppConnectCallback.ParseException::class.java) {
            AppConnectCallback.read("://connect?error=cancelled&state=$state&iss=$issuer", "", state, hub)
        }
        assertEquals(ParseError.NOT_A_CONNECT_CALLBACK, e.error)
    }

    @Test
    fun theCodeIsNeverPrinted() {
        val callback = read("familyhub://connect?code=$code&state=$state&iss=$issuer")
        assertFalse("$callback".contains(code))
        val e = assertThrows(AppConnectCallback.ParseException::class.java) {
            read("familyhub://connect?code=$code&state=$state&iss=$issuer&x=1")
        }
        assertFalse("$e".contains(code))
    }

    // The registration with a grant (`AppConnectFlowTests.swift`, "AppAuthenticator")

    /** What the exchange answers. */
    @OptIn(AppConnectExchangeAnswer::class)
    private val grant = AppConnectToken("T".repeat(43), Instant.ofEpochSecond(1_800_000_600))

    private fun authenticator(store: AppKeyStore, verifier: UserVerifier) =
        AppAuthenticator(AuthTestVector.relyingParty, store, verifier)

    @Test
    fun theGrantRegistersWithoutAPrompt() {
        val log = AuthTestLog()
        val gate = AuthTestVerifier(log = log)
        val registration = authenticator(AuthTestKeyStore(log = log), gate).register(AuthTestVector.creationOptions(), grant)

        assertTrue(gate.reasons.isEmpty())
        assertEquals(listOf("create"), log.all)
        assertTrue(registration.key.isPending)
    }

    /** The credential still claims UV (0x04) with UP (0x01) and AT (0x40), as with a prompt: the hub's check does not change. */
    @Test
    fun theGrantsCredentialIsTheOneOfAnyRegistration() = runBlocking {
        fun flags(registration: AppAuthenticator.Registration): ByteArray {
            val response = credentialObject(registration.credential).getValue("response") as JsonObject
            // `attestationObject` up to the sign count: the CBOR head, the RP ID's hash and the flags.
            return response.bytes("attestationObject").copyOf(30 + 32 + 1 + 4)
        }
        val granted = authenticator(InMemoryAppKeyStore(), AuthTestVerifier()).register(AuthTestVector.creationOptions(), grant)
        val prompted = authenticator(InMemoryAppKeyStore(), AuthTestVerifier()).register(AuthTestVector.creationOptions(), "Connect")

        assertArrayEquals(flags(prompted), flags(granted))
        assertEquals(0x45, flags(granted)[62].toInt())
    }

    @Test
    fun theGrantRegistrationKeepsTheRefusalsOfTheOrdinaryOne() {
        val log = AuthTestLog()
        val store = AuthTestKeyStore(log = log)
        val authenticator = authenticator(store, AuthTestVerifier(log = log))
        val wrong = assertThrows(PasskeyException::class.java) {
            authenticator.register(AuthTestVector.creationOptions(rpId = "evil.example.net"), grant)
        }
        assertEquals(PasskeyError.WRONG_RELYING_PARTY, wrong.error)
        assertTrue("nothing kept", log.all.isEmpty())

        val first = authenticator.register(AuthTestVector.creationOptions(), grant)
        authenticator.commit(first.key)
        val again = assertThrows(PasskeyException::class.java) {
            authenticator.register(AuthTestVector.creationOptions(exclude = listOf(first.key.credentialId)), grant)
        }
        assertEquals(PasskeyError.ALREADY_REGISTERED, again.error)
    }

    @Test
    fun everyOtherUseOfTheAuthenticatorStillAsks() = runBlocking {
        val gate = AuthTestVerifier()
        val authenticator = authenticator(InMemoryAppKeyStore(), gate)
        authenticator.commit(authenticator.register(AuthTestVector.creationOptions(), grant).key)
        assertTrue(gate.reasons.isEmpty())

        authenticator.assert(AuthTestVector.requestOptions(), reason = "Sign in")
        authenticator.register(AuthTestVector.creationOptions(), "Ordinary")

        assertEquals(listOf("Sign in", "Ordinary"), gate.reasons)
    }

    @Test
    fun aGrantIsNeverPrinted() {
        assertFalse("$grant".contains(grant.token))
    }
}
