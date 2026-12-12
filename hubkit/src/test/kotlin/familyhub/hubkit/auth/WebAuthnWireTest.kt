package familyhub.hubkit.auth

import familyhub.hubkit.client.HubOrigin
import familyhub.hubkit.discovery.DiscoveryDocument
import familyhub.hubkit.models.WebAuthnOptions
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Test
import java.math.BigInteger
import java.security.AlgorithmParameters
import java.security.KeyFactory
import java.security.KeyPairGenerator
import java.security.MessageDigest
import java.security.interfaces.ECPublicKey
import java.security.spec.ECGenParameterSpec
import java.security.spec.ECParameterSpec
import java.security.spec.ECPoint
import java.security.spec.ECPublicKeySpec
import java.util.UUID

/**
 * The WebAuthn wire format of the app authenticator (`gk:docs/NATIVE.md`, "The app authenticator"), with the inputs of
 * the gatekeeper's test vector. Ported from `fh:ios/HubKit/Tests/HubKitTests/Auth/WebAuthnRequestTests.swift` and the
 * layout checks of `AppAuthenticatorVectorTests.swift` (family-hub v1.11.0). The vector file itself is checked in
 * `:vectors`.
 */
class WebAuthnWireTest {
    // The inputs of the vector (`gk:auth/testdata/app-authenticator.json`, mcp-gatekeeper v0.9.0).
    private val rpId = "hub.example.org"
    private val origin = "https://hub.example.org"
    private val userHandle = "per_alice22222222222".encodeToByteArray()
    private val xHex = "2816d0c36cd14defc1332f6663b42d7f66cf933ce9a513cefbad28951722f26c"
    private val yHex = "ea9fcbfee1289d1dbe824ab4bf63454935c00677bc84337f32d354dc3a935241"
    private val registrationChallenge = "4k7-hZC46Gwx9KcpAiGMbqaalGnH2Djeo-2vhZag7rE"
    private val assertionChallenge = "KOpOJaKgPdq5xFZgAOp-AbNwAzqodTp2N-nVXto-0OE"
    private val credentialIdText = "w_CxWcBnANjEfP9GMykXOVSTVGV7mBj-PkZs4ljFMjs"

    private val relyingParty = RelyingParty.of(rpId, HubOrigin.parse(origin)!!)
    private val publicKey = publicKey(xHex, yHex)

    // base64url

    @Test
    fun everyLengthRoundTrips() {
        for (length in 0..70) {
            val data = ByteArray(length) { (it * 37 + 11).toByte() }
            val text = WebAuthnWire.base64Url(data)
            assertTrue(text, !text.contains('=') && !text.contains('+') && !text.contains('/'))
            assertArrayEquals("length $length", data, WebAuthnWire.decodeBase64Url(text))
        }
        assertEquals("-_8", WebAuthnWire.base64Url(byteArrayOf(0xFB.toByte(), 0xFF.toByte())))
    }

    @Test
    fun decodingIsStrict() {
        val texts = listOf(
            "cGVyX2FsaWNlMjIyMjIyMjIyMjI=", // padding
            "4k7+hZC46Gwx9KcpAiGMbqaalGnH2Djeo/2vhZag7rE", // the standard alphabet
            "A", "AAAAA", // a length no encoding has
            "AB", "AAB", // unused bits that are not zero: not canonical
            " AAAA", "AA AA", "AAAA\n", // white space
            "AA\u00C4A", // not ASCII
        )
        for (text in texts) assertNull(text, WebAuthnWire.decodeBase64Url(text))
    }

    @Test
    fun aChallengeIsAtLeastSixteenBytes() {
        assertNull(WebAuthnWire.Challenge.of(WebAuthnWire.base64Url(ByteArray(15))))
        assertArrayEquals(ByteArray(16), WebAuthnWire.Challenge.of(WebAuthnWire.base64Url(ByteArray(16)))?.bytes)
        assertNull(WebAuthnWire.Challenge.of(""))
    }

    // The server's options

