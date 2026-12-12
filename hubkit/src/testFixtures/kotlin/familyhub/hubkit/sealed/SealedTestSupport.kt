package familyhub.hubkit.sealed

import java.nio.ByteBuffer
import java.nio.charset.CharacterCodingException
import java.nio.charset.CodingErrorAction
import java.security.KeyPairGenerator
import java.security.PrivateKey
import java.security.interfaces.RSAPublicKey
import java.security.spec.MGF1ParameterSpec
import java.util.Base64
import javax.crypto.Cipher
import javax.crypto.spec.OAEPParameterSpec
import javax.crypto.spec.PSource

// The module's side of sealed values, for the tests only: HubKit never decrypts. A value is opened with the JDK's own
// RSA-OAEP (SunJCE) under explicit parameters, SHA-256 and MGF1-SHA-256 with the label, so the decoding is not the code
// under test. Ported from ios/HubKit/Tests/HubKitTests/Sealed/SealedTestSupport.swift (family-hub v1.11.0).

/** The error of a test helper. */
class SealedTestFailure(message: String) : Exception(message)

/** The label of docs/CONTRACT.md for a setup field, written out by hand, apart from [Sealed.label]. */
fun contractLabel(target: SealTarget, kid: String): String =
    listOf("fh-sealed/v1", target.module, target.account, target.person, target.field, kid).joinToString("|")

/** The OAEP parameters of the contract: SHA-256, MGF1 with SHA-256, the label. */
fun contractOaep(label: ByteArray, mgf1: MGF1ParameterSpec = MGF1ParameterSpec.SHA256): OAEPParameterSpec =
    OAEPParameterSpec("SHA-256", "MGF1", mgf1, PSource.PSpecified(label))

/**
 * Go's sealed.Open for the tests: the sealed form with [kid], RSA-OAEP decryption with [privateKey] under [label]
 * ([mgf1] for the mask), then strict UTF-8. It throws when anything does not match.
 */
fun openSealed(
    value: String,
    label: String,
    kid: String,
    privateKey: PrivateKey,
    mgf1: MGF1ParameterSpec = MGF1ParameterSpec.SHA256,
): String {
    val form = SealedForm.parse(value)
    if (form.kid != kid) throw SealedTestFailure("sealed to another key: ${form.kid}")
    val cipher = Cipher.getInstance("RSA/ECB/OAEPPadding")
    cipher.init(Cipher.DECRYPT_MODE, privateKey, contractOaep(label.toByteArray(Charsets.UTF_8), mgf1))
    val message = cipher.doFinal(form.ciphertext)
    return strictUtf8(message)
}

/** Decodes [bytes] as UTF-8 and throws on anything that is not. */
fun strictUtf8(bytes: ByteArray): String = try {
    Charsets.UTF_8.newDecoder()
        .onMalformedInput(CodingErrorAction.REPORT)
        .onUnmappableCharacter(CodingErrorAction.REPORT)
        .decode(ByteBuffer.wrap(bytes))
        .toString()
} catch (e: CharacterCodingException) {
    throw SealedTestFailure("the plaintext is not UTF-8: $e")
}

/** A sealed value taken apart: `sealed.v1.<kid>.<base64url without padding of a 384-byte ciphertext>`. */
class SealedForm(val kid: String, val ciphertext: ByteArray) {
    companion object {
        private const val PREFIX = "sealed.v1."
        private val ALPHABET = ('A'..'Z') + ('a'..'z') + ('0'..'9') + '-' + '_'
        private val KID = Regex("[A-Za-z0-9_-]{1,64}")

        fun parse(value: String): SealedForm {
            if (!value.startsWith(PREFIX)) throw SealedTestFailure("no sealed.v1. prefix")
            val parts = value.substring(PREFIX.length).split(".")
            if (parts.size != 2 || !KID.matches(parts[0])) throw SealedTestFailure("not <kid>.<ciphertext>")
            val encoded = parts[1]
            if (encoded.isEmpty() || !encoded.all { it in ALPHABET }) {
                throw SealedTestFailure("the ciphertext is not base64url without padding")
            }
            val bytes = try {
                Base64.getUrlDecoder().decode(encoded)
            } catch (e: IllegalArgumentException) {
                throw SealedTestFailure("the ciphertext is not base64url: $e")
            }
            if (bytes.size != 384) throw SealedTestFailure("the ciphertext is not 384 bytes")
            return SealedForm(parts[0], bytes)
        }
    }
}

/** A new RSA key pair made by the JDK, with its [SealKey]. */
class FreshKey(val privateKey: PrivateKey, val publicKey: RSAPublicKey, val sealKey: SealKey)

/** Makes a new RSA key pair of [bits] (e = 65537) and gives it with its SealKey for [kid]. */
fun freshKey(bits: Int, kid: String = "fresh"): FreshKey {
    val generator = KeyPairGenerator.getInstance("RSA")
    generator.initialize(bits)
    val pair = generator.generateKeyPair()
    val publicKey = pair.public as RSAPublicKey
    val spki = Base64.getEncoder().encodeToString(publicKey.encoded)
    return FreshKey(pair.private, publicKey, SealKey(kid = kid, alg = Sealed.ALG, spki = spki))
}

/** Writes the DER of an RSA SPKI, also with something wrong on purpose. */
object DerBuilder {
    fun element(tag: Int, contents: ByteArray): ByteArray = byteArrayOf(tag.toByte()) + length(contents.size) + contents

    fun length(count: Int): ByteArray = when {
        count < 0x80 -> byteArrayOf(count.toByte())
        count < 0x100 -> byteArrayOf(0x81.toByte(), count.toByte())
        else -> byteArrayOf(0x82.toByte(), (count shr 8).toByte(), count.toByte())
    }

    /** The AlgorithmIdentifier of an RSA key: rsaEncryption with NULL parameters. */
    val rsaEncryption: ByteArray =
        element(0x30, element(0x06, RSA_ENCRYPTION_OID_FOR_TESTS) + byteArrayOf(0x05, 0x00))

    /** SEQUENCE { INTEGER n, INTEGER e } with the INTEGERs' contents as given. */
    fun rsaPublicKey(n: ByteArray, e: ByteArray): ByteArray = element(0x30, element(0x02, n) + element(0x02, e))

    fun spki(algorithm: ByteArray = rsaEncryption, unusedBits: Int = 0, key: ByteArray): ByteArray =
        element(0x30, algorithm + element(0x03, byteArrayOf(unusedBits.toByte()) + key))
}

/** rsaEncryption, 1.2.840.113549.1.1.1, written out apart from the code under test. */
val RSA_ENCRYPTION_OID_FOR_TESTS: ByteArray =
    byteArrayOf(0x2A, 0x86.toByte(), 0x48, 0x86.toByte(), 0xF7.toByte(), 0x0D, 0x01, 0x01, 0x01)

fun ByteArray.hex(): String = joinToString("") { "%02x".format(it.toInt() and 0xFF) }

fun hexBytes(hex: String): ByteArray {
    require(hex.length % 2 == 0) { "odd hex" }
    return ByteArray(hex.length / 2) { i -> hex.substring(2 * i, 2 * i + 2).toInt(16).toByte() }
}
