package familyhub.hubkit.auth

import familyhub.hubkit.client.HubJson
import familyhub.hubkit.links.LinkAscii
import familyhub.hubkit.models.WebAuthnOptions
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import java.math.BigDecimal
import java.math.BigInteger
import java.nio.ByteBuffer
import java.security.AlgorithmParameters
import java.security.MessageDigest
import java.security.interfaces.ECPublicKey
import java.security.spec.ECGenParameterSpec
import java.security.spec.ECParameterSpec
import java.util.Base64
import java.util.UUID

/**
 * The bytes the gatekeeper's `docs/NATIVE.md` pins for a passkey ceremony ("The app authenticator"): base64url, the
 * server's options, `clientDataJSON`, `authenticatorData`, the COSE key, the attestation object and the credential
 * JSON. Every sign-in path that signs with the app's own key sends credential JSON built here.
 *
 * Ported from `ios/HubKit/Sources/HubKit/Auth/WebAuthnWire.swift` (family-hub v1.11.0), checked against
 * `gk:auth/testdata/app-authenticator.json` (mcp-gatekeeper v0.9.0).
 */
object WebAuthnWire {
    /**
     * The example app's AAGUID (`gk:docs/NATIVE.md`, "The AAGUID and `auth.Options.Apps`"): fixed for the life of the
     * app; the hub names the app's passkeys by it. The same as the iPhone app's (`AppAuthenticator.familyHubAAGUID`).
     */
    val FAMILY_HUB_AAGUID: UUID = UUID.fromString("ea9ba5e2-db21-4c93-aa9f-5bff64a5b17f")

    // base64url (RFC 4648 §5, no padding)

    private val encoder = Base64.getUrlEncoder().withoutPadding()
    private val decoder = Base64.getUrlDecoder()

    /** [data] in base64url, without padding. */
    fun base64Url(data: ByteArray): String = encoder.encodeToString(data)

    /**
     * Strict decoding: the base64url alphabet only, no padding, and the canonical spelling (unused trailing bits
     * zero), so encoding the result again gives back the same text. Null otherwise.
     */
    fun decodeBase64Url(text: String): ByteArray? {
        if (text.length % 4 == 1) return null
        if (!text.all { it.code < 0x80 && LinkAscii.isBase64Url(it.code.toByte()) }) return null
        val data = try {
            decoder.decode(text)
        } catch (_: IllegalArgumentException) {
            return null
        }
        return if (base64Url(data) == text) data else null
    }

    // The server's options

    /**
     * A ceremony's challenge: the options' base64url [text], kept verbatim for `clientDataJSON`, and its bytes for
     * the platform API. At least 16 bytes (go-webauthn's minimum); base64url characters only, so it needs no JSON
     * escaping.
     */
    class Challenge private constructor(val text: String, bytes: ByteArray) {
        private val data = bytes.copyOf()

        /** The challenge's bytes. */
        val bytes: ByteArray get() = data.copyOf()

        override fun equals(other: Any?): Boolean = other is Challenge && other.text == text

        override fun hashCode(): Int = text.hashCode()

        override fun toString(): String = "Challenge($text)"

        companion object {
            /** The challenge of [text], or null when it is not canonical base64url of at least 16 bytes. */
            fun of(text: String): Challenge? {
                val bytes = decodeBase64Url(text) ?: return null
                return if (bytes.size >= 16) Challenge(text, bytes) else null
            }
        }
    }

    /**
     * What a registration takes from `PublicKeyCredentialCreationOptionsJSON` (`register/begin`,
     * `me/passkeys/begin`).
     */
    class CreationRequest internal constructor(
        userId: ByteArray,
        val userName: String,
        val userDisplayName: String,
        val challenge: Challenge,
        excludedCredentialIds: List<ByteArray>,
    ) {
        private val user = userId.copyOf()
        private val excluded = excludedCredentialIds.map { it.copyOf() }

        /** `user.id`: the user handle, 1 to 64 bytes. */
        val userId: ByteArray get() = user.copyOf()

        /** The ids of `excludeCredentials`' `public-key` descriptors. */
        val excludedCredentialIds: List<ByteArray> get() = excluded.map { it.copyOf() }
    }

