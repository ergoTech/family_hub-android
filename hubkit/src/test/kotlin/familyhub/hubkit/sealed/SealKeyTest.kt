package familyhub.hubkit.sealed

import java.security.KeyPairGenerator
import java.security.spec.ECGenParameterSpec
import java.util.Base64
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Assert.fail
import org.junit.Test

// The checks of a published key: those of the web's importSealKey and Go's sealed.CheckKey (the algorithm, the key id,
// an SPKI of RSA 3072 with e = 65537), with the SPKI's DER read strictly. Every refused key is KEY, from importKey and
// from seal alike: the app sends nothing to it.
// Ported from ios/HubKit/Tests/HubKitTests/Sealed/SealKeyTests.swift (family-hub v1.11.0).
class SealKeyTest {
    private val to = SealTarget(module = "notes", account = "acc_1", person = "per_1", field = "password")
    private val good = TestKeys.main.sealKey

    @Test
    fun takesAnRsa3072KeyForEncryption() {
        val sealing = importKey(good)
        assertEquals("fresh", sealing.kid)
        assertEquals(3072, sealing.publicKey.modulus.bitLength())
        assertEquals(TestKeys.main.publicKey.modulus, sealing.publicKey.modulus)
    }

    @Test
    fun takesEveryKeyIdOfTheAlphabetUpTo64Characters() {
        for (kid in listOf("a", "Z", "0", "_", "-", "AZaz09_-", "k".repeat(64))) {
            val value = Sealed.seal("x", good.copy(kid = kid), to)
            assertTrue(kid, value.startsWith("sealed.v1.$kid."))
        }
    }

    @Test
    fun takesAnSpkiBrokenIntoLinesAsGoAndTheHubDo() {
        val spki = good.spki
        val lines64 = spki.chunked(64)
        val lines76 = spki.chunked(76)
        for (wrapped in listOf(lines64.joinToString("\n"), lines76.joinToString("\r\n") + "\r\n", spki + "\n")) {
            assertEquals(good.kid, importKey(good.copy(spki = wrapped)).kid)
        }
    }

    @Test
    fun refusesEveryOtherAlgorithmOrKeyId() {
        val bad = mutableListOf<Pair<String, SealKey?>>("no key" to null)
        for (alg in listOf("RSA-OAEP", "rsa-oaep-256", "RSA-OAEP-256 ", " RSA-OAEP-256", "RSA-OAEP-384", "RSA1_5", "")) {
            bad += "alg '$alg'" to good.copy(alg = alg)
        }
        val kids = listOf(
            "", "k 1", "k|d", "k.1", "k/1", "k+1", "k=", "kid\n", "\tkid", "k".repeat(65), "ключ",
            Char(0x212A) + "id", // KELVIN SIGN, canonically equivalent to K
            "k" + Char(0x0301), // k with a combining acute accent
            "k" + Char(0), // NUL
        )
        for (kid in kids) {
            bad += "kid '$kid'" to good.copy(kid = kid)
        }
        for ((why, key) in bad) {
            expectRefused(key, why)
        }
    }

    @Test
    fun refusesAnSpkiThatIsNotCanonicalStandardBase64() {
        val spki = good.spki
        // A 3072-bit SPKI of 422 bytes ends with one "=", so the character before it carries 2 unused bits, which
        // canonical base64 leaves at zero.
        assertTrue(spki.endsWith("=") && !spki.endsWith("=="))
        val alphabet = "ABCDEFGHIJKLMNOPQRSTUVWXYZabcdefghijklmnopqrstuvwxyz0123456789+/"
        val chars = spki.toCharArray()
        val last = chars.size - 2
        val index = alphabet.indexOf(chars[last])
        assertEquals(0, index and 0b11)
        chars[last] = alphabet[index or 1]
        // The URL alphabet case changes something only if the SPKI has a + or a /; make sure it does.
        val urlAlphabet = spki.replace('+', '-').replace('/', '_')
        assertTrue(urlAlphabet != spki)
        val spkis = listOf(
            "not base64" to "not base64!",
            "empty" to "",
            "without its padding" to spki.dropLast(1),
            "with more padding" to "$spki==",
            "with nonzero unused bits" to String(chars),
            "with a space" to " $spki",
            "with a tab" to "$spki\t",
            "in the URL alphabet" to urlAlphabet,
            "the base64 of text" to Base64.getEncoder().encodeToString("just text".toByteArray()),
        )
        for ((why, text) in spkis) {
            expectRefused(good.copy(spki = text), "SPKI $why")
        }
    }

