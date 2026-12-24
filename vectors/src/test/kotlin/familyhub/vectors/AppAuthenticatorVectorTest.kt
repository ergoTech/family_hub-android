package familyhub.vectors

import familyhub.hubkit.auth.RelyingParty
import familyhub.hubkit.auth.WebAuthnWire
import familyhub.hubkit.client.HubJson
import familyhub.hubkit.client.HubOrigin
import familyhub.hubkit.models.WebAuthnOptions
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import java.math.BigInteger
import java.security.AlgorithmParameters
import java.security.KeyFactory
import java.security.KeyPairGenerator
import java.security.PrivateKey
import java.security.Signature
import java.security.interfaces.ECPublicKey
import java.security.spec.ECGenParameterSpec
import java.security.spec.ECParameterSpec
import java.security.spec.ECPoint
import java.security.spec.ECPrivateKeySpec
import java.security.spec.ECPublicKeySpec
import java.util.UUID

/**
 * The app-authenticator test vector (`gk:docs/NATIVE.md`, "The app authenticator" and "The test vector"; mcp-gatekeeper
 * v0.11.0): a registration and an assertion that [WebAuthnWire] builds from the fixed inputs of the gatekeeper's file,
 * signed with a software P-256 key from JCA (the Keystore key is a later task).
 *
 * - `vectors/app-authenticator.json` is the gatekeeper's own vector, copied verbatim (`vectors/SOURCES.md`). Ours, laid
 *   out as the gatekeeper lays out its file, must be byte-identical to it once the two signatures are swapped; the
 *   gatekeeper's signature must verify with the inputs' public key.
 * - [writesTheVectorForTheGatekeeper] writes ours, with our own signature, to `vectors/build/vectors-out/`; the
 *   gatekeeper's test verifies such a file through its real `register/finish` and `login/finish`
 *   (`GK_APP_AUTH_VECTOR=<path> go test ./auth -run TestAppAuthenticatorVector`, the CI job `reference`).
 *
 * Ported from `fh:ios/HubKit/Tests/HubKitTests/Auth/AppAuthenticatorVectorTests.swift` (family-hub v1.11.0).
 */
class AppAuthenticatorVectorTest {
    /** The gatekeeper's file, as text. */
    private val theirText = VectorFiles.dir.resolve(FILE).readText()
    private val theirs = HubJson.parse(theirText.encodeToByteArray()).jsonObject

    // The inputs, read from the gatekeeper's file.
    private val rpId = theirs.string("rp_id")
    private val origin = theirs.string("origin")
    private val aaguid = UUID.fromString(theirs.string("aaguid"))
    private val userHandle = theirs.string("user_handle")
    private val privateKeyHex = theirs.string("private_key")
    private val xHex = theirs.obj("public_key").string("x")
    private val yHex = theirs.obj("public_key").string("y")
    private val registrationChallenge = theirs.obj("registration").string("challenge")
    private val assertionChallenge = theirs.obj("assertion").string("challenge")

    private val publicKey: ECPublicKey = KeyFactory.getInstance("EC")
        .generatePublic(ECPublicKeySpec(ECPoint(BigInteger(xHex, 16), BigInteger(yHex, 16)), p256)) as ECPublicKey
    private val privateKey: PrivateKey = KeyFactory.getInstance("EC")
        .generatePrivate(ECPrivateKeySpec(BigInteger(privateKeyHex, 16), p256))

