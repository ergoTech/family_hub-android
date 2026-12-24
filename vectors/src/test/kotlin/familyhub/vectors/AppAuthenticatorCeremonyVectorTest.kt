package familyhub.vectors

import familyhub.hubkit.auth.AppAuthenticator
import familyhub.hubkit.auth.InMemoryAppKeyStore
import familyhub.hubkit.auth.RelyingParty
import familyhub.hubkit.auth.UserVerifier
import familyhub.hubkit.auth.WebAuthnWire
import familyhub.hubkit.client.HubJson
import familyhub.hubkit.client.HubOrigin
import familyhub.hubkit.models.WebAuthnOptions
import kotlinx.coroutines.runBlocking
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import java.math.BigInteger
import java.security.AlgorithmParameters
import java.security.KeyFactory
import java.security.KeyPair
import java.security.MessageDigest
import java.security.Signature
import java.security.interfaces.ECPublicKey
import java.security.spec.ECGenParameterSpec
import java.security.spec.ECParameterSpec
import java.security.spec.ECPoint
import java.security.spec.ECPrivateKeySpec
import java.security.spec.ECPublicKeySpec
import java.time.Instant

/**
 * The whole ceremony against the app-authenticator vector (`vectors/app-authenticator.json`, the gatekeeper's file,
 * mcp-gatekeeper v0.11.0): [AppAuthenticator] with the software key store ([InMemoryAppKeyStore]) whose next key is the
 * vector's, registering with `register/begin`'s options and signing `login/begin`'s. Every byte but the signature is
 * the vector's, and the signature verifies with the vector's public key: what the Keystore store must give too, with a
 * key of its own (`KeystoreAppKeyStoreTest` on the device).
 *
 * [AppAuthenticatorVectorTest] builds the same bytes from [WebAuthnWire] directly; this one goes through the store, the
 * pending record and the prompt's signature.
 */
class AppAuthenticatorCeremonyVectorTest {
    private val vector = HubJson.parse(VectorFiles.dir.resolve("app-authenticator.json").readBytes()).jsonObject
    private val rpId = vector.string("rp_id")
    private val userHandle = vector.string("user_handle").encodeToByteArray()

    private val publicKey = KeyFactory.getInstance("EC").generatePublic(
        ECPublicKeySpec(
            ECPoint(BigInteger(vector.obj("public_key").string("x"), 16), BigInteger(vector.obj("public_key").string("y"), 16)),
            p256,
        ),
    ) as ECPublicKey
    private val pair = KeyPair(
        publicKey,
        KeyFactory.getInstance("EC").generatePrivate(ECPrivateKeySpec(BigInteger(vector.string("private_key"), 16), p256)),
    )

    /** A gate that lets everything through, as the device owner would. */
    private val owner = object : UserVerifier {
        override suspend fun verifyUser(reason: String) = Unit

        override suspend fun verifyUser(reason: String, signature: Signature): Signature = signature
    }

    private val store = InMemoryAppKeyStore(newKeyPair = { pair })
    private val authenticator = AppAuthenticator(
        RelyingParty.of(rpId, checkNotNull(HubOrigin.parse(vector.string("origin")))),
        store,
        owner,
        now = { Instant.ofEpochSecond(1_800_000_000) },
    )

    private fun options(json: String) = WebAuthnOptions(json.encodeToByteArray())

    private val creationOptions = options(
        """{"rp":{"name":"Family Hub","id":"$rpId"},"user":{"name":"Alice","displayName":"Alice",""" +
            """"id":"${WebAuthnWire.base64Url(userHandle)}"},""" +
            """"challenge":"${vector.obj("registration").string("challenge")}","pubKeyCredParams":""" +
            """[{"type":"public-key","alg":-7},{"type":"public-key","alg":-257}],"timeout":300000,""" +
            """"authenticatorSelection":{"requireResidentKey":true,"residentKey":"required",""" +
            """"userVerification":"required"},"attestation":"none"}""",
    )

    private val requestOptions = options(
        """{"challenge":"${vector.obj("assertion").string("challenge")}","timeout":300000,"rpId":"$rpId",""" +
            """"userVerification":"required"}""",
    )

    @Test
    fun theRegistrationIsTheVectorsByteForByte() = runBlocking<Unit> {
        val registration = authenticator.register(creationOptions, "Connect")
        assertEquals(compact(vector.obj("registration").obj("credential")), registration.credential.decodeToString())
        assertEquals(vector.string("credential_id"), WebAuthnWire.base64Url(registration.key.credentialId))
        assertTrue("kept pending until the finish's outcome", registration.key.isPending)
    }

    @Test
    fun theSoftwareKeysAssertionVerifiesAgainstTheVector() = runBlocking<Unit> {
        authenticator.commit(authenticator.register(creationOptions, "Connect").key)
        val assertion = authenticator.assert(requestOptions, reason = "Sign in")

        val ours = HubJson.parse(assertion.credential).jsonObject
        val theirs = vector.obj("assertion").obj("credential")
        // Every member but the signature is the vector's.
        assertEquals(withoutSignature(theirs), withoutSignature(ours))
        val response = ours.obj("response")
        val clientData = WebAuthnWire.decodeBase64Url(response.string("clientDataJSON"))!!
        val authData = WebAuthnWire.decodeBase64Url(response.string("authenticatorData"))!!
        assertEquals(vector.obj("assertion").string("client_data_json"), response.string("clientDataJSON"))
        assertEquals(vector.obj("assertion").string("authenticator_data"), response.string("authenticatorData"))

        // The signature verifies with the vector's public key over `authData || SHA-256(clientDataJSON)`, canonical DER.
        val signature = WebAuthnWire.decodeBase64Url(response.string("signature"))!!
        assertArrayEquals(authData + sha256(clientData), WebAuthnWire.signedData(authData, clientData))
        val valid = Signature.getInstance("SHA256withECDSA").run {
            initVerify(publicKey)
            update(WebAuthnWire.signedData(authData, clientData))
            verify(signature)
        }
        assertTrue("the signature verifies", valid)
        assertTrue("canonical DER", AppAuthenticatorVectorTest.isCanonicalDer(signature))
    }

    private fun withoutSignature(credential: JsonObject): JsonObject {
        val response = credential.obj("response")
        assertTrue(response.containsKey("signature"))
        return JsonObject(credential + ("response" to JsonObject(response - "signature")))
    }

    private fun compact(element: JsonElement): String = Json.encodeToString(JsonElement.serializer(), element)

    private companion object {
        val p256: ECParameterSpec = AlgorithmParameters.getInstance("EC").run {
            init(ECGenParameterSpec("secp256r1"))
            getParameterSpec(ECParameterSpec::class.java)
        }

        fun sha256(data: ByteArray): ByteArray = MessageDigest.getInstance("SHA-256").digest(data)

        fun JsonObject.obj(name: String): JsonObject = getValue(name).jsonObject

        fun JsonObject.string(name: String): String = getValue(name).jsonPrimitive.content
    }
}
