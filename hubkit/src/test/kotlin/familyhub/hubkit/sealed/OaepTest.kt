package familyhub.hubkit.sealed

import java.security.SecureRandom
import java.security.spec.MGF1ParameterSpec
import javax.crypto.BadPaddingException
import javax.crypto.Cipher
import javax.crypto.spec.OAEPParameterSpec
import javax.crypto.spec.PSource
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertThrows
import org.junit.Test

// HubKit's EME-OAEP encoding against the JDK's own RSA-OAEP (SunJCE), with the parameters given explicitly. The
// byte-for-byte comparison with Go's crypto/rsa is in :vectors (oaep-known-answers.json).
// Ported from ios/HubKit/Tests/HubKitTests/Sealed/OAEPTests.swift (family-hub v1.11.0).
@OptIn(SealedKnownAnswerApi::class)
class OaepTest {
    private val messages = listOf("", "x", "пароль ✓ 🔑", "a".repeat(318))
    private val label = "fh-sealed/v1|notes|acc_1|per_1|password|fresh".toByteArray()

    private fun seed() = ByteArray(32).also { SecureRandom().nextBytes(it) }

    private fun decrypt(ciphertext: ByteArray, parameters: OAEPParameterSpec): ByteArray {
        val cipher = Cipher.getInstance("RSA/ECB/OAEPPadding")
        cipher.init(Cipher.DECRYPT_MODE, TestKeys.main.privateKey, parameters)
        return cipher.doFinal(ciphertext)
    }

    @Test
    fun theJdksOwnOaepOpensTheEncodingUnderTheLabel() {
        for (message in messages) {
            val ciphertext = Sealed.encrypt(message.toByteArray(), label, seed(), TestKeys.main.publicKey)
            assertEquals(384, ciphertext.size)
            assertArrayEquals(message, message.toByteArray(), decrypt(ciphertext, contractOaep(label)))
        }
    }

    @Test
    fun theJdksOwnOaepOpensTheEncodingUnderAnEmptyLabel() {
        for (message in messages) {
            val ciphertext = Sealed.encrypt(message.toByteArray(), byteArrayOf(), seed(), TestKeys.main.publicKey)
            val parameters = OAEPParameterSpec("SHA-256", "MGF1", MGF1ParameterSpec.SHA256, PSource.PSpecified.DEFAULT)
            assertArrayEquals(message, message.toByteArray(), decrypt(ciphertext, parameters))
        }
    }

    @Test
    fun doesNotOpenWithMgf1Sha1() {
        // What OAEPWithSHA-256AndMGF1Padding means in AndroidKeyStore: the hash SHA-256, but MGF1 with SHA-1.
        val ciphertext = Sealed.encrypt("hunter2".toByteArray(), label, seed(), TestKeys.main.publicKey)
        assertThrows(BadPaddingException::class.java) {
            decrypt(ciphertext, contractOaep(label, MGF1ParameterSpec.SHA1))
        }
    }

    @Test
    fun doesNotOpenUnderAnotherLabel() {
        val ciphertext = Sealed.encrypt("hunter2".toByteArray(), label, seed(), TestKeys.main.publicKey)
        for (other in listOf(byteArrayOf(), label + ' '.code.toByte(), label.copyOf(label.size - 1))) {
            assertThrows(BadPaddingException::class.java) { decrypt(ciphertext, contractOaep(other)) }
        }
    }

    @Test
    fun encodesTheLayoutOfRfc8017() {
        // Unmasks EM by hand: 0x00, then the seed and DB = lHash || zeros || 0x01 || M.
        val seed = ByteArray(32) { it.toByte() }
        val message = "correct horse".toByteArray()
        val em = Oaep.encode(message, label, seed, 384)
        assertEquals(384, em.size)
        assertEquals(0, em[0].toInt())
        val maskedSeed = em.copyOfRange(1, 33)
        val db = em.copyOfRange(33, 384)
        Oaep.mgf1Xor(maskedSeed, db)
        assertArrayEquals(seed, maskedSeed)
        Oaep.mgf1Xor(db, seed)
        assertArrayEquals(java.security.MessageDigest.getInstance("SHA-256").digest(label), db.copyOfRange(0, 32))
        val separator = db.size - message.size - 1
        assertArrayEquals(ByteArray(separator - 32), db.copyOfRange(32, separator))
        assertEquals(0x01, db[separator].toInt())
        assertArrayEquals(message, db.copyOfRange(separator + 1, db.size))
    }

    @Test
    fun refusesASeedThatIsNotHLenBytesAndAMessageOverTheLimit() {
        for (size in listOf(0, 31, 33)) {
            assertThrows(IllegalArgumentException::class.java) {
                Oaep.encode(byteArrayOf(), label, ByteArray(size), 384)
            }
        }
        Oaep.encode(ByteArray(318), label, ByteArray(32), 384)
        assertThrows(IllegalArgumentException::class.java) { Oaep.encode(ByteArray(319), label, ByteArray(32), 384) }
    }
}
