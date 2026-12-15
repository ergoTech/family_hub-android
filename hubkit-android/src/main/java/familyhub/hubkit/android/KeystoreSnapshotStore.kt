package familyhub.hubkit.android

import android.app.KeyguardManager
import android.content.Context
import android.security.keystore.KeyGenParameterSpec
import android.security.keystore.KeyProperties
import familyhub.hubkit.client.RecoveringSessionCipher
import familyhub.hubkit.snapshot.SnapshotNames
import familyhub.hubkit.snapshot.SnapshotStore
import java.io.File
import java.security.KeyStore
import javax.crypto.KeyGenerator
import javax.crypto.Mac
import javax.crypto.SecretKey

/**
 * The app's snapshot store on the device (`SnapshotStore` with `SnapshotStore.defaultDirectory()` and the install's salt
 * on iOS): the files in `noBackupFilesDir`, sealed with AES-256-GCM by a Keystore key of their own
 * ([KeystoreSessionKey] under [KEY_ALIAS], with the same unlock rule as the sessions'), and named with HMAC-SHA256 under
 * a Keystore key ([KeystoreSnapshotNames]) in place of the iOS salt in the Keychain.
 */
object KeystoreSnapshotStore {
    /** The folder in `noBackupFilesDir`. */
    const val DIRECTORY = "snapshots"

    /** The Keystore alias of the files' key. */
    const val KEY_ALIAS = "fh.snapshot.v1"

    /** The Keystore alias of the names' key. */
    const val NAMES_ALIAS = "fh.snapshot.names.v1"

    private val stores = HashMap<String, SnapshotStore>()

    /**
     * The store of [context]'s app for [directory]: one per process, so every user of the folder shares its lock. A
     * files' key that fails while the device is unlocked is made again ([RecoveringSessionCipher]): the files it sealed
     * are refused and deleted on their next read.
     *
     * @param directory and the aliases are other only for the debug build's fake hubs, which must not touch the real
     *   snapshots.
     */
    fun of(
        context: Context,
        directory: String = DIRECTORY,
        keyAlias: String = KEY_ALIAS,
        namesAlias: String = NAMES_ALIAS,
    ): SnapshotStore {
        val dir = File(context.noBackupFilesDir, directory)
        val keyguard = context.applicationContext.getSystemService(KeyguardManager::class.java)
        return synchronized(stores) {
            stores.getOrPut(dir.absolutePath) {
                val cipher = RecoveringSessionCipher(KeystoreSessionKey(keyAlias)) { keyguard?.isDeviceLocked ?: true }
                SnapshotStore(dir, cipher, KeystoreSnapshotNames(namesAlias))
            }
        }
    }
}

/**
 * HMAC-SHA256 with a key in the Android Keystore under [alias], made on first use. The key never leaves the Keystore and
 * works whether the device is locked or not: a name is needed to delete a file, and says nothing without the key. Each
 * install has its own key, so the names are the install's own, as the iOS salt makes them.
 */
class KeystoreSnapshotNames(private val alias: String) : SnapshotNames {
    override fun mac(message: ByteArray): ByteArray = synchronized(LOCK) {
        Mac.getInstance(KeyProperties.KEY_ALGORITHM_HMAC_SHA256).run {
            init(key() ?: create())
            doFinal(message)
        }
    }

    private fun key(): SecretKey? = keyStore().getKey(alias, null) as SecretKey?

    private fun create(): SecretKey {
        val spec = KeyGenParameterSpec.Builder(alias, KeyProperties.PURPOSE_SIGN).build()
        return KeyGenerator.getInstance(KeyProperties.KEY_ALGORITHM_HMAC_SHA256, KEYSTORE).run {
            init(spec)
            generateKey()
        }
    }

    private fun keyStore(): KeyStore = KeyStore.getInstance(KEYSTORE).apply { load(null) }

    private companion object {
        const val KEYSTORE = "AndroidKeyStore"

        /** A key is made once, and never twice at the same moment. */
        val LOCK = Any()
    }
}