    @Test
    fun theRequestsReadTheServersOptions() {
        val excluded = ByteArray(32) { 1 }
        val creation = WebAuthnWire.creationRequest(
            creationOptions(
                """"excludeCredentials":[{"type":"public-key","id":"${WebAuthnWire.base64Url(excluded)}",""" +
                    """"transports":["internal","hybrid"]},{"type":"something-else","id":"AQID"}]""",
            ),
            rpId,
        )
        assertArrayEquals(hex("e24efe8590b8e86c31f4a72902218c6ea69a9469c7d838dea3edaf8596a0eeb1"), creation.challenge.bytes)
        assertEquals(registrationChallenge, creation.challenge.text)
        assertArrayEquals(userHandle, creation.userId)
        assertEquals("Alice", creation.userName)
        assertEquals("Alice", creation.userDisplayName)
        assertEquals("only public-key descriptors", 1, creation.excludedCredentialIds.size)
        assertArrayEquals(excluded, creation.excludedCredentialIds.single())

        val allowed = ByteArray(32) { 2 }
        val request = WebAuthnWire.assertionRequest(
            requestOptions(""""allowCredentials":[{"type":"public-key","id":"${WebAuthnWire.base64Url(allowed)}"}]"""),
            rpId,
        )
        assertArrayEquals(allowed, request.allowedCredentialIds.single())
        assertEquals(assertionChallenge, request.challenge.text)
        assertTrue(WebAuthnWire.assertionRequest(requestOptions(), rpId).allowedCredentialIds.isEmpty())
        val noRpId = WebAuthnWire.assertionRequest(
            options("""{"challenge":"$assertionChallenge","userVerification":"required"}"""),
            rpId,
        )
        assertEquals("an absent rpId means the hub's", assertionChallenge, noRpId.challenge.text)
    }

    @Test
    fun aUserWithoutNamesHasEmptyOnes() {
        val request = WebAuthnWire.creationRequest(
            options(
                """{"rp":{"id":"$rpId"},"user":{"id":"${WebAuthnWire.base64Url(userHandle)}","name":"Alice"},""" +
                    """"challenge":"$registrationChallenge","pubKeyCredParams":[{"type":"public-key","alg":-7}]}""",
            ),
            rpId,
        )
        assertEquals("Alice", request.userDisplayName)
        val nameless = WebAuthnWire.creationRequest(
            options(
                """{"rp":{"id":"$rpId"},"user":{"id":"${WebAuthnWire.base64Url(userHandle)}"},""" +
                    """"challenge":"$registrationChallenge","pubKeyCredParams":[{"type":"public-key","alg":-7}]}""",
            ),
            rpId,
        )
        assertEquals("", nameless.userName)
        assertEquals("", nameless.userDisplayName)
    }

    @Test
    fun anotherRelyingPartyIsRefused() {
        assertRefused(PasskeyError.WRONG_RELYING_PARTY) { WebAuthnWire.creationRequest(creationOptions(), "demo.example.net") }
        assertRefused(PasskeyError.WRONG_RELYING_PARTY) { WebAuthnWire.assertionRequest(requestOptions(), "demo.example.net") }
        assertRefused(PasskeyError.WRONG_RELYING_PARTY) {
            WebAuthnWire.creationRequest(creationOptions(rp = """{"name":"Family Hub"}"""), rpId)
        }
    }

    @Test
    fun creationWithoutES256IsRefused() {
        for (parameters in listOf("[]", """[{"type":"public-key","alg":-257}]""", """[{"type":"other","alg":-7}]""")) {
            assertRefused(PasskeyError.UNSUPPORTED_ALGORITHM, parameters) {
                WebAuthnWire.creationRequest(creationOptions(parameters = parameters), rpId)
            }
        }
        assertRefused(PasskeyError.UNSUPPORTED_ALGORITHM) {
            WebAuthnWire.creationRequest(
                options(
                    """{"rp":{"id":"$rpId"},"user":{"id":"${WebAuthnWire.base64Url(userHandle)}"},""" +
                        """"challenge":"$registrationChallenge"}""",
                ),
                rpId,
            )
        }
    }