    /** Our vector: the gatekeeper's layout and member order, our bytes and our signature. */
    private fun ownVector(): JsonObject {
        val relyingParty = RelyingParty.of(rpId, checkNotNull(HubOrigin.parse(origin)))

        // The registration, from `register/begin`'s options as go-webauthn writes them.
        val creation = WebAuthnWire.creationRequest(
            options(
                """{"rp":{"name":"Family Hub","id":"$rpId"},"user":{"name":"Alice","displayName":"Alice",""" +
                    """"id":"${WebAuthnWire.base64Url(userHandle.encodeToByteArray())}"},""" +
                    """"challenge":"$registrationChallenge","pubKeyCredParams":[{"type":"public-key","alg":-7},""" +
                    """{"type":"public-key","alg":-257}],"timeout":300000,"authenticatorSelection":""" +
                    """{"requireResidentKey":true,"residentKey":"required","userVerification":"required"},""" +
                    """"attestation":"none"}""",
            ),
            rpId,
        )
        val credentialId = WebAuthnWire.credentialId(publicKey)
        val registrationClientData =
            WebAuthnWire.clientDataJson(WebAuthnWire.CeremonyType.CREATE, creation.challenge, relyingParty)
        val registrationAuthData = WebAuthnWire.registrationAuthenticatorData(rpId, aaguid, publicKey)
        val attestationObject = WebAuthnWire.attestationObject(registrationAuthData)
        val registrationCredential =
            WebAuthnWire.registrationCredential(credentialId, registrationClientData, attestationObject)

        // The assertion, from `login/begin`'s options.
        val request = WebAuthnWire.assertionRequest(
            options(
                """{"challenge":"$assertionChallenge","timeout":300000,"rpId":"$rpId",""" +
                    """"userVerification":"required"}""",
            ),
            rpId,
        )
        val assertionClientData =
            WebAuthnWire.clientDataJson(WebAuthnWire.CeremonyType.GET, request.challenge, relyingParty)
        val assertionAuthData = WebAuthnWire.assertionAuthenticatorData(rpId)
        val signature = sign(WebAuthnWire.signedData(assertionAuthData, assertionClientData))
        val assertionCredential = WebAuthnWire.assertionCredential(
            credentialId,
            assertionClientData,
            assertionAuthData,
            signature,
            creation.userId,
        )

        fun b64(bytes: ByteArray) = JsonPrimitive(WebAuthnWire.base64Url(bytes))
        return JsonObject(
            linkedMapOf(
                "version" to JsonPrimitive(1),
                "rp_id" to JsonPrimitive(rpId),
                "origin" to JsonPrimitive(relyingParty.origin.string),
                "aaguid" to JsonPrimitive(aaguid.toString()),
                "user_handle" to JsonPrimitive(creation.userId.decodeToString()),
                "private_key" to JsonPrimitive(privateKeyHex),
                "public_key" to JsonObject(linkedMapOf("x" to JsonPrimitive(xHex), "y" to JsonPrimitive(yHex))),
                "credential_id" to b64(credentialId),
                "registration" to JsonObject(
                    linkedMapOf(
                        "challenge" to JsonPrimitive(creation.challenge.text),
                        "client_data_json" to b64(registrationClientData),
                        "authenticator_data" to b64(registrationAuthData),
                        "attestation_object" to b64(attestationObject),
                        // Parsed back as written: member order and every byte of the strings kept.
                        "credential" to HubJson.parse(registrationCredential),
                    ),
                ),
                "assertion" to JsonObject(
                    linkedMapOf(
                        "challenge" to JsonPrimitive(request.challenge.text),
                        "client_data_json" to b64(assertionClientData),
                        "authenticator_data" to b64(assertionAuthData),
                        "signature" to b64(signature),
                        "credential" to HubJson.parse(assertionCredential),
                    ),
                ),
            ),
        )
    }

    /** Our vector as a file: the gatekeeper's layout (`json.MarshalIndent`, two spaces, a final newline). */
    private fun ownText(vector: JsonObject = ownVector()): String = GoIndentedJson.encode(vector) + "\n"

    // The inputs

    @Test
    fun theInputsAreOneKeyAndTheAppsAaguid() {
        val probe = "probe".encodeToByteArray()
        assertTrue(verify(publicKey, sign(probe), probe))
        assertEquals(WebAuthnWire.FAMILY_HUB_AAGUID, aaguid)
    }

    // The gatekeeper's vector

    @Test
    fun everyFieldButTheSignatureIsByteIdenticalToTheGatekeepersFile() {
        val ours = ownVector()
        assertEquals(theirText, swapSignature(ownText(ours), signatureOf(ours), signatureOf(theirs)))
    }

    @Test
    fun everyFieldButTheSignatureMatchesFieldByField() {
        // The same as the comparison above, member by member, so a failure names the member.
        val ours = ownVector()
        for (field in listOf("version", "rp_id", "origin", "aaguid", "user_handle", "private_key", "public_key", "credential_id")) {
            assertEquals(field, theirs[field], ours[field])
        }
        for (field in listOf("challenge", "client_data_json", "authenticator_data", "attestation_object", "credential")) {
            assertEquals("registration.$field", theirs.obj("registration")[field], ours.obj("registration")[field])
        }
        for (field in listOf("challenge", "client_data_json", "authenticator_data")) {
            assertEquals("assertion.$field", theirs.obj("assertion")[field], ours.obj("assertion")[field])
        }
        assertEquals(
            "assertion.credential, signature aside",
            withoutSignature(theirs.obj("assertion").obj("credential")),
            withoutSignature(ours.obj("assertion").obj("credential")),
        )
        assertEquals(theirs.keys, ours.keys)
        assertEquals(theirs.obj("registration").keys, ours.obj("registration").keys)
        assertEquals(theirs.obj("assertion").keys, ours.obj("assertion").keys)
    }

