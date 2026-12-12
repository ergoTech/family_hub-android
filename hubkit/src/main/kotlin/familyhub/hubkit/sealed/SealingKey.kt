package familyhub.hubkit.sealed

import java.math.BigInteger
import java.security.GeneralSecurityException
import java.security.KeyFactory
import java.security.interfaces.RSAPublicKey
import java.security.spec.RSAPublicKeySpec
import java.util.Base64

// Ported from ios/HubKit/Sources/HubKit/Sealed/SealingKey.swift (family-hub v1.11.0).

/** A published [SealKey] that passed every check of [importKey], as a platform key to encrypt to. */
internal class SealingKey(val kid: String, val publicKey: RSAPublicKey)

/** The contents of the OID rsaEncryption, 1.2.840.113549.1.1.1 (RFC 8017 §A.1), the algorithm of the SPKI. */
internal val RSA_ENCRYPTION_OID: ByteArray =
    byteArrayOf(0x2A, 0x86.toByte(), 0x48, 0x86.toByte(), 0xF7.toByte(), 0x0D, 0x01, 0x01, 0x01)

private val RSA_EXPONENT_65537 = byteArrayOf(0x01, 0x00, 0x01)

/**
 * Checks a published key as pkg/contract/sealed.CheckKey and the web's importSealKey do (the algorithm, the key id, an
 * SPKI of RSA 3072 with e = 65537) and makes it a key to encrypt to. Anything else is [SealError.KEY]: the app must not
 * encrypt to it.
 */
internal fun importKey(key: SealKey?): SealingKey {
    if (key == null || key.alg != Sealed.ALG || !isKid(key.kid)) throw SealException(SealError.KEY)
    val der = spkiDer(key.spki) ?: throw SealException(SealError.KEY)
    val modulus = rsaModulus(der) ?: throw SealException(SealError.KEY)
    val publicKey = try {
        val spec = RSAPublicKeySpec(BigInteger(1, modulus), BigInteger.valueOf(65537))
        KeyFactory.getInstance("RSA").generatePublic(spec) as? RSAPublicKey
    } catch (_: GeneralSecurityException) {
        null
    } ?: throw SealException(SealError.KEY)
    // The platform must hold the key that was checked: its size, its exponent, and the same SPKI written back.
    if (publicKey.modulus.bitLength() != Sealed.BITS ||
        publicKey.publicExponent != BigInteger.valueOf(65537) ||
        publicKey.encoded?.contentEquals(der) != true
    ) {
        throw SealException(SealError.KEY)
    }
    return SealingKey(key.kid, publicKey)
}

/** 1-64 characters of [A-Za-z0-9_-], the hub's and the web's `^[A-Za-z0-9_-]{1,64}$`, checked char by char. */
internal fun isKid(kid: String): Boolean =
    kid.length in 1..64 && kid.all { it in 'A'..'Z' || it in 'a'..'z' || it in '0'..'9' || it == '_' || it == '-' }

/**
 * Decodes SealKey.spki: standard base64 with padding. Line breaks (\r, \n) are skipped, as Go's base64.StdEncoding
 * skips them (the hub checks every key with it); the rest must be the canonical encoding of the bytes it gives.
 */
internal fun spkiDer(spki: String): ByteArray? {
    val text = spki.filter { it != '\r' && it != '\n' }
    val der = try {
        Base64.getDecoder().decode(text)
    } catch (_: IllegalArgumentException) {
        return null
    }
    // java.util.Base64 takes a missing padding and nonzero unused bits; the canonical encoding has neither.
    if (Base64.getEncoder().encodeToString(der) != text) return null
    return der
}

/**
 * The contents of the modulus INTEGER inside a SubjectPublicKeyInfo (RFC 5280 §4.1.2.7, RFC 3279 §2.3.1), if [der] is
 * exactly
 *
 *     SEQUENCE { SEQUENCE { OID rsaEncryption, NULL }, BIT STRING { 0 unused bits, SEQUENCE { n, e } } }
 *
 * in DER, with n a modulus of exactly 3072 bits, odd, and e = 65537, both minimal positive INTEGERs, and nothing else
 * anywhere. It gives null for anything else.
 */
internal fun rsaModulus(der: ByteArray): ByteArray? {
    val whole = DerReader(der)
    val info = whole.read(DerTag.SEQUENCE) ?: return null
    if (!whole.isAtEnd) return null

    val spki = DerReader(info)
    val algorithm = spki.read(DerTag.SEQUENCE) ?: return null
    val bitString = spki.read(DerTag.BIT_STRING) ?: return null
    if (!spki.isAtEnd) return null

    val algorithmIdentifier = DerReader(algorithm)
    val oid = algorithmIdentifier.read(DerTag.OBJECT_IDENTIFIER) ?: return null
    if (!oid.contentEquals(RSA_ENCRYPTION_OID)) return null
    val parameters = algorithmIdentifier.read(DerTag.NULL) ?: return null
    if (parameters.isNotEmpty() || !algorithmIdentifier.isAtEnd) return null

    // The first byte of a BIT STRING counts the unused bits of its last byte.
    if (bitString.isEmpty() || bitString[0].toInt() != 0) return null
    val rsaPublicKey = bitString.copyOfRange(1, bitString.size)

    val key = DerReader(rsaPublicKey)
    val integers = key.read(DerTag.SEQUENCE) ?: return null
    if (!key.isAtEnd) return null
    val fields = DerReader(integers)
    val n = fields.read(DerTag.INTEGER) ?: return null
    val e = fields.read(DerTag.INTEGER) ?: return null
    if (!fields.isAtEnd) return null

    // A positive 3072-bit n in minimal DER is 0x00 (as its top bit is set), then 384 bytes, the first with its top bit
    // set. It is odd, as every RSA modulus is (Go's rsa.EncryptOAEP refuses an even one too).
    if (n.size != Sealed.MODULUS_BYTES + 1 || n[0].toInt() != 0 || n[1].unsigned() < 0x80 ||
        (n[n.size - 1].toInt() and 1) != 1
    ) {
        return null
    }
    // e = 65537 in minimal DER.
    if (!e.contentEquals(RSA_EXPONENT_65537)) return null
    return n
}