    /** What an assertion takes from `PublicKeyCredentialRequestOptionsJSON` (`login/begin`, `stepup/begin`). */
    class AssertionRequest internal constructor(val challenge: Challenge, allowedCredentialIds: List<ByteArray>) {
        private val allowed = allowedCredentialIds.map { it.copyOf() }

        /** The ids of `allowCredentials`' `public-key` descriptors. Empty: a discoverable sign-in. */
        val allowedCredentialIds: List<ByteArray> get() = allowed.map { it.copyOf() }
    }

    /**
     * Reads creation options. Throws [PasskeyException]: [PasskeyError.WRONG_RELYING_PARTY] for an `rp.id` other than
     * [rpId] (absent included), [PasskeyError.UNSUPPORTED_ALGORITHM] for no ES256 (`-7`) in `pubKeyCredParams`,
     * [PasskeyError.INVALID_OPTIONS] for malformed members.
     */
    fun creationRequest(options: WebAuthnOptions, rpId: String): CreationRequest {
        val root = parse(options)
        val rp = root.member("rp").asObject()
        val user = root.member("user").asObject()
        val userIdText = user.member("id").asString()
        val name = user.optionalString("name")
        val displayName = user.optionalString("displayName")
        val challengeText = root.member("challenge").asString()
        val parameters = root.optionalArray("pubKeyCredParams")?.map { element ->
            val parameter = element.asObject()
            parameter.optionalString("type") to parameter.optionalInt("alg")
        }
        val excluded = root.optionalArray("excludeCredentials")?.map { descriptor(it) }
        val rpIdOfOptions = rp.optionalString("id")

        if (rpIdOfOptions != rpId) throw PasskeyException(PasskeyError.WRONG_RELYING_PARTY)
        if (parameters.orEmpty().none { (type, alg) -> type == "public-key" && alg == ES256 }) {
            throw PasskeyException(PasskeyError.UNSUPPORTED_ALGORITHM)
        }
        val userId = decodeBase64Url(userIdText)?.takeIf { it.size in 1..64 } ?: throw invalidOptions()
        val challenge = Challenge.of(challengeText) ?: throw invalidOptions()
        val userName = name ?: ""
        return CreationRequest(
            userId = userId,
            userName = userName,
            userDisplayName = displayName ?: userName,
            challenge = challenge,
            excludedCredentialIds = credentialIds(excluded),
        )
    }

    /**
     * Reads request options. Throws [PasskeyException]: [PasskeyError.WRONG_RELYING_PARTY] for an `rpId` other than
     * [rpId] (an absent one means [rpId]), [PasskeyError.INVALID_OPTIONS] for malformed members.
     */
    fun assertionRequest(options: WebAuthnOptions, rpId: String): AssertionRequest {
        val root = parse(options)
        val challengeText = root.member("challenge").asString()
        val rpIdOfOptions = root.optionalString("rpId")
        val allowed = root.optionalArray("allowCredentials")?.map { descriptor(it) }

        if ((rpIdOfOptions ?: rpId) != rpId) throw PasskeyException(PasskeyError.WRONG_RELYING_PARTY)
        val challenge = Challenge.of(challengeText) ?: throw invalidOptions()
        return AssertionRequest(challenge, credentialIds(allowed))
    }

    /** The COSE algorithm ES256. */
    private const val ES256 = -7L

    /** A descriptor's `type` (optional) and `id` (required). */
    private fun descriptor(element: JsonElement): Pair<String?, String> {
        val descriptor = element.asObject()
        return descriptor.optionalString("type") to descriptor.member("id").asString()
    }

