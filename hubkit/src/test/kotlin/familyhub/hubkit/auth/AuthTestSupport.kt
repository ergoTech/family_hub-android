package familyhub.hubkit.auth

import familyhub.hubkit.client.HubOrigin
import familyhub.hubkit.models.WebAuthnOptions
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import kotlinx.serialization.json.put
import java.security.MessageDigest
import java.security.Signature
import java.security.interfaces.ECPublicKey
import java.time.Instant

/**
 * The fixed inputs of the app-authenticator test vector (`gk:auth/testdata/app-authenticator.json`, mcp-gatekeeper
 * v0.9.0) and the options a hub sends, as in `fh:ios/HubKit/Tests/HubKitTests/Auth/AuthTestSupport.swift`
 * (family-hub v1.11.0).
 */
object AuthTestVector {
    const val RP_ID = "hub.example.org"
    const val ORIGIN = "https://hub.example.org"
    val userHandle: ByteArray = "per_alice22222222222".encodeToByteArray()
    const val REGISTRATION_CHALLENGE = "4k7-hZC46Gwx9KcpAiGMbqaalGnH2Djeo-2vhZag7rE"
    const val ASSERTION_CHALLENGE = "KOpOJaKgPdq5xFZgAOp-AbNwAzqodTp2N-nVXto-0OE"

    val relyingParty: RelyingParty = RelyingParty.of(RP_ID, HubOrigin.parse(ORIGIN)!!)

    /** `register/begin`'s options as the gatekeeper sends them, for [user] named [name], excluding [exclude]. */
    fun creationOptions(
        user: ByteArray = userHandle,
        name: String = "Alice",
        rpId: String = RP_ID,
        exclude: List<ByteArray> = emptyList(),
    ): WebAuthnOptions = options(
        buildJsonObject {
            put("rp", buildJsonObject { put("name", "Family Hub"); put("id", rpId) })
            put(
                "user",
                buildJsonObject {
                    put("name", name)
                    put("displayName", name)
                    put("id", WebAuthnWire.base64Url(user))
                },
            )
            put("challenge", REGISTRATION_CHALLENGE)
            put(
                "pubKeyCredParams",
                JsonArray(
                    listOf(-7, -257).map { alg ->
                        buildJsonObject { put("type", "public-key"); put("alg", alg) }
                    },
                ),
            )
            put("timeout", 300_000)
            put("attestation", "none")
            if (exclude.isNotEmpty()) put("excludeCredentials", descriptors(exclude))
        },
    )

    /** `login/begin`'s options, or `stepup/begin`'s with [allow]; [rpId] null leaves `rpId` out. */
    fun requestOptions(
        rpId: String? = RP_ID,
        allow: List<ByteArray> = emptyList(),
        challenge: String = ASSERTION_CHALLENGE,
    ): WebAuthnOptions = options(
        buildJsonObject {
            put("challenge", challenge)
            put("timeout", 300_000)
            if (rpId != null) put("rpId", rpId)
            put("userVerification", "required")
            if (allow.isNotEmpty()) put("allowCredentials", descriptors(allow))
        },
    )

    private fun descriptors(ids: List<ByteArray>): JsonArray = JsonArray(
        ids.map { id ->
            JsonObject(
                mapOf(
                    "type" to JsonPrimitive("public-key"),
                    "id" to JsonPrimitive(WebAuthnWire.base64Url(id)),
                    "transports" to JsonArray(listOf(JsonPrimitive("internal"), JsonPrimitive("hybrid"))),
                ),
            )
        },
    )

    private fun options(json: JsonObject) =
        WebAuthnOptions(Json.encodeToString(JsonElement.serializer(), json).encodeToByteArray())

    fun sha256(data: ByteArray): ByteArray = MessageDigest.getInstance("SHA-256").digest(data)
}

/** What the fakes saw, in order: `verify` and `verify-sign` (the gate), and the store's calls. */
class AuthTestLog {
    private val events = mutableListOf<String>()

    fun append(event: String) = synchronized(events) { events += event }

    val all: List<String> get() = synchronized(events) { events.toList() }
}

/** A fake gate: succeeds, or throws the error it was given; records the reasons it was shown. */
class AuthTestVerifier(private val failure: PasskeyError? = null, private val log: AuthTestLog? = null) : UserVerifier {
    val reasons = mutableListOf<String>()

    override suspend fun verifyUser(reason: String) {
        log?.append("verify")
        reasons += reason
        failure?.let { throw PasskeyException(it) }
    }

    override suspend fun verifyUser(reason: String, signature: Signature): Signature {
        log?.append("verify-sign")
        reasons += reason
        failure?.let { throw PasskeyException(it) }
        return signature
    }
}

/** An in-memory store that logs what is done with it, and can lose keys as the Keystore does. */
class AuthTestKeyStore(
    val inner: AppKeyStore = InMemoryAppKeyStore(),
    val log: AuthTestLog = AuthTestLog(),
) : AppKeyStore {
    private val lost = mutableSetOf<String>()

    /** From now on [key] is lost: its record stays, its private key no longer signs. */
    fun lose(key: AppKey) {
        lost += WebAuthnWire.base64Url(key.credentialId)
    }

    private fun isLostId(key: AppKey) = WebAuthnWire.base64Url(key.credentialId) in lost

    override fun keys(rpId: String) = inner.keys(rpId)

    override fun allKeys() = inner.allKeys()

    override fun create(record: (credentialId: ByteArray) -> AppKey): NewAppKey {
        log.append("create")
        return inner.create(record)
    }

    override fun update(key: AppKey) {
        log.append("update")
        inner.update(key)
    }

    override fun publicKey(key: AppKey): ECPublicKey {
        if (isLostId(key)) throw PasskeyException(PasskeyError.KEY_LOST)
        return inner.publicKey(key)
    }

    override fun signature(key: AppKey): Signature {
        log.append("signature")
        if (isLostId(key)) throw PasskeyException(PasskeyError.KEY_LOST)
        return inner.signature(key)
    }

    override fun isLost(key: AppKey): Boolean = isLostId(key) && inner.allKeys().any { it.hasCredentialId(key.credentialId) }

    override fun delete(key: AppKey) {
        log.append("delete")
        inner.delete(key)
    }
}

/** A clock the tests move by hand. */
class AuthTestClock(private var current: Instant = Instant.ofEpochSecond(1_800_000_000)) {
    fun now(): Instant = current

    fun advance(seconds: Long) {
        current = current.plusSeconds(seconds)
    }
}

/** A credential's JSON object. */
fun credentialObject(credential: ByteArray): JsonObject = Json.parseToJsonElement(credential.decodeToString()).jsonObject

/** The bytes of a base64url member of [obj]. */
fun JsonObject.bytes(name: String): ByteArray = WebAuthnWire.decodeBase64Url(getValue(name).jsonPrimitive.content)!!
