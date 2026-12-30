package familyhub.hubkit.confirm

import familyhub.hubkit.auth.WebAuthnWire
import familyhub.hubkit.sealed.DerReader
import familyhub.hubkit.sealed.DerTag
import java.math.BigInteger
import java.nio.ByteBuffer
import java.security.GeneralSecurityException
import java.security.KeyFactory
import java.security.MessageDigest
import java.security.Signature
import java.security.interfaces.ECPublicKey
import java.security.spec.ECFieldFp
import java.security.spec.ECPoint
import java.security.spec.ECPublicKeySpec

// The formats of confirmations (docs/CONTRACT.md "Formats", Go's pkg/contract/confirm), byte for byte: keys are P-256
// points in X9.63 (65 bytes), signatures ECDSA P-256 over SHA-256 as r || s (64 bytes), both base64url without padding;
// every signed message is a Tuple. HPKE, which seals bundles and envelopes, is ConfirmHpke.kt.
//
// Ported from ios/HubKit/Sources/HubKit/Confirm/ConfirmFormat.swift (family-hub v1.11.0). Java signs and verifies
// ECDSA in DER, where CryptoKit gives r || s, so the conversion between the two is this port's own.

/** Why a format did not hold. */
enum class ConfirmError {
    /** Not an uncompressed P-256 public key, or a receiver's key that is expired or lives too long. */
    KEY,

    /** A signature that does not verify, or is not 64 bytes. */
    SIGNATURE,

    /** Not of the expected form (a prefix, a key id, base64url, a size, a text that is not valid Unicode). */
    FORMAT,

    /** Sealed to a key other than the one it is opened with. */
    UNKNOWN_KEY,

    /** A sealed text that does not open: another binding, a changed ciphertext, a plaintext that is not of its form. */
    OPEN,

    /** An envelope whose plaintext is above its limit (the phone answers `failed`/`too_large`). */
    TOO_LARGE,
}

/** Thrown by the formats of confirmations; [error] says why. */
class ConfirmException(val error: ConfirmError, cause: Throwable? = null) : Exception(error.name, cause)

/** The encodings and building blocks every confirmation format shares. */
object ConfirmFormat {
    /** An uncompressed P-256 point: `0x04 || X || Y`. */
    const val KEY_LENGTH = 65

    /** `r || s`. */
    const val SIGNATURE_LENGTH = 64

    /** How far in the future a receiver's short-lived key may expire when the phone uses it, in seconds. */
    const val MAX_RECEIVER_KEY_LIFE_SECONDS = 3600L

    /** The encapsulated key of DHKEM(P-256), the first bytes of a ciphertext. */
    internal const val ENC_LENGTH = 65

    /** The AES-GCM tag, the last bytes of a ciphertext. */
    internal const val TAG_LENGTH = 16

    private const val KID_BYTES = 16
    private const val KID_LENGTH = 22
    private const val FINGERPRINT_BYTES = 10
    private const val COORDINATE_LENGTH = 32

    /** The labels of the tuples: the first field of each. */
    internal object Label {
        const val DEVICE_KEYS = "fh-device-keys/v1"
        const val RECEIVER_KEY = "fh-receiver-key/v1"
        const val DEVICE_SEAL = "fh-dsealed/v1"
        const val BUNDLE_SIG = "fh-dsealed-sig/v1"
        const val REQUEST = "fh-confirm/v1"
        const val DECISION = "fh-confirm-decision/v1"

        /** Every decision on an item with a mint; its bundle is covered too. */
        const val DECISION_V2 = "fh-confirm-decision/v2"
        const val ENVELOPE = "fh-envelope/v1"
        const val ENVELOPE_SIG = "fh-envelope-sig/v1"
    }

    // Encodings

    /**
     * The hub's name of a module followed by its id (docs/PUSH.md, "Confirmations"): a module picks its own name, even
     * another module's, never its id. A hub that names it so already (`… · id`) is taken as it is; a name that is empty
     * or the id itself gives the id alone (`ConfirmRequest.moduleLabel`).
     */
    fun moduleLabel(name: String?, module: String): String {
        val trimmed = name.orEmpty().trim { it.isWhitespace() }
        if (module.isEmpty()) return trimmed
        if (trimmed.isEmpty() || trimmed == module) return module
        return if (trimmed.endsWith(" · $module")) trimmed else "$trimmed · $module"
    }

    /** base64url without padding: every key, signature, hash and ciphertext. */
    fun encode(data: ByteArray): String = WebAuthnWire.base64Url(data)

    /** Reverses [encode] strictly: no padding, no other characters, no stray bits. Null otherwise. */
    fun decode(text: String): ByteArray? = WebAuthnWire.decodeBase64Url(text)