    /** The ids of the `public-key` descriptors (others are ignored, as WebAuthn says). */
    private fun credentialIds(descriptors: List<Pair<String?, String>>?): List<ByteArray> =
        descriptors.orEmpty().filter { it.first == "public-key" }.map { (_, id) ->
            decodeBase64Url(id)?.takeIf { it.isNotEmpty() } ?: throw invalidOptions()
        }

    // Reading the options as Foundation's `JSONDecoder` reads them into the iPhone app's `Decodable` structs: a
    // required member must be present and not null, an optional one may be absent or null, and every present member
    // must have its type. A String is never read from a number. An Int (64 bits on iOS) is read from any JSON number
    // with an integral value that fits: `-7`, `-7.0`, `-7e0` and `-70e-1` are all -7, while `-7.5`, `1e100` and a
    // string are refused (checked against Foundation on macOS 26).

    private fun invalidOptions() = PasskeyException(PasskeyError.INVALID_OPTIONS)

    private fun parse(options: WebAuthnOptions): JsonObject =
        try {
            HubJson.parse(options.json)
        } catch (_: IllegalArgumentException) {
            throw invalidOptions()
        }.asObject()

    private fun JsonObject.member(name: String): JsonElement = optional(name) ?: throw invalidOptions()

    private fun JsonObject.optional(name: String): JsonElement? = get(name)?.takeIf { it !is JsonNull }

    private fun JsonObject.optionalString(name: String): String? = optional(name)?.asString()

    private fun JsonObject.optionalArray(name: String): JsonArray? =
        optional(name)?.let { it as? JsonArray ?: throw invalidOptions() }

    private fun JsonObject.optionalInt(name: String): Long? = optional(name)?.let { element ->
        val primitive = element as? JsonPrimitive
        if (primitive == null || primitive.isString) throw invalidOptions()
        // The text is a JSON number already ([HubJson.parse] checks the syntax); true and false are not numbers.
        try {
            BigDecimal(primitive.content).longValueExact()
        } catch (_: NumberFormatException) {
            throw invalidOptions()
        } catch (_: ArithmeticException) {
            throw invalidOptions()
        }
    }

    private fun JsonElement.asObject(): JsonObject = this as? JsonObject ?: throw invalidOptions()

    private fun JsonElement.asString(): String {
        val primitive = this as? JsonPrimitive
        if (primitive == null || !primitive.isString) throw invalidOptions()
        return primitive.content
    }

    // clientDataJSON

    /** A ceremony's `type` in `clientDataJSON`. */
    enum class CeremonyType(val wire: String) {
        CREATE("webauthn.create"),
        GET("webauthn.get"),
    }

    /**
     * `clientDataJSON`: exactly these members, in this order, no white space, no other member. The challenge
     * (base64url) and the relying party's origin (`https://` and a DNS name, an optional port) need no JSON escaping.
     */
    fun clientDataJson(type: CeremonyType, challenge: Challenge, relyingParty: RelyingParty): ByteArray =
        buildString {
            append("{\"type\":\"").append(type.wire)
            append("\",\"challenge\":\"").append(challenge.text)
            append("\",\"origin\":\"").append(relyingParty.origin.string)
            append("\",\"crossOrigin\":false}")
        }.encodeToByteArray()

    // authenticatorData

    /** UP (`0x01`), UV (`0x04`), AT (`0x40`); BE (`0x08`), BS (`0x10`) and ED (`0x80`) are 0. */
    const val REGISTRATION_FLAGS: Byte = 0x45

    /** UP (`0x01`), UV (`0x04`); BE = BS = 0. */
    const val ASSERTION_FLAGS: Byte = 0x05

    /** `SHA-256` of the RP ID's UTF-8 bytes. */
    fun rpIdHash(rpId: String): ByteArray = sha256(rpId.encodeToByteArray())

    /**
     * The uncompressed form of a P-256 public key: `0x04 || X || Y`, each coordinate 32 bytes, big-endian,
     * left-padded with zeros. Throws [IllegalArgumentException] for a key on another curve.
     */
    fun uncompressedPoint(publicKey: ECPublicKey): ByteArray {
        require(isP256(publicKey.params)) { "not a P-256 key" }
        return byteArrayOf(0x04) + coordinate(publicKey.w.affineX) + coordinate(publicKey.w.affineY)
    }

