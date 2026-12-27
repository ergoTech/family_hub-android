package familyhub.hubkit.android

import android.app.KeyguardManager
import android.content.Context
import familyhub.hubkit.client.RecoveringSessionCipher
import familyhub.hubkit.push.FilePushEntryStore
import familyhub.hubkit.push.PushEntryStore
import java.io.File

/**
 * The device entries on the device: one file per entry in `noBackupFilesDir`, sealed with AES-256-GCM by a Keystore key
 * that works on a locked device too, since a push is opened there (PLAN 6.5; iOS's `AfterFirstUnlockThisDeviceOnly`).
 */
object KeystorePushEntryStore {
    /** The folder in `noBackupFilesDir`. */
    const val DIRECTORY = "push-devices"

    /** The Keystore alias of the entries' key. */
    const val KEY_ALIAS = "fh.push.v1"

    private var store: PushEntryStore? = null

    /** The store of [context]'s app: one per process, so every user of the files shares its lock. */
    @Synchronized
    fun of(context: Context): PushEntryStore = store ?: run {
        val keyguard = context.applicationContext.getSystemService(KeyguardManager::class.java)
        val key = KeystoreSessionKey(KEY_ALIAS, unlockedDeviceRequired = false)
        FilePushEntryStore(
            File(context.noBackupFilesDir, DIRECTORY),
            RecoveringSessionCipher(key) { keyguard?.isDeviceLocked ?: true },
        ).also { store = it }
    }
}
