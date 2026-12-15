package familyhub.hubkit.confirm

import familyhub.hubkit.auth.WebAuthnWire
import familyhub.hubkit.sealed.hex
import familyhub.hubkit.sealed.hexBytes
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Test
import java.math.BigInteger
import java.security.KeyPair
import java.security.KeyPairGenerator
import java.security.Signature
import java.security.interfaces.ECPublicKey
import java.security.spec.ECFieldFp
import java.security.spec.ECGenParameterSpec

/** Expects [error] from [block]. */
internal fun assertRefused(error: ConfirmError, message: String = "", block: () -> Unit) {
    assertEquals(message, error, assertThrows(message, ConfirmException::class.java) { block() }.error)
}

internal fun newKeyPair(curve: String = "secp256r1"): KeyPair =
    KeyPairGenerator.getInstance("EC").apply { initialize(ECGenParameterSpec(curve)) }.generateKeyPair()

internal fun KeyPair.x963(): ByteArray = ConfirmFormat.x963(public as ECPublicKey)

/** The platform's signature, in DER. */
internal fun KeyPair.signDer(message: ByteArray): ByteArray = Signature.getInstance("SHA256withECDSA").run {
    initSign(private)
    update(message)
    sign()
}

// The edges of the formats that Go's vector (:vectors, ConfirmVectorTest) does not reach.
class ConfirmFormatTest {
    private val order = WebAuthnWire.p256.order
    private val prime = (WebAuthnWire.p256.curve.field as ECFieldFp).p
    private val message = "message".encodeToByteArray()

    private fun fixed(value: BigInteger): ByteArray = hexBytes(value.toString(16).padStart(64, '0'))

    // DER and r || s

    @Test
    fun derIntegersBecome32BytesAndBack() {
        val half = BigInteger.ONE.shiftLeft(255) // the top bit set: DER writes a zero byte before it
        for ((r, s, der) in listOf(
            Triple(BigInteger.ONE, BigInteger.valueOf(0x7F), "300602010102017f"),
            Triple(BigInteger.valueOf(0x80), BigInteger.valueOf(0x0100), "3008" + "02020080" + "02020100"),
            Triple(
                half, half.shiftRight(1),
                "3045" + "022100" + fixed(half).hex() + "0220" + fixed(half.shiftRight(1)).hex(),
            ),
            // 31 bytes with the top bit set: a zero byte in DER, another in r || s.
            Triple(
                half.shiftRight(8), BigInteger.ONE,
                "3025" + "022000" + fixed(half.shiftRight(8)).hex().drop(2) + "020101",
            ),
            Triple(
                order - BigInteger.ONE, BigInteger.ONE,
                "3026" + "022100" + fixed(order - BigInteger.ONE).hex() + "020101",
            ),
        )) {
            val raw = fixed(r) + fixed(s)
            assertEquals(raw.hex(), ConfirmFormat.signatureFromDer(hexBytes(der)).hex())
            assertEquals(der, ConfirmFormat.signatureToDer(raw).hex())
        }
    }

    @Test
    fun whatIsNotTheDerOfASignatureIsRefused() {
        for ((name, der) in mapOf(
            "empty" to "",
            "not a sequence" to "310602010102017f",
            "cut" to "3006020101020100".dropLast(2),
            "bytes after the sequence" to "300602010102010100",
            "bytes after s" to "30080201010201010500",
            "r alone" to "3003020101",
            "r is zero" to "3006020100020101",
            "s is zero" to "3006020101020100",
            "r is negative" to "3006020180020101",
            "an empty INTEGER" to "30050200020101",
            "an INTEGER with a needless zero byte" to "300702020001020101",
            "a needless zero byte before 32 bytes" to "3026022100" + "7f".repeat(32) + "020101",
            "r is n" to "3026022100" + order.toString(16) + "020101",
            "r of 33 bytes" to "3026022101" + "00".repeat(32) + "020101",
            "a length in the long form" to "308106020101020101",
        )) {
            assertRefused(ConfirmError.SIGNATURE, name) { ConfirmFormat.signatureFromDer(hexBytes(der)) }
        }
    }

    @Test
    fun aRawSignatureOutOfRangeIsRefused() {
        val one = fixed(BigInteger.ONE)
        val key = newKeyPair().x963()
        for ((name, raw) in mapOf(
            "r is zero" to ByteArray(32) + one,
            "s is zero" to one + ByteArray(32),
            "zeros" to ByteArray(64),
            "r is n" to fixed(order) + one,
            "s is n" to one + fixed(order),
            "63 bytes" to ByteArray(63) { 1 },
            "65 bytes" to ByteArray(65) { 1 },
        )) {
            assertRefused(ConfirmError.SIGNATURE, name) { ConfirmFormat.signatureToDer(raw) }
            assertRefused(ConfirmError.SIGNATURE, name) { ConfirmFormat.verify(key, message, raw) }
        }
    }

