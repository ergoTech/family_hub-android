package familyhub.hubkit.android

import android.content.Context
import android.security.keystore.KeyGenParameterSpec
import android.security.keystore.KeyPermanentlyInvalidatedException
import android.security.keystore.KeyProperties
import familyhub.hubkit.client.FileSessionStore
import familyhub.hubkit.client.SessionCipher
import familyhub.hubkit.client.UnreadableSessionException
import java.io.File
import java.security.KeyStore
import javax.crypto.AEADBadTagException
import javax.crypto.Cipher
import javax.crypto.KeyGenerator
import javax.crypto.SecretKey
import javax.crypto.spec.GCMParameterSpec

/**
 * The app's session store on the device: one file per (hub origin, person id) in `noBackupFilesDir`, sealed with
 * AES-256-GCM by a key in the Android Keystore that works only while the device is unlocked (PLAN 6.5; the
 * counterpart of `KeychainSessionStore` with `kSecAttrAccessibleWhenUnlockedThisDeviceOnly` on iOS).
 */
object KeystoreSessionStore {
    /** The folder in `noBackupFilesDir`. */
    const val DIRECTORY = "sessions"

    /** The Keystore alias of the sessions' key. */
    const val KEY_ALIAS = "fh.session.v1"

    private val stores = HashMap<String, FileSessionStore>()

    /**
     * The store of [context]'s app for [directory]: one per process, so every user of the folder shares its lock.
     *
     * @param directory and [alias] are other only for the debug build's check, which must not touch the real sessions.
     */
    fun of(context: Context, directory: String = DIRECTORY, alias: String = KEY_ALIAS): FileSessionStore {
        val dir = File(context.noBackupFilesDir, directory)
        return synchronized(stores) {
            stores.getOrPut(dir.absolutePath) { FileSessionStore(dir, KeystoreSessionCipher(alias)) }
        }
    }
}

/**
 * AES-256-GCM with a key in the Android Keystore under [alias], made on first use: encryption and decryption only, GCM
 * without padding, a 128-bit tag, a nonce the Keystore draws for every encryption (randomized encryption is required,
 * so the app cannot pass one of its own), and usable only while the device is unlocked
 * (`setUnlockedDeviceRequired(true)`). The key never leaves the Keystore; no user authentication is asked for each use.
 *
 * A key the Keystore no longer has, one it invalidated, and a tag that does not match make [open] throw
 * [UnreadableSessionException]: the file is deleted and the person signs in again. An invalidated key is also deleted,
 * so the next [seal] makes a new one. Any other failure, the device being locked among them, is thrown as it is.
 */
class KeystoreSessionCipher(private val alias: String) : SessionCipher {
    override fun seal(plaintext: ByteArray, aad: ByteArray): SessionCipher.Sealed = synchronized(LOCK) {
        val cipher = Cipher.getInstance(TRANSFORMATION)
        try {
            cipher.init(Cipher.ENCRYPT_MODE, key() ?: create())
        } catch (_: KeyPermanentlyInvalidatedException) {
            keyStore().deleteEntry(alias)
            cipher.init(Cipher.ENCRYPT_MODE, create())
        }
        // The Keystore draws the nonce on init.
        val nonce = cipher.iv
        check(nonce != null && nonce.size == NONCE_BYTES) { "the Keystore drew no $NONCE_BYTES-byte nonce" }
        cipher.updateAAD(aad)
        SessionCipher.Sealed(nonce, cipher.doFinal(plaintext))
    }

    override fun open(sealed: SessionCipher.Sealed, aad: ByteArray): ByteArray = synchronized(LOCK) {
        val key = key() ?: throw UnreadableSessionException("the Keystore has no session key")
        val cipher = Cipher.getInstance(TRANSFORMATION)
        try {
            cipher.init(Cipher.DECRYPT_MODE, key, GCMParameterSpec(TAG_BITS, sealed.nonce))
        } catch (e: KeyPermanentlyInvalidatedException) {
            keyStore().deleteEntry(alias)
            throw UnreadableSessionException("the session key was invalidated", e)
        }
        cipher.updateAAD(aad)
        try {
            cipher.doFinal(sealed.ciphertext)
        } catch (e: AEADBadTagException) {
            throw UnreadableSessionException("the tag does not match", e)
        }
    }

    /** Deletes the key: every file it sealed becomes unreadable. For the debug build's check. */
    fun deleteKey() = synchronized(LOCK) { keyStore().deleteEntry(alias) }

    private fun key(): SecretKey? = keyStore().getKey(alias, null) as SecretKey?

    private fun create(): SecretKey {
        val spec = KeyGenParameterSpec.Builder(alias, KeyProperties.PURPOSE_ENCRYPT or KeyProperties.PURPOSE_DECRYPT)
            .setKeySize(KEY_BITS)
            .setBlockModes(KeyProperties.BLOCK_MODE_GCM)
            .setEncryptionPaddings(KeyProperties.ENCRYPTION_PADDING_NONE)
            .setRandomizedEncryptionRequired(true)
            .setUnlockedDeviceRequired(true)
            .build()
        return KeyGenerator.getInstance(KeyProperties.KEY_ALGORITHM_AES, KEYSTORE).run {
            init(spec)
            generateKey()
        }
    }

    private fun keyStore(): KeyStore = KeyStore.getInstance(KEYSTORE).apply { load(null) }

    private companion object {
        const val KEYSTORE = "AndroidKeyStore"
        const val TRANSFORMATION = "AES/GCM/NoPadding"
        const val KEY_BITS = 256
        const val TAG_BITS = 128
        const val NONCE_BYTES = 12

        /** One lock for every alias: a key is made once, and never twice at the same moment. */
        val LOCK = Any()
    }
}