    /** The credential id: `SHA-256(0x04 || X || Y)` of the uncompressed public key, 32 bytes. */
    fun credentialId(publicKey: ECPublicKey): ByteArray = sha256(uncompressedPoint(publicKey))

    /** The COSE_Key (EC2, P-256, ES256) in CTAP2 canonical order: 77 bytes. */
    fun coseKey(publicKey: ECPublicKey): ByteArray {
        val point = uncompressedPoint(publicKey)
        return byteArrayOf(0xA5.toByte(), 0x01, 0x02, 0x03, 0x26, 0x20, 0x01, 0x21, 0x58, 0x20) +
            point.copyOfRange(1, 33) +
            byteArrayOf(0x22, 0x58, 0x20) +
            point.copyOfRange(33, 65)
    }

    /** The AAGUID's 16 bytes, in the order of its text form. */
    fun aaguidBytes(aaguid: UUID): ByteArray =
        ByteBuffer.allocate(16).putLong(aaguid.mostSignificantBits).putLong(aaguid.leastSignificantBits).array()

    /**
     * A registration's `authenticatorData`, 164 bytes: `SHA-256(rp id)` · flags `0x45` · sign count 0 · AAGUID ·
     * credential id length `00 20` · credential id · COSE_Key.
     */
    fun registrationAuthenticatorData(rpId: String, aaguid: UUID, publicKey: ECPublicKey): ByteArray =
        rpIdHash(rpId) +
            byteArrayOf(REGISTRATION_FLAGS, 0, 0, 0, 0) +
            aaguidBytes(aaguid) +
            byteArrayOf(0x00, 0x20) +
            credentialId(publicKey) +
            coseKey(publicKey)

    /** An assertion's `authenticatorData`, 37 bytes: `SHA-256(rp id)` · flags `0x05` · sign count 0. */
    fun assertionAuthenticatorData(rpId: String): ByteArray = rpIdHash(rpId) + byteArrayOf(ASSERTION_FLAGS, 0, 0, 0, 0)

    // attestationObject

    /**
     * `{"fmt": "none", "attStmt": {}, "authData": <authenticatorData>}`, CBOR, keys in CTAP2 canonical order: 194
     * bytes for a registration's 164-byte `authenticatorData`.
     */
    fun attestationObject(authenticatorData: ByteArray): ByteArray =
        byteArrayOf(0xA3.toByte()) +
            cborText("fmt") + cborText("none") +
            cborText("attStmt") + byteArrayOf(0xA0.toByte()) +
            cborText("authData") + cborByteStringHeader(authenticatorData.size) + authenticatorData

    /** A short CBOR text string (fewer than 24 bytes). */
    private fun cborText(text: String): ByteArray {
        val bytes = text.encodeToByteArray()
        check(bytes.size < 24) { "a short CBOR text" }
        return byteArrayOf((0x60 or bytes.size).toByte()) + bytes
    }

    /** The head of a CBOR byte string of [count] bytes (below 65536). */
    private fun cborByteStringHeader(count: Int): ByteArray {
        require(count in 0..0xFFFF) { "a CBOR byte string below 65536 bytes" }
        return when {
            count < 24 -> byteArrayOf((0x40 or count).toByte())
            count < 256 -> byteArrayOf(0x58, count.toByte())
            else -> byteArrayOf(0x59, (count shr 8).toByte(), (count and 0xFF).toByte())
        }
    }

    // The signature

    /**
     * What an assertion signs: `authenticatorData || SHA-256(clientDataJSON)`. ECDSA with SHA-256
     * (`SHA256withECDSA`) hashes it once.
     */
    fun signedData(authenticatorData: ByteArray, clientDataJson: ByteArray): ByteArray =
        authenticatorData + sha256(clientDataJson)