    @Test
    fun refusesEveryDerButTheSpkiOfAnRsa3072KeyWithE65537() {
        val der = assertNotNullAndGet(spkiDer(good.spki))
        val n = assertNotNullAndGet(rsaModulus(der))
        val e = byteArrayOf(0x01, 0x00, 0x01)
        // The builder writes the key back byte for byte, so each case below differs from it in one thing only.
        assertArrayEquals(der, DerBuilder.spki(key = DerBuilder.rsaPublicKey(n, e)))
        assertTrue(n.size == 385 && n[0].toInt() == 0 && (n[1].toInt() and 0xFF) >= 0x80)

        val oid = DerBuilder.element(0x06, RSA_ENCRYPTION_OID_FOR_TESTS)
        val nul = byteArrayOf(0x05, 0x00)
        val algorithm = oid + nul // the contents of the AlgorithmIdentifier
        val pssOid = byteArrayOf(0x2A, 0x86.toByte(), 0x48, 0x86.toByte(), 0xF7.toByte(), 0x0D, 0x01, 0x01, 0x0A)
        val pss = DerBuilder.element(0x06, pssOid)
        val modulus = n.copyOfRange(1, n.size)
        val even = n.copyOf().also { it[it.size - 1] = (it[it.size - 1].toInt() and 0xFE).toByte() }
        val p256 = KeyPairGenerator.getInstance("EC").run {
            initialize(ECGenParameterSpec("secp256r1"))
            generateKeyPair().public.encoded
        }
        val rsa2048 = assertNotNullAndGet(spkiDer(TestKeys.rsa2048.sealKey.spki))

        fun sequence(contents: ByteArray) = DerBuilder.element(0x30, contents)
        fun integer(contents: ByteArray) = DerBuilder.element(0x02, contents)
        fun bytes(vararg values: Int) = values.map { it.toByte() }.toByteArray()

        /** The key's SPKI with the parts given instead of its own. */
        fun spki(
            algorithmIdentifier: ByteArray = DerBuilder.rsaEncryption,
            unusedBits: Int = 0,
            otherN: ByteArray = n,
            otherE: ByteArray = e,
        ) = DerBuilder.spki(algorithmIdentifier, unusedBits, DerBuilder.rsaPublicKey(otherN, otherE))

        val tail = der.copyOfRange(4, der.size) // the SPKI after its tag and 3-byte length
        val cases = listOf(
            "a byte after the SPKI" to der + byteArrayOf(0x00),
            "the SPKI cut short" to der.copyOf(der.size - 1),
            "nothing" to byteArrayOf(),
            "a length in the long form under 128" to spki(bytes(0x30, 0x81, 0x0D) + algorithm),
            "a length with a leading zero byte" to spki(bytes(0x30, 0x82, 0x00, 0x0D) + algorithm),
            "an indefinite length" to spki(bytes(0x30, 0x80) + algorithm + bytes(0x00, 0x00)),
            "a length past the end" to bytes(0x30, 0x82, 0x01, 0xA3) + tail,
            "a 3-byte length" to bytes(0x30, 0x83, 0x00, 0x01, 0xA2) + tail,
            "unused bits in the BIT STRING" to spki(unusedBits = 1),
            "an empty BIT STRING" to sequence(DerBuilder.rsaEncryption + DerBuilder.element(0x03, byteArrayOf())),
            "more after the BIT STRING" to sequence(
                DerBuilder.rsaEncryption + DerBuilder.element(0x03, byteArrayOf(0) + DerBuilder.rsaPublicKey(n, e)) + nul,
            ),
            "the RSASSA-PSS algorithm" to spki(sequence(pss + nul)),
            "no parameters" to spki(sequence(oid)),
            "parameters that are not NULL" to spki(sequence(oid + bytes(0x04, 0x00))),
            "a NULL with contents" to spki(sequence(oid + bytes(0x05, 0x01, 0x00))),
            "more after the parameters" to spki(sequence(algorithm + nul)),
            "more after the RSAPublicKey" to DerBuilder.spki(key = DerBuilder.rsaPublicKey(n, e) + nul),
            "a third INTEGER" to DerBuilder.spki(key = sequence(integer(n) + integer(e) + integer(bytes(0x01)))),
            "e before n" to DerBuilder.spki(key = sequence(integer(e) + integer(n))),
            "the RSAPublicKey alone (PKCS #1)" to DerBuilder.rsaPublicKey(n, e),
            "a negative modulus" to spki(otherN = modulus),
            "a modulus with a second leading zero" to spki(otherN = byteArrayOf(0x00) + n),
            "a modulus of 3071 bits" to spki(otherN = byteArrayOf((modulus[0].toInt() and 0x7F).toByte()) +
                modulus.copyOfRange(1, modulus.size)),
            "a modulus of 3073 bits" to spki(otherN = byteArrayOf(0x01) + modulus),
            "an even modulus" to spki(otherN = even),
            "a modulus of 2048 bits" to spki(otherN = bytes(0x00, 0xC1) + ByteArray(254) { 0x5A } + bytes(0x01)),
            "a modulus of 4096 bits" to spki(otherN = bytes(0x00, 0xC1) + ByteArray(510) { 0x5A } + bytes(0x01)),
            "e = 3" to spki(otherE = bytes(0x03)),
            "e = 65539" to spki(otherE = bytes(0x01, 0x00, 0x03)),
            "e = 1" to spki(otherE = bytes(0x01)),
            "e = 65537 with a leading zero" to spki(otherE = bytes(0x00, 0x01, 0x00, 0x01)),
            "a negative e" to spki(otherE = bytes(0xFF, 0x00, 0x01)),
            "an EC P-256 key" to p256,
            "an RSA 2048 key made by the JDK" to rsa2048,
        )
        for ((why, bytes) in cases) {
            assertNull(why, rsaModulus(bytes))
            expectRefused(good.copy(spki = Base64.getEncoder().encodeToString(bytes)), why)
        }
    }

    private fun <T : Any> assertNotNullAndGet(value: T?): T {
        assertNotNull(value)
        return value!!
    }

    /** importKey and seal both refuse [key] with KEY. */
    private fun expectRefused(key: SealKey?, why: String) {
        try {
            importKey(key)
            fail("importKey took $why")
        } catch (e: SealException) {
            assertEquals(why, SealError.KEY, e.error)
        }
        try {
            Sealed.seal("hunter2", key, to)
            fail("seal took $why")
        } catch (e: SealException) {
            assertEquals(why, SealError.KEY, e.error)
        }
    }
}