    /** A Tuple: each field as its length (4 bytes, big endian) and its bytes. */
    fun tuple(vararg fields: ByteArray): ByteArray {
        val out = ByteBuffer.allocate(fields.sumOf { 4 + it.size })
        for (field in fields) out.putInt(field.size).put(field)
        return out.array()
    }

    /** A Tuple of texts, each as its UTF-8; a lone UTF-16 surrogate in any of them is [ConfirmError.FORMAT]. */
    fun tuple(fields: List<String>): ByteArray = tuple(*Array(fields.size) { utf8(fields[it]) })

    /**
     * The UTF-8 of [text]. A lone UTF-16 surrogate, which a Kotlin string may hold and no UTF-8 can carry, is
     * [ConfirmError.FORMAT]: a replacement would sign a text other than the one shown.
     */
    internal fun utf8(text: String): ByteArray = try {
        text.encodeToByteArray(throwOnInvalidSequence = true)
    } catch (e: CharacterCodingException) {
        throw ConfirmException(ConfirmError.FORMAT, e)
    }

    /**
     * The entries in byte order of their keys' UTF-8, as Go's `slices.Sorted(maps.Keys(m))` orders them. Kotlin's own
     * order of strings is by UTF-16 units, which puts U+10000 and above before U+E000 to U+FFFF.
     */
    internal fun <V> sortedEntries(map: Map<String, V>): List<Map.Entry<String, V>> =
        map.entries.map { it to utf8(it.key) }.sortedWith { a, b -> compareBytes(a.second, b.second) }.map { it.first }

    // Arrays.compareUnsigned needs API 33.
    private fun compareBytes(a: ByteArray, b: ByteArray): Int {
        for (i in 0 until minOf(a.size, b.size)) {
            val order = (a[i].toInt() and 0xFF) - (b[i].toInt() and 0xFF)
            if (order != 0) return order
        }
        return a.size - b.size
    }

    internal fun sha256(data: ByteArray): ByteArray = MessageDigest.getInstance("SHA-256").digest(data)

    // Keys

    /** A platform key as the wire carries it: the 65 bytes of its point. Another curve is [ConfirmError.KEY]. */
    fun x963(key: ECPublicKey): ByteArray = try {
        WebAuthnWire.uncompressedPoint(key)
    } catch (e: IllegalArgumentException) {
        throw ConfirmException(ConfirmError.KEY, e)
    }

    /** A public key of the wire: base64url of an uncompressed point on P-256. Anything else is [ConfirmError.KEY]. */
    fun decodeKey(text: String): ByteArray {
        val raw = decode(text) ?: throw ConfirmException(ConfirmError.KEY)
        publicKey(raw)
        return raw
    }

    /**
     * The platform key of an uncompressed point (65 bytes). The point is checked here, as not every provider does it:
     * both coordinates below the field's prime, and the curve's equation.
     */
    internal fun publicKey(raw: ByteArray): ECPublicKey {
        if (raw.size != KEY_LENGTH || raw[0] != 0x04.toByte()) throw ConfirmException(ConfirmError.KEY)
        val x = BigInteger(1, raw.copyOfRange(1, 1 + COORDINATE_LENGTH))
        val y = BigInteger(1, raw.copyOfRange(1 + COORDINATE_LENGTH, KEY_LENGTH))
        val curve = WebAuthnWire.p256.curve
        val p = (curve.field as ECFieldFp).p
        val onCurve = x < p && y < p &&
            (y * y - (x * x * x + curve.a * x + curve.b)).mod(p).signum() == 0
        if (!onCurve) throw ConfirmException(ConfirmError.KEY)
        return try {
            val spec = ECPublicKeySpec(ECPoint(x, y), WebAuthnWire.p256)
            KeyFactory.getInstance("EC").generatePublic(spec) as ECPublicKey
        } catch (e: GeneralSecurityException) {
            throw ConfirmException(ConfirmError.KEY, e)
        }
    }

    /** A key's id: base64url of the first 16 bytes of the SHA-256 of its 65 bytes (22 characters). */
    fun kid(key: ByteArray): String = encode(sha256(key).copyOf(KID_BYTES))

    /**
     * What a person compares: the first 10 bytes of the SHA-256 of the key in base32 (RFC 4648, A-Z and 2-7), four
     * groups of four, e.g. `YWKM KTLR HZN7 PWC2`.
     */
    fun fingerprint(key: ByteArray): String {
        val bits = BigInteger(1, sha256(key).copyOf(FINGERPRINT_BYTES))
        // 80 bits are exactly 16 characters of 5 bits, the highest first.
        return (15 downTo 0).map { BASE32[bits.shiftRight(5 * it).toInt() and 31] }
            .chunked(4).joinToString(" ") { it.joinToString("") }
    }

    private const val BASE32 = "ABCDEFGHIJKLMNOPQRSTUVWXYZ234567"

    // Signatures