    // The credential JSON

    /** The registration credential sent as `credential` to a registration finish: UTF-8 JSON. */
    fun registrationCredential(
        credentialId: ByteArray,
        clientDataJson: ByteArray,
        attestationObject: ByteArray,
    ): ByteArray {
        val id = base64Url(credentialId)
        return encodeSorted(
            credential(
                id,
                "clientDataJSON" to JsonPrimitive(base64Url(clientDataJson)),
                "attestationObject" to JsonPrimitive(base64Url(attestationObject)),
                "transports" to JsonArray(listOf(JsonPrimitive("internal"))),
            ),
        )
    }

    /**
     * The assertion credential sent as `credential` to `login/finish` or `stepup/finish`: UTF-8 JSON. Without a user
     * handle `userHandle` is left out.
     */
    fun assertionCredential(
        credentialId: ByteArray,
        clientDataJson: ByteArray,
        authenticatorData: ByteArray,
        signature: ByteArray,
        userHandle: ByteArray?,
    ): ByteArray {
        val id = base64Url(credentialId)
        val response = listOfNotNull(
            "clientDataJSON" to JsonPrimitive(base64Url(clientDataJson)),
            "authenticatorData" to JsonPrimitive(base64Url(authenticatorData)),
            "signature" to JsonPrimitive(base64Url(signature)),
            userHandle?.let { "userHandle" to JsonPrimitive(base64Url(it)) },
        )
        return encodeSorted(credential(id, *response.toTypedArray()))
    }

    private fun credential(id: String, vararg response: Pair<String, JsonElement>): JsonObject =
        JsonObject(
            mapOf(
                "id" to JsonPrimitive(id),
                "rawId" to JsonPrimitive(id),
                "type" to JsonPrimitive("public-key"),
                "authenticatorAttachment" to JsonPrimitive("platform"),
                "clientExtensionResults" to JsonObject(emptyMap()),
                "response" to JsonObject(mapOf(*response)),
            ),
        )

    private val compactJson = Json { prettyPrint = false }

    /**
     * [element] as compact UTF-8 JSON with every object's keys sorted (by UTF-16 code units, which for the ASCII keys
     * here is the order of Foundation's `.sortedKeys`) and `/` not escaped (`.withoutEscapingSlashes`; kotlinx
     * serialization never escapes it).
     */
    internal fun encodeSorted(element: JsonElement): ByteArray =
        compactJson.encodeToString(JsonElement.serializer(), sorted(element)).encodeToByteArray()

    private fun sorted(element: JsonElement): JsonElement = when (element) {
        is JsonObject -> JsonObject(element.entries.sortedBy { it.key }.associate { it.key to sorted(it.value) })
        is JsonArray -> JsonArray(element.map { sorted(it) })
        else -> element
    }

    // Helpers

    private fun sha256(data: ByteArray): ByteArray = MessageDigest.getInstance("SHA-256").digest(data)

    /** A coordinate as 32 bytes, big-endian, left-padded with zeros. */
    private fun coordinate(value: BigInteger): ByteArray {
        val bytes = value.toByteArray() // big-endian two's complement: may carry a leading zero byte
        val magnitude = bytes.copyOfRange(bytes.indexOfFirst { it != 0.toByte() }.coerceAtLeast(0), bytes.size)
        require(value.signum() >= 0 && magnitude.size <= 32) { "a P-256 coordinate" }
        return ByteArray(32 - magnitude.size) + magnitude
    }

    /** The parameters of P-256 (secp256r1), as the platform gives them. */
    internal val p256: ECParameterSpec by lazy {
        AlgorithmParameters.getInstance("EC").run {
            init(ECGenParameterSpec("secp256r1"))
            getParameterSpec(ECParameterSpec::class.java)
        }
    }

    private fun isP256(params: ECParameterSpec): Boolean =
        params.curve == p256.curve && params.generator == p256.generator && params.order == p256.order &&
            params.cofactor == p256.cofactor
}