    @Test
    fun malformedOptionsAreRefused() {
        val longUser = WebAuthnWire.base64Url(ByteArray(65))
        val cases = listOf(
            "not JSON" to { WebAuthnWire.creationRequest(WebAuthnOptions("{".encodeToByteArray()), rpId) },
            "an array" to { WebAuthnWire.assertionRequest(options("[]"), rpId) },
            "a short challenge" to { WebAuthnWire.assertionRequest(options("""{"challenge":"AAAA"}"""), rpId) },
            "no challenge" to { WebAuthnWire.assertionRequest(options("""{"rpId":"$rpId"}"""), rpId) },
            "a challenge of the standard alphabet" to {
                WebAuthnWire.assertionRequest(options("""{"challenge":"4k7+hZC46Gwx9KcpAiGMbqaalGnH2Djeo/2vhZag7rE"}"""), rpId)
            },
            "a number for rpId" to {
                WebAuthnWire.assertionRequest(options("""{"challenge":"$assertionChallenge","rpId":1}"""), rpId)
            },
            "an empty allowed id" to {
                WebAuthnWire.assertionRequest(requestOptions(""""allowCredentials":[{"type":"public-key","id":""}]"""), rpId)
            },
            "an allowed id that is not base64url" to {
                WebAuthnWire.assertionRequest(requestOptions(""""allowCredentials":[{"type":"public-key","id":"A="}]"""), rpId)
            },
            "a descriptor of another type without an id" to {
                WebAuthnWire.assertionRequest(requestOptions(""""allowCredentials":[{"type":"other"}]"""), rpId)
            },
            "an empty user id" to { WebAuthnWire.creationRequest(creationOptions(userId = ""), rpId) },
            "a user id of 65 bytes" to { WebAuthnWire.creationRequest(creationOptions(userId = longUser), rpId) },
            "a fractional alg" to {
                WebAuthnWire.creationRequest(creationOptions(parameters = """[{"type":"public-key","alg":-7.5}]"""), rpId)
            },
            "an alg beyond 64 bits" to {
                WebAuthnWire.creationRequest(creationOptions(parameters = """[{"type":"public-key","alg":1e100}]"""), rpId)
            },
            "a boolean alg" to {
                WebAuthnWire.creationRequest(creationOptions(parameters = """[{"type":"public-key","alg":true}]"""), rpId)
            },
            "alg in quotes" to {
                WebAuthnWire.creationRequest(creationOptions(parameters = """[{"type":"public-key","alg":"-7"}]"""), rpId)
            },
            "no rp" to {
                WebAuthnWire.creationRequest(
                    options(
                        """{"user":{"id":"${WebAuthnWire.base64Url(userHandle)}"},"challenge":"$registrationChallenge",""" +
                            """"pubKeyCredParams":[{"type":"public-key","alg":-7}]}""",
                    ),
                    rpId,
                )
            },
            "a duplicate key" to {
                WebAuthnWire.assertionRequest(
                    options("""{"challenge":"$assertionChallenge","challenge":"$registrationChallenge"}"""),
                    rpId,
                )
            },
        )
        for ((what, read) in cases) assertRefused(PasskeyError.INVALID_OPTIONS, what) { read() }
        assertEquals(64, WebAuthnWire.creationRequest(creationOptions(userId = WebAuthnWire.base64Url(ByteArray(64))), rpId).userId.size)
    }

    @Test
    fun algIsReadAsFoundationReadsAnInt() {
        // Foundation's JSONDecoder reads these as the Int -7 (checked on macOS 26), and an Int is 64 bits on iOS.
        for (alg in listOf("-7", "-7.0", "-7e0", "-70e-1", "-0.7E1")) {
            val parameters = """[{"type":"x","alg":8589934592},{"type":"public-key","alg":$alg}]"""
            assertEquals(alg, registrationChallenge, WebAuthnWire.creationRequest(creationOptions(parameters = parameters), rpId).challenge.text)
        }
    }

    // clientDataJSON

    @Test
    fun clientDataJsonIsTheseMembersInThisOrder() {
        val create = WebAuthnWire.clientDataJson(
            WebAuthnWire.CeremonyType.CREATE,
            WebAuthnWire.Challenge.of(registrationChallenge)!!,
            relyingParty,
        )
        assertEquals(
            """{"type":"webauthn.create","challenge":"4k7-hZC46Gwx9KcpAiGMbqaalGnH2Djeo-2vhZag7rE",""" +
                """"origin":"https://hub.example.org","crossOrigin":false}""",
            create.decodeToString(),
        )
        val get = WebAuthnWire.clientDataJson(
            WebAuthnWire.CeremonyType.GET,
            WebAuthnWire.Challenge.of(assertionChallenge)!!,
            relyingParty,
        )
        assertEquals(
            """{"type":"webauthn.get","challenge":"KOpOJaKgPdq5xFZgAOp-AbNwAzqodTp2N-nVXto-0OE",""" +
                """"origin":"https://hub.example.org","crossOrigin":false}""",
            get.decodeToString(),
        )
    }

    // authenticatorData, COSE_Key, attestationObject

