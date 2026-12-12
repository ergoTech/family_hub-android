package familyhub.hubkit.android

import android.app.KeyguardManager
import android.content.Context
import android.os.Build
import android.security.keystore.KeyGenParameterSpec
import android.security.keystore.KeyPermanentlyInvalidatedException
import android.security.keystore.KeyProperties
import familyhub.hubkit.client.BrokenKeyException
import familyhub.hubkit.client.FileSessionStore
import familyhub.hubkit.client.RecoveringSessionCipher
import familyhub.hubkit.client.SessionCipher
import familyhub.hubkit.client.TransientKeyException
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
     * The store of [context]'s app for [directory]: one per process, so every user of the folder shares its lock. A
     * key that fails while the device is unlocked is made again ([RecoveringSessionCipher]); without a
     * `KeyguardManager` the device counts as locked, so nothing is ever deleted on a guess.
     *
     * @param directory and [alias] are other only for the debug build's check, which must not touch the real sessions.
     */
    fun of(context: Context, directory: String = DIRECTORY, alias: String = KEY_ALIAS): FileSessionStore {
        val dir = File(context.noBackupFilesDir, directory)
        val keyguard = context.applicationContext.getSystemService(KeyguardManager::class.java)
        return synchronized(stores) {
            stores.getOrPut(dir.absolutePath) {
                val cipher = RecoveringSessionCipher(KeystoreSessionKey(alias)) { keyguard?.isDeviceLocked ?: true }
                FileSessionStore(dir, cipher)
            }
        }
    }
}

/**
 * AES-256-GCM with a key in the Android Keystore under [alias], made on first use: encryption and decryption only, GCM
 * without padding, a 128-bit tag, a nonce the Keystore draws for every encryption (randomized encryption is required,
 * so the app cannot pass one of its own). The key never leaves the Keystore; no user authentication is asked for each
 * use.
 *
 * Usable only while the device is unlocked (`setUnlockedDeviceRequired(true)`) on Android 11 and on Android 15 and
 * later. Not on Android 12 to 14 ([requiresUnlockedDevice]): there the Keystore's "unlocked" is not the lock screen's
 * (no key without a secure lock screen, keys deleted when it is removed, a face unlock that does not let the key in,
 * as `KeyGenParameterSpec.Builder.setUnlockedDeviceRequired` warns), so a key failure while the device shows unlocked
 * would not mean a broken key, and [RecoveringSessionCipher] would delete every session.
 *
 * No key and a tag that does not match throw [UnreadableSessionException]; an invalidated key
 * (`KeyPermanentlyInvalidatedException`) throws [BrokenKeyException]; a failure the Keystore calls transient (Android
 * 13 and later) throws [TransientKeyException]; any other failure, the device being locked among them, is thrown as it
 * is, for [RecoveringSessionCipher] to judge.
 *
 * @param unlockedDeviceRequired whether a new key needs an unlocked device; a key keeps what it was made with.
 */
class KeystoreSessionKey(
    private val alias: String,
    private val unlockedDeviceRequired: Boolean = requiresUnlockedDevice(Build.VERSION.SDK_INT),
) : RecoveringSessionCipher.Key {
    override fun seal(plaintext: ByteArray, aad: ByteArray): SessionCipher.Sealed = synchronized(LOCK) {
        transient {
            val cipher = Cipher.getInstance(TRANSFORMATION)
            try {
                cipher.init(Cipher.ENCRYPT_MODE, key() ?: create())
            } catch (e: KeyPermanentlyInvalidatedException) {
                throw BrokenKeyException("the session key was invalidated", e)
            }
            // The Keystore draws the nonce on init.
            val nonce = cipher.iv
            check(nonce != null && nonce.size == NONCE_BYTES) { "the Keystore drew no $NONCE_BYTES-byte nonce" }
            cipher.updateAAD(aad)
            SessionCipher.Sealed(nonce, cipher.doFinal(plaintext))
        }
    }

    override fun open(sealed: SessionCipher.Sealed, aad: ByteArray): ByteArray = synchronized(LOCK) {
        transient {
            val key = key() ?: throw UnreadableSessionException("the Keystore has no session key")
            val cipher = Cipher.getInstance(TRANSFORMATION)
            try {
                cipher.init(Cipher.DECRYPT_MODE, key, GCMParameterSpec(TAG_BITS, sealed.nonce))
            } catch (e: KeyPermanentlyInvalidatedException) {
                throw BrokenKeyException("the session key was invalidated", e)
            }
            cipher.updateAAD(aad)
            try {
                cipher.doFinal(sealed.ciphertext)
            } catch (e: AEADBadTagException) {
                throw UnreadableSessionException("the tag does not match", e)
            }
        }
    }

    /** Runs [block]; a failure the Keystore calls transient becomes [TransientKeyException]. */
    private inline fun <T> transient(block: () -> T): T = try {
        block()
    } catch (e: UnreadableSessionException) {
        throw e
    } catch (e: BrokenKeyException) {
        throw e
    } catch (e: Exception) {
        if (isTransient(e)) throw TransientKeyException("the Keystore failed for now", e)
        throw e
    }

    /** Deletes the key: every file it sealed becomes unreadable. */
    override fun delete() = synchronized(LOCK) { keyStore().deleteEntry(alias) }

    private fun key(): SecretKey? = keyStore().getKey(alias, null) as SecretKey?

    private fun create(): SecretKey {
        val spec = KeyGenParameterSpec.Builder(alias, KeyProperties.PURPOSE_ENCRYPT or KeyProperties.PURPOSE_DECRYPT)
            .setKeySize(KEY_BITS)
            .setBlockModes(KeyProperties.BLOCK_MODE_GCM)
            .setEncryptionPaddings(KeyProperties.ENCRYPTION_PADDING_NONE)
            .setRandomizedEncryptionRequired(true)
            .setUnlockedDeviceRequired(unlockedDeviceRequired)
            .build()
        return KeyGenerator.getInstance(KeyProperties.KEY_ALGORITHM_AES, KEYSTORE).run {
            init(spec)
            generateKey()
        }
    }

    private fun keyStore(): KeyStore = KeyStore.getInstance(KEYSTORE).apply { load(null) }

    companion object {
        /**
         * Whether a session key needs an unlocked device on this Android version: on 11 and on 15 and later; not on
         * 12 to 14, whose Keystore disagrees with the lock screen about "unlocked" (`setUnlockedDeviceRequired`'s
         * warning).
         */
        fun requiresUnlockedDevice(sdk: Int): Boolean = sdk <= Build.VERSION_CODES.R || sdk >= VANILLA_ICE_CREAM

        /** Android 15. */
        private const val VANILLA_ICE_CREAM = 35

        /** Whether the Keystore said, in [e] or its causes, that its failure is transient (Android 13 and later). */
        private fun isTransient(e: Throwable): Boolean {
            if (Build.VERSION.SDK_INT < Build.VERSION_CODES.TIRAMISU) return false
            return generateSequence(e) { it.cause }.take(8)
                .any { it is android.security.KeyStoreException && it.isTransientFailure }
        }

        private const val KEYSTORE = "AndroidKeyStore"
        private const val TRANSFORMATION = "AES/GCM/NoPadding"
        private const val KEY_BITS = 256
        private const val TAG_BITS = 128
        private const val NONCE_BYTES = 12

        /** One lock for every alias: a key is made once, and never twice at the same moment. */
        private val LOCK = Any()
    }
}