    @Test
    fun thePlatformsSignaturesVerifyForTheirKeyAndMessageOnly() {
        val pair = newKeyPair()
        // Enough signatures for r or s to be shorter than 32 bytes now and then: random, so only a help.
        repeat(200) {
            val raw = ConfirmFormat.signatureFromDer(pair.signDer(message))
            assertEquals(ConfirmFormat.SIGNATURE_LENGTH, raw.size)
            ConfirmFormat.verify(pair.x963(), message, raw)
        }
        val raw = ConfirmFormat.signatureFromDer(pair.signDer(message))
        assertRefused(ConfirmError.SIGNATURE) { ConfirmFormat.verify(pair.x963(), message + 0, raw) }
        assertRefused(ConfirmError.SIGNATURE) { ConfirmFormat.verify(newKeyPair().x963(), message, raw) }
        assertRefused(ConfirmError.KEY) { ConfirmFormat.verify(pair.x963().copyOf(64), message, raw) }
    }

    // Keys

    @Test
    fun aKeyIsAnUncompressedPointOnP256Only() {
        val raw = newKeyPair().x963()
        val text = ConfirmFormat.encode(raw)
        assertArrayEquals(raw, ConfirmFormat.decodeKey(text))
        assertArrayEquals(raw, ConfirmFormat.x963(ConfirmFormat.publicKey(raw)))

        val offCurve = raw.copyOf().also { it[64] = (it[64].toInt() xor 1).toByte() }
        for ((name, bad) in mapOf(
            "empty" to "",
            "padded" to "$text=",
            "a line break" to "$text\n",
            "a compressed point" to ConfirmFormat.encode(byteArrayOf(0x02) + raw.copyOfRange(1, 33)),
            "a hybrid point" to ConfirmFormat.encode(byteArrayOf(0x06) + raw.copyOfRange(1, 65)),
            "off the curve" to ConfirmFormat.encode(offCurve),
            "the point (0, 0)" to ConfirmFormat.encode(byteArrayOf(0x04) + ByteArray(64)),
            "short" to ConfirmFormat.encode(raw.copyOf(64)),
            "long" to ConfirmFormat.encode(raw + 0),
        )) {
            assertRefused(ConfirmError.KEY, name) { ConfirmFormat.decodeKey(bad) }
        }
    }

    @Test
    fun aCoordinateIsBelowThePrime() {
        // (0, sqrt(b)) is on the curve; p is 3 mod 4, so the root is b^((p+1)/4). x = p is the same point modulo p.
        val b = WebAuthnWire.p256.curve.b
        val y = b.modPow((prime + BigInteger.ONE).shiftRight(2), prime)
        ConfirmFormat.publicKey(byteArrayOf(0x04) + ByteArray(32) + fixed(y))
        assertRefused(ConfirmError.KEY) { ConfirmFormat.publicKey(byteArrayOf(0x04) + fixed(prime) + fixed(y)) }
    }

    @Test
    fun aKeyOfAnotherCurveIsRefused() {
        assertRefused(ConfirmError.KEY) { newKeyPair("secp384r1").x963() }
    }

    // Encodings

    @Test
    fun base64UrlIsStrict() {
        assertArrayEquals(byteArrayOf(-1), ConfirmFormat.decode("_w"))
        for (bad in listOf("_x", "_w==", "/w", "_w\n", "_", "\u00e9w")) assertNull(bad, ConfirmFormat.decode(bad))
    }

    @Test
    fun theTupleIsUnambiguous() {
        assertEquals("", ConfirmFormat.tuple(emptyList()).hex())
        assertEquals("00000000", ConfirmFormat.tuple(listOf("")).hex())
        assertFalse(ConfirmFormat.tuple(listOf("ab", "c")).contentEquals(ConfirmFormat.tuple(listOf("a", "bc"))))
        assertFalse(ConfirmFormat.tuple(listOf("a", "")).contentEquals(ConfirmFormat.tuple(listOf("a"))))
        // The length is four bytes, big endian.
        assertEquals("00010203", ConfirmFormat.tuple(ByteArray(0x010203)).copyOf(4).hex())
    }

    @Test
    fun aLoneSurrogateIsNotSigned() {
        val lone = Char(0xD83D).toString()
        assertRefused(ConfirmError.FORMAT) { ConfirmFormat.tuple(listOf(lone)) }
        assertRefused(ConfirmError.FORMAT) { ConfirmFormat.sortedEntries(mapOf(lone to "")) }
    }

    @Test
    fun entriesSortByTheirKeysUtf8() {
        val high = Char(0xFF5E).toString() // EF BD 9E
        val astral = String(Character.toChars(0x1F511)) // F0 9F 94 91; its first UTF-16 unit is D83D, below FF5E
        assertTrue("Kotlin orders them the other way", astral < high)
        val map = linkedMapOf(astral to "5", high to "4", "b" to "3", "ab" to "2", "a" to "1", "" to "0")
        assertEquals(listOf("0", "1", "2", "3", "4", "5"), ConfirmFormat.sortedEntries(map).map { it.value })
    }
}
