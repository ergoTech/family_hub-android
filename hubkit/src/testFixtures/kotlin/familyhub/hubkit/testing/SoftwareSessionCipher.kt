package familyhub.hubkit.testing

import familyhub.hubkit.client.SessionCipher
import familyhub.hubkit.client.UnreadableSessionException
import java.security.SecureRandom
import javax.crypto.AEADBadTagException
import javax.crypto.Cipher
import javax.crypto.KeyGenerator
import javax.crypto.SecretKey
import javax.crypto.spec.GCMParameterSpec

/**
 * AES-256-GCM with a key in memory: the [SessionCipher] of the tests, in place of the Android Keystore's. The same
 * algorithm and nonce size as `KeystoreSessionCipher`; the key is software and dies with the object.
 */
class SoftwareSessionCipher : SessionCipher {
    /** The key; null when it is gone (a key the Keystore no longer has, or one it invalidated). */
    @Volatile
    var key: SecretKey? = newKey()

    /** A new key in place of the old one: what the old one sealed no longer opens. */
    fun rotate() {
        key = newKey()
    }

    override fun seal(plaintext: ByteArray, aad: ByteArray): SessionCipher.Sealed {
        val k = key ?: newKey().also { key = it }
        val nonce = ByteArray(NONCE_BYTES).also(random::nextBytes)
        val cipher = Cipher.getInstance(TRANSFORMATION)
        cipher.init(Cipher.ENCRYPT_MODE, k, GCMParameterSpec(TAG_BITS, nonce))
        cipher.updateAAD(aad)
        return SessionCipher.Sealed(nonce, cipher.doFinal(plaintext))
    }

    override fun open(sealed: SessionCipher.Sealed, aad: ByteArray): ByteArray {
        val k = key ?: throw UnreadableSessionException("the key is gone")
        val cipher = Cipher.getInstance(TRANSFORMATION)
        cipher.init(Cipher.DECRYPT_MODE, k, GCMParameterSpec(TAG_BITS, sealed.nonce))
        cipher.updateAAD(aad)
        return try {
            cipher.doFinal(sealed.ciphertext)
        } catch (e: AEADBadTagException) {
            throw UnreadableSessionException("the tag does not match", e)
        }
    }

    private companion object {
        const val TRANSFORMATION = "AES/GCM/NoPadding"
        const val NONCE_BYTES = 12
        const val TAG_BITS = 128
        val random = SecureRandom()

        fun newKey(): SecretKey = KeyGenerator.getInstance("AES").apply { init(256) }.generateKey()
    }
}