    @Test
    fun theCredentialIdIsTheHashOfTheUncompressedKey() {
        val uncompressed = byteArrayOf(0x04) + hex(xHex) + hex(yHex)
        assertArrayEquals(uncompressed, WebAuthnWire.uncompressedPoint(publicKey))
        val id = WebAuthnWire.credentialId(publicKey)
        assertEquals(32, id.size)
        assertArrayEquals(MessageDigest.getInstance("SHA-256").digest(uncompressed), id)
        assertEquals(credentialIdText, WebAuthnWire.base64Url(id))
    }

    @Test
    fun theAaguidIsTheAppsInTheOrderOfItsText() {
        assertEquals(UUID.fromString("ea9ba5e2-db21-4c93-aa9f-5bff64a5b17f"), WebAuthnWire.FAMILY_HUB_AAGUID)
        assertArrayEquals(hex("ea9ba5e2db214c93aa9f5bff64a5b17f"), WebAuthnWire.aaguidBytes(WebAuthnWire.FAMILY_HUB_AAGUID))
    }

    @Test
    fun theCoseKeyIs77BytesInCanonicalOrder() {
        val cose = WebAuthnWire.coseKey(publicKey)
        assertEquals(77, cose.size)
        assertArrayEquals(
            hex("a5010203262001215820") + hex(xHex) + hex("225820") + hex(yHex),
            cose,
        )
    }

    @Test
    fun theRegistrationAuthenticatorDataFollowsTheLayout() {
        val data = WebAuthnWire.registrationAuthenticatorData(rpId, WebAuthnWire.FAMILY_HUB_AAGUID, publicKey)
        assertEquals(164, data.size)
        assertArrayEquals(sha256(rpId.encodeToByteArray()), data.copyOfRange(0, 32))
        assertEquals(0x45.toByte(), data[32])
        val flags = data[32].toInt()
        assertTrue("UP", flags and 0x01 != 0)
        assertTrue("UV", flags and 0x04 != 0)
        assertTrue("AT", flags and 0x40 != 0)
        assertTrue("BE", flags and 0x08 == 0)
        assertTrue("BS", flags and 0x10 == 0)
        assertTrue("ED", flags and 0x80 == 0)
        assertArrayEquals("sign count 0", ByteArray(4), data.copyOfRange(33, 37))
        assertArrayEquals("AAGUID", hex("ea9ba5e2db214c93aa9f5bff64a5b17f"), data.copyOfRange(37, 53))
        assertArrayEquals("credential id length", byteArrayOf(0x00, 0x20), data.copyOfRange(53, 55))
        assertArrayEquals(WebAuthnWire.credentialId(publicKey), data.copyOfRange(55, 87))
        assertArrayEquals(WebAuthnWire.coseKey(publicKey), data.copyOfRange(87, 164))
    }

    @Test
    fun theAssertionAuthenticatorDataIs37Bytes() {
        val data = WebAuthnWire.assertionAuthenticatorData(rpId)
        assertArrayEquals(sha256(rpId.encodeToByteArray()) + byteArrayOf(0x05, 0, 0, 0, 0), data)
        assertEquals(37, data.size)
    }

    @Test
    fun theAttestationObjectIs194Bytes() {
        val authData = WebAuthnWire.registrationAuthenticatorData(rpId, WebAuthnWire.FAMILY_HUB_AAGUID, publicKey)
        val attestation = WebAuthnWire.attestationObject(authData)
        assertEquals(194, attestation.size)
        // map(3) · "fmt" "none" · "attStmt" {} · "authData" bytes(164)
        val head = hex("a3" + "63666d74" + "646e6f6e65" + "676174745374" + "6d74" + "a0" + "6861757468446174" + "61" + "58a4")
        assertArrayEquals(head, attestation.copyOfRange(0, 30))
        assertArrayEquals(authData, attestation.copyOfRange(30, 194))
    }

    @Test
    fun cborByteStringHeadsFollowTheLength() {
        assertArrayEquals(
            hex("a363666d74646e6f6e656761747453746d74a068617574684461746145") + ByteArray(5),
            WebAuthnWire.attestationObject(ByteArray(5)),
        )
        // The byte string's head starts at 28, after map(3), the members before it and the text "authData".
        val long = WebAuthnWire.attestationObject(ByteArray(300))
        assertArrayEquals(byteArrayOf(0x59, 0x01, 0x2C), long.copyOfRange(28, 31))
        assertEquals(31 + 300, long.size)
        assertArrayEquals(byteArrayOf(0x58, 0x18), WebAuthnWire.attestationObject(ByteArray(24)).copyOfRange(28, 30))
    }

