package familyhub.hubkit.sealed

import java.nio.ByteBuffer
import java.nio.CharBuffer
import java.nio.charset.CodingErrorAction
import java.security.GeneralSecurityException
import java.security.SecureRandom
import java.security.interfaces.RSAPublicKey
import java.util.Base64
import javax.crypto.Cipher

// Sealed setup fields (contract.FieldSealed, docs/CONTRACT.md "Sealed fields"): the app encrypts a setup value to the
// public key the module publishes in SetupState.key, so the hub, the tunnel and every log only ever carry ciphertext.
// The checks and the bytes are those of pkg/contract/sealed and of HubKit's Sealed (family-hub v1.11.0): RSA-OAEP with
// SHA-256 and MGF1-SHA-256 under a label that binds the value to one module, account, person, field and key, sent as
// sealed.v1.<kid>.<base64url of the ciphertext, without padding>.
//
// The EME-OAEP encoding is written out here (Oaep.kt) and only raw RSA comes from the platform
// (RSA/ECB/NoPadding): the platform's OAEP transformations do not reliably use MGF1-SHA-256 (AndroidKeyStore takes
// MGF1-SHA-1 for OAEPWithSHA-256AndMGF1Padding). HubKit never decrypts.

/** contract.SealKey: a module's public key for sealed fields, RSA 3072 (e = 65537) as standard base64 of the DER SPKI. */
data class SealKey(
    /** 1-64 characters of [A-Za-z0-9_-]. */
    val kid: String,
    /** "RSA-OAEP-256". */
    val alg: String,
    /** Standard base64, padded, of the DER SubjectPublicKeyInfo. */
    val spki: String,
)

/**
 * What a value is sealed for; [account] and [person] are the ids of the identity the hub signs (acc, sub). [form] is
 * null for a setup field, and the id of the form for a field of a module's form, which has its own label.
 */
data class SealTarget(
    val module: String,
    val account: String,
    val person: String,
    val field: String,
    val form: String? = null,
)

/**
 * Why nothing was sealed: the key is not one to encrypt to ([KEY]: send nothing), or the value is too long for it
 * ([TOO_LONG]). [reason] is the web's SealError reason.
 */
enum class SealError(val reason: String) {
    KEY("key"),
    TOO_LONG("too_long"),
}

/** Thrown by [Sealed.seal]; [error] says why. */
class SealException(val error: SealError) : Exception(error.reason)

/** Seals setup values for the module that asks for them (sealed fields). */
object Sealed {
    /** SealKey.alg of every key the app seals to. */
    const val ALG = "RSA-OAEP-256"

    internal const val BITS = 3072
    internal const val MODULUS_BYTES = BITS / 8
    internal const val PREFIX = "sealed.v1."
    private const val HASH_LENGTH = 32

    /** The longest value, in UTF-8 bytes, RSA-OAEP with SHA-256 encrypts under a 3072-bit key: 384 − 2·32 − 2 = 318. */
    const val MAX_SEALED_BYTES = MODULUS_BYTES - 2 * HASH_LENGTH - 2

    /**
     * pkg/contract/sealed.Label for a setup field, `fh-sealed/v1|<module>|<account>|<person>|<field>|<kid>`, and
     * sealed.FormLabel for a form's field, `fh-sealed-form/v1|<module>|<account>|<person>|<form>|<field>|<kid>`: a value
     * sealed for one never opens as the other, nor for another form or field.
     */
    fun label(target: SealTarget, kid: String): String {
        val form = target.form
        if (form != null) {
            return "fh-sealed-form/v1|${target.module}|${target.account}|${target.person}|$form|${target.field}|$kid"
        }
        return "fh-sealed/v1|${target.module}|${target.account}|${target.person}|${target.field}|$kid"
    }

    /** The length of [value] in UTF-8 as [seal] encodes it, the measure of [MAX_SEALED_BYTES]. */
    fun sealedBytes(value: String): Int {
        val bytes = utf8(value)
        val count = bytes.size
        bytes.fill(0)
        return count
    }