    /**
     * `r || s` (64 bytes) of an ECDSA P-256 signature in DER, as `SHA256withECDSA` gives it:
     * `SEQUENCE { INTEGER r, INTEGER s }`. What is not exactly that, or has r or s outside 1..n-1, is
     * [ConfirmError.SIGNATURE].
     */
    fun signatureFromDer(der: ByteArray): ByteArray {
        val whole = DerReader(der)
        val pair = DerReader(whole.read(DerTag.SEQUENCE) ?: throw ConfirmException(ConfirmError.SIGNATURE))
        val r = pair.read(DerTag.INTEGER)
        val s = pair.read(DerTag.INTEGER)
        if (r == null || s == null || !pair.isAtEnd || !whole.isAtEnd) throw ConfirmException(ConfirmError.SIGNATURE)
        return fixedLength(r) + fixedLength(s)
    }

    /** The contents of a DER INTEGER as 32 bytes, big-endian, left-padded with zeros. */
    private fun fixedLength(contents: ByteArray): ByteArray {
        val value = if (contents.isEmpty()) BigInteger.ZERO else BigInteger(contents)
        // toByteArray is the shortest two's complement, which is what DER asks of an INTEGER.
        if (!inRange(value) || !value.toByteArray().contentEquals(contents)) {
            throw ConfirmException(ConfirmError.SIGNATURE)
        }
        val magnitude = if (contents[0] == 0.toByte()) contents.copyOfRange(1, contents.size) else contents
        return ByteArray(COORDINATE_LENGTH - magnitude.size) + magnitude
    }

    /** The DER of `r || s`, for the platform to verify. Not 64 bytes, or r or s outside 1..n-1: SIGNATURE. */
    internal fun signatureToDer(signature: ByteArray): ByteArray {
        if (signature.size != SIGNATURE_LENGTH) throw ConfirmException(ConfirmError.SIGNATURE)
        val r = BigInteger(1, signature.copyOfRange(0, COORDINATE_LENGTH))
        val s = BigInteger(1, signature.copyOfRange(COORDINATE_LENGTH, SIGNATURE_LENGTH))
        if (!inRange(r) || !inRange(s)) throw ConfirmException(ConfirmError.SIGNATURE)
        val integers = derInteger(r) + derInteger(s)
        // At most 2 * (2 + 33) bytes, so every length takes one byte.
        return byteArrayOf(DerTag.SEQUENCE.toByte(), integers.size.toByte()) + integers
    }

    private fun derInteger(value: BigInteger): ByteArray {
        val contents = value.toByteArray()
        return byteArrayOf(DerTag.INTEGER.toByte(), contents.size.toByte()) + contents
    }

    private fun inRange(value: BigInteger): Boolean = value.signum() > 0 && value < WebAuthnWire.p256.order

    /**
     * Checks [signature] (`r || s`) over [message] with the ECDSA P-256 key [key] (65 bytes): [ConfirmError.KEY] for
     * a key that is none, [ConfirmError.SIGNATURE] for a signature that does not verify.
     */
    fun verify(key: ByteArray, message: ByteArray, signature: ByteArray) {
        val publicKey = publicKey(key)
        val der = signatureToDer(signature)
        val valid = try {
            Signature.getInstance("SHA256withECDSA").run {
                initVerify(publicKey)
                update(message)
                verify(der)
            }
        } catch (e: GeneralSecurityException) {
            throw ConfirmException(ConfirmError.SIGNATURE, e)
        }
        if (!valid) throw ConfirmException(ConfirmError.SIGNATURE)
    }

    // Sealed strings

    /** The key id and the decoded payload of a `<prefix><kid>.<base64url>` string. */
    internal class Cut(val kid: String, val payload: ByteArray)

    /** Splits `<prefix><kid>.<base64url>`; [maxLength] bounds the whole string. Anything else is FORMAT. */
    internal fun cut(value: String, prefix: String, maxLength: Int): Cut {
        if (value.length > maxLength || !value.startsWith(prefix)) throw ConfirmException(ConfirmError.FORMAT)
        val dot = value.indexOf('.', prefix.length)
        if (dot != prefix.length + KID_LENGTH) throw ConfirmException(ConfirmError.FORMAT)
        val kid = value.substring(prefix.length, dot)
        val payload = decode(value.substring(dot + 1))
        if (decode(kid) == null || payload == null) throw ConfirmException(ConfirmError.FORMAT)
        return Cut(kid, payload)
    }

    /** Checks the size of a [ciphertext]: the encapsulated key, 1 to [maxPlain] / [padding] whole blocks, the tag. */
    internal fun checkCiphertext(ciphertext: ByteArray, padding: Int, maxPlain: Int) {
        val body = ciphertext.size - ENC_LENGTH - TAG_LENGTH
        if (body < padding || body % padding != 0 || body > maxPlain) throw ConfirmException(ConfirmError.FORMAT)
    }
}