    @Test
    fun theSignedDataIsAuthenticatorDataAndTheClientDataHash() {
        val authData = WebAuthnWire.assertionAuthenticatorData(rpId)
        val clientData = "{}".encodeToByteArray()
        assertArrayEquals(authData + sha256(clientData), WebAuthnWire.signedData(authData, clientData))
    }

    @Test
    fun aKeyOnAnotherCurveIsRefused() {
        val p384 = KeyPairGenerator.getInstance("EC").apply { initialize(ECGenParameterSpec("secp384r1")) }
            .generateKeyPair().public as ECPublicKey
        assertThrows(IllegalArgumentException::class.java) { WebAuthnWire.credentialId(p384) }
        assertThrows(IllegalArgumentException::class.java) { WebAuthnWire.coseKey(p384) }
    }

    @Test
    fun shortCoordinatesAreLeftPaddedWithZeros() {
        val generator = KeyPairGenerator.getInstance("EC").apply { initialize(ECGenParameterSpec("secp256r1")) }
        // About one key in 256 has an X below 2^248; 20 000 tries miss one with a chance below 10^-30.
        val key = generateSequence { generator.generateKeyPair().public as ECPublicKey }
            .take(20_000)
            .first { it.w.affineX.bitLength() <= 248 }
        val point = WebAuthnWire.uncompressedPoint(key)
        assertEquals(65, point.size)
        assertEquals(0.toByte(), point[1])
        assertEquals(key.w.affineX, BigInteger(1, point.copyOfRange(1, 33)))
        assertEquals(key.w.affineY, BigInteger(1, point.copyOfRange(33, 65)))
    }

    // The credential JSON

    @Test
    fun theRegistrationCredentialHasSortedKeys() {
        val credential = WebAuthnWire.registrationCredential(
            credentialId = WebAuthnWire.credentialId(publicKey),
            clientDataJson = byteArrayOf(1, 2, 3),
            attestationObject = byteArrayOf(4, 5, 6),
        )
        assertEquals(
            """{"authenticatorAttachment":"platform","clientExtensionResults":{},"id":"$credentialIdText",""" +
                """"rawId":"$credentialIdText","response":{"attestationObject":"BAUG","clientDataJSON":"AQID",""" +
                """"transports":["internal"]},"type":"public-key"}""",
            credential.decodeToString(),
        )
    }

    @Test
    fun theAssertionCredentialHasSortedKeysAndOmitsAnAbsentUserHandle() {
        val withHandle = WebAuthnWire.assertionCredential(
            credentialId = WebAuthnWire.credentialId(publicKey),
            clientDataJson = byteArrayOf(1, 2, 3),
            authenticatorData = byteArrayOf(4, 5, 6),
            signature = byteArrayOf(7, 8, 9),
            userHandle = userHandle,
        )
        assertEquals(
            """{"authenticatorAttachment":"platform","clientExtensionResults":{},"id":"$credentialIdText",""" +
                """"rawId":"$credentialIdText","response":{"authenticatorData":"BAUG","clientDataJSON":"AQID",""" +
                """"signature":"BwgJ","userHandle":"cGVyX2FsaWNlMjIyMjIyMjIyMjI"},"type":"public-key"}""",
            withHandle.decodeToString(),
        )
        val withoutHandle = WebAuthnWire.assertionCredential(
            credentialId = WebAuthnWire.credentialId(publicKey),
            clientDataJson = byteArrayOf(1, 2, 3),
            authenticatorData = byteArrayOf(4, 5, 6),
            signature = byteArrayOf(7, 8, 9),
            userHandle = null,
        )
        assertEquals(
            """{"authenticatorAttachment":"platform","clientExtensionResults":{},"id":"$credentialIdText",""" +
                """"rawId":"$credentialIdText","response":{"authenticatorData":"BAUG","clientDataJSON":"AQID",""" +
                """"signature":"BwgJ"},"type":"public-key"}""",
            withoutHandle.decodeToString(),
        )
    }

    @Test
    fun sortedJsonKeepsSlashesUnescaped() {
        val element = JsonObject(
            mapOf(
                "b" to JsonPrimitive("https://a/b"),
                "a" to JsonObject(mapOf("z" to JsonPrimitive(1), "y" to JsonPrimitive(2))),
            ),
        )
        assertEquals("""{"a":{"y":2,"z":1},"b":"https://a/b"}""", WebAuthnWire.encodeSorted(element).decodeToString())
    }