    /**
     * Encrypts [value] to the module's [key] for [target] and gives the sealed form, the only one the hub passes on.
     * A value over [MAX_SEALED_BYTES] is [SealError.TOO_LONG]; a missing key, or one the app must not encrypt to, is
     * [SealError.KEY], and so is a failure of the platform's cryptography: nothing is sealed then.
     */
    @OptIn(SealedKnownAnswerApi::class)
    @Throws(SealException::class)
    fun seal(value: String, key: SealKey?, target: SealTarget): String {
        val seed = ByteArray(HASH_LENGTH)
        try {
            SecureRandom().nextBytes(seed)
            return seal(value, key, target, seed)
        } finally {
            seed.fill(0)
        }
    }

    /**
     * [seal] with the OAEP [seed] given instead of a random one, for known-answer tests only: a seed that is not fresh
     * and random breaks the encryption.
     */
    @SealedKnownAnswerApi
    @Throws(SealException::class)
    fun seal(value: String, key: SealKey?, target: SealTarget, seed: ByteArray): String {
        val plain = utf8(value)
        try {
            if (plain.size > MAX_SEALED_BYTES) throw SealException(SealError.TOO_LONG)
            val sealingKey = importKey(key)
            val label = utf8(label(target, sealingKey.kid))
            val ciphertext = encrypt(plain, label, seed, sealingKey.publicKey)
            return PREFIX + sealingKey.kid + "." + base64Url(ciphertext)
        } finally {
            plain.fill(0)
        }
    }

    /**
     * RSAES-OAEP-ENCRYPT (RFC 8017 §7.1.1): the EME-OAEP encoding ([Oaep.encode]), then RSAEP, c = EM^e mod n, by the
     * platform's raw RSA, as k = 384 bytes.
     */
    @OptIn(SealedKnownAnswerApi::class)
    internal fun encrypt(message: ByteArray, label: ByteArray, seed: ByteArray, key: RSAPublicKey): ByteArray {
        val em = Oaep.encode(message, label, seed, MODULUS_BYTES)
        try {
            val ciphertext = try {
                val cipher = Cipher.getInstance("RSA/ECB/NoPadding")
                cipher.init(Cipher.ENCRYPT_MODE, key)
                cipher.doFinal(em)
            } catch (_: GeneralSecurityException) {
                throw SealException(SealError.KEY)
            }
            if (ciphertext.size != MODULUS_BYTES) throw SealException(SealError.KEY)
            return ciphertext
        } finally {
            em.fill(0)
        }
    }

    /** Base64url without padding (RFC 4648 §5), as Go's base64.RawURLEncoding writes it. */
    internal fun base64Url(bytes: ByteArray): String = Base64.getUrlEncoder().withoutPadding().encodeToString(bytes)

    /**
     * The UTF-8 of [text] as the web's TextEncoder writes it: a lone UTF-16 surrogate, which a Kotlin string may hold
     * and a Swift one may not, becomes U+FFFD (EF BF BD) rather than the "?" of String.toByteArray.
     */
    internal fun utf8(text: String): ByteArray {
        val encoder = Charsets.UTF_8.newEncoder()
            .onMalformedInput(CodingErrorAction.REPLACE)
            .onUnmappableCharacter(CodingErrorAction.REPLACE)
            .replaceWith(REPLACEMENT_CHARACTER)
        // One buffer big enough for any text (a UTF-16 unit is at most 3 bytes of UTF-8, a surrogate pair 4 for 2), so
        // the encoder never grows it and leaves no partial copy of the plaintext behind.
        val buffer = ByteBuffer.allocate(text.length * 3)
        try {
            check(!encoder.encode(CharBuffer.wrap(text), buffer, true).isOverflow) { "UTF-8: the buffer is too small" }
            check(!encoder.flush(buffer).isOverflow) { "UTF-8: the buffer is too small" }
            buffer.flip()
            val bytes = ByteArray(buffer.remaining())
            buffer.get(bytes)
            return bytes
        } finally {
            buffer.array().fill(0)
        }
    }

    private val REPLACEMENT_CHARACTER = byteArrayOf(0xEF.toByte(), 0xBF.toByte(), 0xBD.toByte())
}