    @Test
    fun theCredentialJsonIsTheGatekeepersByteForByte() {
        // The credentials as WebAuthnWire sends them, against the gatekeeper's in compact form (Go sorts a map's keys,
        // never escapes `/`): member order and escaping are part of the bytes.
        val ours = ownVector()
        assertEquals(
            compact(theirs.obj("registration").obj("credential")),
            compact(ours.obj("registration").obj("credential")),
        )
        assertEquals(
            swapSignature(compact(theirs.obj("assertion").obj("credential")), signatureOf(theirs), signatureOf(ours)),
            compact(ours.obj("assertion").obj("credential")),
        )
    }

    @Test
    fun theGatekeepersSignatureVerifies() {
        assertValidSignature(theirs)
    }

    @Test
    fun ourSignatureVerifiesAndIsCanonicalDer() {
        val ours = HubJson.parse(ownText().encodeToByteArray()).jsonObject
        assertValidSignature(ours)
        val assertion = ours.obj("assertion")
        val signed = WebAuthnWire.decodeBase64Url(assertion.string("authenticator_data"))!! +
            sha256(WebAuthnWire.decodeBase64Url(assertion.string("client_data_json"))!!)
        val signature = WebAuthnWire.decodeBase64Url(assertion.string("signature"))!!
        assertFalse("a signature over other bytes", verify(publicKey, signature, signed + byteArrayOf(0)))
    }

    @Test
    fun jcaSignaturesAreCanonicalDer() {
        // go-webauthn re-encodes the signature and compares (`gk:docs/NATIVE.md`, "Assertion"). The JVM's provider
        // only; the Android Keystore's signatures are checked with the Keystore key.
        val generator = KeyPairGenerator.getInstance("EC").apply { initialize(ECGenParameterSpec("secp256r1")) }
        for (round in 0 until 1000) {
            val pair = generator.generateKeyPair()
            val signature = Signature.getInstance("SHA256withECDSA").run {
                initSign(pair.private)
                update("round $round".encodeToByteArray())
                sign()
            }
            assertTrue("round $round", isCanonicalDer(signature))
        }
    }

    /** The comparison is not blind: a moved byte, another member order or an escaped `/` is a difference. */
    @Test
    fun theComparisonSeesADifference() {
        val ours = ownVector()
        val signatures = signatureOf(ours) to signatureOf(theirs)
        fun matches(text: String) = swapSignature(text, signatures.first, signatures.second) == theirText
        val text = ownText(ours)
        assertTrue(matches(text))

        // One byte shifted in the registration's authenticatorData: the flags moved one place to the right.
        val registration = ours.obj("registration")
        val authData = WebAuthnWire.decodeBase64Url(registration.string("authenticator_data"))!!
        val shifted = authData.copyOfRange(0, 32) + byteArrayOf(0) + authData.copyOfRange(32, authData.size - 1)
        assertEquals(authData.size, shifted.size)
        assertFalse(matches(text.replace(WebAuthnWire.base64Url(authData), WebAuthnWire.base64Url(shifted))))

        // The credential's members in another order (unsorted).
        val credential = registration.obj("credential")
        val reordered = JsonObject(LinkedHashMap(credential.entries.reversed().associate { it.key to it.value }))
        assertNotEquals(compact(credential), compact(reordered))
        val reorderedText = ownText(JsonObject(ours + ("registration" to JsonObject(registration + ("credential" to reordered)))))
        assertFalse(matches(reorderedText))

        // `/` escaped as `\/`, which the JSON value is the same with.
        val escaped = text.replace("https://", "https:\\/\\/")
        assertNotEquals(text, escaped)
        assertEquals(HubJson.parse(text.encodeToByteArray()), HubJson.parse(escaped.encodeToByteArray()))
        assertFalse(matches(escaped))
    }

