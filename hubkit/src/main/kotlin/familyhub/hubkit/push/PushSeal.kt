package familyhub.hubkit.push

import java.security.GeneralSecurityException
import java.security.NoSuchAlgorithmException
import java.security.SecureRandom
import java.util.Base64
import javax.crypto.Cipher
import javax.crypto.spec.IvParameterSpec
import javax.crypto.spec.SecretKeySpec

/**
 * Marks sealing with a nonce given by the caller. A nonce used twice under one key breaks ChaCha20-Poly1305: only
 * known-answer tests may give one, and they must opt in explicitly.
 */
@RequiresOptIn(
    message = "A fixed nonce breaks the encryption: for known-answer tests only.",
    level = RequiresOptIn.Level.ERROR,
)
@Retention(AnnotationRetention.BINARY)
@Target(AnnotationTarget.FUNCTION)
annotation class PushKnownAnswerApi

/**
 * The sealed payload's cipher (`fh:docs/PUSH.md`, "The sealed payload"): ChaCha20-Poly1305 (RFC 8439) with the
 * device's key, a random 12-byte nonce and the associated data `fhpush1|<bundle>|<device>`; the plaintext is the JSON
 * and zero bytes up to the next multiple of 256 (at least one); `s` is standard base64, padded, of
 * `nonce ‖ ciphertext ‖ tag`.
 *
 * The cipher is the platform's: Android has it since API 28, the JDK since 11.
 *
 * Ported from `PushSeal` in `fh:ios/HubKit/Sources/HubKit/Push/PushPayload.swift` (family-hub v1.11.0).
 */
object PushSeal {
    /** The padding block. */
    const val BLOCK = 256

    /** The size of a device's seal key. */
    const val KEY_BYTES = 32

    private const val NONCE_BYTES = 12
    private const val TAG_BYTES = 16

    /** The longest `s` this app opens: base64 of 8 KiB. The hub's largest push is 5120 bytes in all. */
    private const val MAX_SEALED_CHARS = (8 shl 10) * 4 / 3 + 4

    /** `fhpush1|<bundle>|<device>`: a payload opens only in the app it was sent to and only for its device entry. */
    internal fun associatedData(bundle: String, device: String): ByteArray =
        "fhpush1|$bundle|$device".encodeToByteArray()

    /**
     * Opens [s] and strips the trailing zero bytes: the payload's JSON. Fails with [PushOpenError.Malformed] or
     * [PushOpenError.CannotOpen].
     */
    @Throws(PushOpenException::class)
    fun open(s: String, key: ByteArray, bundle: String, device: String): ByteArray {
        if (key.size != KEY_BYTES) throw PushOpenException(PushOpenError.CannotOpen)
        val raw = decodeBase64(s)?.takeIf { it.size >= NONCE_BYTES + TAG_BYTES }
            ?: throw PushOpenException(PushOpenError.Malformed)
        val cipher = cipher()
        val padded = try {
            cipher.init(Cipher.DECRYPT_MODE, SecretKeySpec(key, KEY_ALGORITHM), IvParameterSpec(raw, 0, NONCE_BYTES))
            cipher.updateAAD(associatedData(bundle, device))
            cipher.doFinal(raw, NONCE_BYTES, raw.size - NONCE_BYTES)
        } catch (_: GeneralSecurityException) {
            throw PushOpenException(PushOpenError.CannotOpen)
        }
        return strip(padded)
    }

    /** Seals [payload] as the hub does, under a random nonce: for the fake hub and the tests. */
    fun seal(payload: PushPayload, key: ByteArray, bundle: String, device: String): String =
        seal(PushPayloadJson.write(payload), key, bundle, device)

    /** Seals a payload's [json] as the hub does: padded, under a random nonce. */
    @OptIn(PushKnownAnswerApi::class)
    fun seal(json: ByteArray, key: ByteArray, bundle: String, device: String): String =
        seal(json, key, bundle, device, ByteArray(NONCE_BYTES).also(SecureRandom()::nextBytes))

    /** [seal] with the [nonce] given instead of a random one, for known-answer tests only. */
    @PushKnownAnswerApi
    fun seal(json: ByteArray, key: ByteArray, bundle: String, device: String, nonce: ByteArray): String {
        require(key.size == KEY_BYTES) { "the seal key is not $KEY_BYTES bytes" }
        require(nonce.size == NONCE_BYTES) { "the nonce is not $NONCE_BYTES bytes" }
        val cipher = cipher()
        cipher.init(Cipher.ENCRYPT_MODE, SecretKeySpec(key, KEY_ALGORITHM), IvParameterSpec(nonce))
        cipher.updateAAD(associatedData(bundle, device))
        return Base64.getEncoder().encodeToString(nonce + cipher.doFinal(pad(json)))
    }

    /** [json] and zero bytes up to the next multiple of [BLOCK] (at least one). */
    internal fun pad(json: ByteArray): ByteArray = json.copyOf((json.size / BLOCK + 1) * BLOCK)

    /** The bytes without their trailing zero bytes. */
    internal fun strip(padded: ByteArray): ByteArray = padded.copyOf(padded.indexOfLast { it != 0.toByte() } + 1)

    /** Standard base64 with its padding, else null. `java.util.Base64` alone also takes a text without the padding. */
    private fun decodeBase64(s: String): ByteArray? {
        if (s.length > MAX_SEALED_CHARS || s.length % 4 != 0) return null
        return try {
            Base64.getDecoder().decode(s)
        } catch (_: IllegalArgumentException) {
            null
        }
    }

    private const val KEY_ALGORITHM = "ChaCha20"

    /**
     * The AEAD under the JDK's name, else under the one Android documents. Both names are the AEAD only: neither can
     * fall back to ChaCha20 without its tag.
     */
    private fun cipher(): Cipher = try {
        Cipher.getInstance("ChaCha20-Poly1305")
    } catch (_: NoSuchAlgorithmException) {
        Cipher.getInstance("ChaCha20/Poly1305/NoPadding")
    }
}