    // RelyingParty

    @Test
    fun aRelyingPartyIsTheOriginsHostOrAParentDomain() {
        assertEquals(rpId, RelyingParty.of(rpId, HubOrigin.parse("https://hub.example.org")!!).id)
        assertEquals("example.org", RelyingParty.of("example.org", HubOrigin.parse("https://hub.example.org")!!).id)
        for (id in listOf("ample.org", "evil.net", "org", "Hub.Example.Org", "")) {
            assertRefused(PasskeyError.INVALID_RELYING_PARTY, id) { RelyingParty.of(id, HubOrigin.parse(origin)!!) }
        }
    }

    @Test
    fun aRelyingPartyFromDiscoveryTakesThePublicUrlVerbatim() {
        fun document(publicUrl: String, rpId: String = "hub.example.org") = DiscoveryDocument(
            name = "Family Hub",
            version = "1.5.0",
            apiLevel = 1,
            gatekeeper = DiscoveryDocument.Gatekeeper(
                nativeLevel = 1,
                publicUrl = publicUrl,
                rpId = rpId,
                csrfHeader = "X-Family-Hub",
                nativeSessions = true,
                deviceLinks = true,
                recovery = true,
            ),
        )
        val relyingParty = RelyingParty.of(document("https://hub.example.org"))
        assertEquals("hub.example.org", relyingParty.id)
        assertEquals("https://hub.example.org", relyingParty.origin.string)

        for (
            publicUrl in listOf(
                "https://hub.example.org/", "https://Hub.Example.org", "https://hub.example.org:443",
                "http://hub.example.org", "hub.example.org",
            )
        ) {
            assertRefused(PasskeyError.INVALID_RELYING_PARTY, publicUrl) { RelyingParty.of(document(publicUrl)) }
        }
        assertRefused(PasskeyError.INVALID_RELYING_PARTY) {
            RelyingParty.of(document("https://hub.example.org", rpId = "evil.example"))
        }
    }

    // Helpers

    private fun assertRefused(expected: PasskeyError, what: String = expected.name, block: () -> Unit) {
        val error = assertThrows(what, PasskeyException::class.java) { block() }
        assertEquals(what, expected, error.error)
    }

    private fun options(json: String) = WebAuthnOptions(json.encodeToByteArray())

    /** `register/begin`'s options as the gatekeeper sends them (go-webauthn's creation options). */
    private fun creationOptions(
        extra: String? = null,
        rp: String = """{"name":"Family Hub","id":"$rpId"}""",
        userId: String = WebAuthnWire.base64Url(userHandle),
        parameters: String = """[{"type":"public-key","alg":-7},{"type":"public-key","alg":-257}]""",
    ): WebAuthnOptions = options(
        """{"rp":$rp,"user":{"name":"Alice","displayName":"Alice","id":"$userId"},""" +
            """"challenge":"$registrationChallenge","pubKeyCredParams":$parameters,"timeout":300000,""" +
            """"authenticatorSelection":{"requireResidentKey":true,"residentKey":"required",""" +
            """"userVerification":"required"},"attestation":"none"""" +
            (extra?.let { ",$it" } ?: "") + "}",
    )

    /** `login/begin`'s options (go-webauthn's request options). */
    private fun requestOptions(extra: String? = null): WebAuthnOptions = options(
        """{"challenge":"$assertionChallenge","timeout":300000,"rpId":"$rpId","userVerification":"required"""" +
            (extra?.let { ",$it" } ?: "") + "}",
    )

    private fun sha256(data: ByteArray): ByteArray = MessageDigest.getInstance("SHA-256").digest(data)

    private fun hex(text: String): ByteArray =
        ByteArray(text.length / 2) { text.substring(2 * it, 2 * it + 2).toInt(16).toByte() }

    private fun publicKey(x: String, y: String): ECPublicKey {
        val p256 = AlgorithmParameters.getInstance("EC").run {
            init(ECGenParameterSpec("secp256r1"))
            getParameterSpec(ECParameterSpec::class.java)
        }
        val spec = ECPublicKeySpec(ECPoint(BigInteger(x, 16), BigInteger(y, 16)), p256)
        return KeyFactory.getInstance("EC").generatePublic(spec) as ECPublicKey
    }
}