    @Test
    fun writesTheVectorForTheGatekeeper() {
        val file = VectorFiles.out.resolve(FILE)
        file.parentFile.mkdirs()
        val text = ownText()
        file.writeText(text)

        // Read back: the gatekeeper's layout, the gatekeeper's bytes but the signature, a valid signature.
        val written = file.readText()
        assertEquals(text, written)
        val vector = HubJson.parse(written.encodeToByteArray()).jsonObject
        assertEquals(theirText, swapSignature(written, signatureOf(vector), signatureOf(theirs)))
        assertValidSignature(vector)
        assertTrue("/ is not escaped", written.contains("\"origin\": \"https://hub.example.org\""))
    }

    // Helpers

    /** The vector's signature: the same in the credential, canonical DER, and valid for the inputs' public key. */
    private fun assertValidSignature(vector: JsonObject) {
        val assertion = vector.obj("assertion")
        val text = assertion.string("signature")
        assertEquals(text, assertion.obj("credential").obj("response").string("signature"))
        val signature = WebAuthnWire.decodeBase64Url(text)!!
        assertTrue("canonical DER", isCanonicalDer(signature))
        val clientData = WebAuthnWire.decodeBase64Url(assertion.string("client_data_json"))!!
        val authData = WebAuthnWire.decodeBase64Url(assertion.string("authenticator_data"))!!
        assertArrayEquals(authData + sha256(clientData), WebAuthnWire.signedData(authData, clientData))
        assertTrue("the signature verifies", verify(publicKey, signature, WebAuthnWire.signedData(authData, clientData)))
    }

    private fun signatureOf(vector: JsonObject): String = vector.obj("assertion").string("signature")

    /** [text] with every occurrence of the signature [from] replaced by [to]. */
    private fun swapSignature(text: String, from: String, to: String): String {
        assertTrue("the signature is in the text", text.contains(from))
        return text.replace(from, to)
    }

    private fun withoutSignature(credential: JsonObject): JsonObject {
        val response = credential.obj("response")
        assertTrue(response.containsKey("signature"))
        return JsonObject(credential + ("response" to JsonObject(response - "signature")))
    }

    private fun compact(element: JsonElement): String = Json.encodeToString(JsonElement.serializer(), element)

    private fun sign(data: ByteArray): ByteArray = Signature.getInstance("SHA256withECDSA").run {
        initSign(privateKey)
        update(data)
        sign()
    }

    private fun verify(key: ECPublicKey, signature: ByteArray, data: ByteArray): Boolean =
        Signature.getInstance("SHA256withECDSA").run {
            initVerify(key)
            update(data)
            verify(signature)
        }

    private fun options(json: String) = WebAuthnOptions(json.encodeToByteArray())

    companion object {
        private const val FILE = "app-authenticator.json"

        private val p256: ECParameterSpec = AlgorithmParameters.getInstance("EC").run {
            init(ECGenParameterSpec("secp256r1"))
            getParameterSpec(ECParameterSpec::class.java)
        }

        private fun sha256(data: ByteArray): ByteArray = java.security.MessageDigest.getInstance("SHA-256").digest(data)

        private fun JsonObject.obj(name: String): JsonObject = getValue(name).jsonObject

        private fun JsonObject.string(name: String): String {
            val value = getValue(name).jsonPrimitive
            check(value.isString) { "$name is not a string" }
            return value.content
        }

        /**
         * An ECDSA signature in canonical DER: a SEQUENCE of two positive INTEGERs, each in its fewest bytes, short-form
         * lengths, nothing after it (`fh:ios/HubKit/Tests/HubKitTests/Auth/AuthTestSupport.swift`,
         * `isCanonicalDERSignature`).
         */
        fun isCanonicalDer(der: ByteArray): Boolean {
            val bytes = der.map { it.toInt() and 0xFF }
            if (bytes.size < 8 || bytes[0] != 0x30 || bytes[1] >= 0x80 || bytes[1] != bytes.size - 2) return false
            var index = 2
            repeat(2) {
                if (index + 2 > bytes.size || bytes[index] != 0x02) return false
                val length = bytes[index + 1]
                val start = index + 2
                if (length !in 1..33 || start + length > bytes.size) return false
                if (bytes[start] and 0x80 != 0) return false // negative
                if (length > 1 && bytes[start] == 0 && bytes[start + 1] and 0x80 == 0) return false // not minimal
                index = start + length
            }
            return index == bytes.size
        }
    }
}
