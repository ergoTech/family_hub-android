package familyhub.app

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.os.Build
import android.security.keystore.KeyGenParameterSpec
import android.security.keystore.KeyInfo
import android.security.keystore.KeyProperties
import android.util.Log
import familyhub.hubkit.android.KeystoreSessionKey
import familyhub.hubkit.android.KeystoreSessionStore
import familyhub.hubkit.client.FileSessionStore
import familyhub.hubkit.client.HubOrigin
import familyhub.hubkit.client.StoredSession
import java.io.File
import java.security.KeyStore
import java.time.Instant
import javax.crypto.KeyGenerator
import javax.crypto.SecretKey
import javax.crypto.SecretKeyFactory

/**
 * Checks the Keystore session store on a device, where the JVM tests cannot reach (debug builds only). It works in
 * its own folder and under its own key alias, never on the app's sessions, with a made-up session whose token is a
 * fixed test value. The log says what happened and never prints the token.
 *
 * ```
 * adb shell am broadcast -n <applicationId>.debug/familyhub.app.SessionStoreProbe --es step write
 * adb logcat -s SessionStoreProbe
 * ```
 *
 * Steps: `write` (saves and reads back), `read` (reads, e.g. after a restart or while the device is locked),
 * `corrupt` (changes a byte of the file, then reads), `dropkey` (deletes the key, then reads), `breakkey` (puts a key
 * GCM cannot use under the alias, a key the Keystore still has but that fails, then reads), `key` (what the Keystore
 * says of the key), `clear` (deletes the file and the key).
 */
class SessionStoreProbe : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent) {
        val step = intent.getStringExtra("step") ?: "read"
        val pending = goAsync()
        Thread {
            try {
                Log.i(TAG, "$step: ${run(context.applicationContext, step)}")
            } catch (e: Exception) {
                Log.w(TAG, "$step: failed with ${e.javaClass.name}: ${e.message}")
            } finally {
                pending.finish()
            }
        }.start()
    }

    private fun run(context: Context, step: String): String {
        val store = KeystoreSessionStore.of(context, DIRECTORY, ALIAS)
        val file = store.file(ORIGIN, PERSON)
        return when (step) {
            "write" -> {
                store.save(SESSION)
                val back = store.session(ORIGIN, PERSON)
                "saved; read back equal=${back == SESSION}; file ${file.relativeTo(context.noBackupFilesDir.parentFile!!)} " +
                    "${file.length()} bytes"
            }
            "read" -> read(store, file)
            "corrupt" -> {
                val bytes = file.readBytes()
                bytes[bytes.size - 1] = (bytes[bytes.size - 1].toInt() xor 1).toByte()
                file.writeBytes(bytes)
                "last byte changed; " + read(store, file)
            }
            "dropkey" -> {
                KeystoreSessionKey(ALIAS).delete()
                "key deleted; " + read(store, file)
            }
            "breakkey" -> {
                breakKey()
                "key replaced by one GCM cannot use; " + read(store, file)
            }
            "key" -> key()
            "clear" -> {
                store.delete(ORIGIN, PERSON)
                KeystoreSessionKey(ALIAS).delete()
                "file exists=${file.exists()}; key deleted"
            }
            else -> "unknown step"
        }
    }

    /** Replaces the key by an AES-CBC one under the same alias: every GCM operation with it fails. */
    private fun breakKey() {
        KeystoreSessionKey(ALIAS).delete()
        val spec = KeyGenParameterSpec.Builder(ALIAS, KeyProperties.PURPOSE_ENCRYPT or KeyProperties.PURPOSE_DECRYPT)
            .setKeySize(256)
            .setBlockModes(KeyProperties.BLOCK_MODE_CBC)
            .setEncryptionPaddings(KeyProperties.ENCRYPTION_PADDING_PKCS7)
            .build()
        KeyGenerator.getInstance(KeyProperties.KEY_ALGORITHM_AES, "AndroidKeyStore").run {
            init(spec)
            generateKey()
        }
    }

    /** The key's properties as the Keystore reports them (`KeyInfo`). */
    private fun key(): String {
        val ks = KeyStore.getInstance("AndroidKeyStore").apply { load(null) }
        val key = ks.getKey(ALIAS, null) as SecretKey? ?: return "no key"
        val info = SecretKeyFactory.getInstance(key.algorithm, "AndroidKeyStore")
            .getKeySpec(key, KeyInfo::class.java) as KeyInfo
        val level = if (Build.VERSION.SDK_INT >= 31) "securityLevel=${info.securityLevel}" else
            @Suppress("DEPRECATION") "insideSecureHardware=${info.isInsideSecureHardware}"
        return "${key.algorithm} ${info.keySize} bits; purposes=${info.purposes}; " +
            "blockModes=${info.blockModes.toList()}; paddings=${info.encryptionPaddings.toList()}; " +
            "userAuthentication=${info.isUserAuthenticationRequired}; $level"
    }

    private fun read(store: FileSessionStore, file: File): String {
        val existed = file.exists()
        val s = store.session(ORIGIN, PERSON)
        return "file existed=$existed; session=${if (s == null) "none" else "present, equal=${s == SESSION}"}; " +
            "file exists=${file.exists()}"
    }

    private companion object {
        const val TAG = "SessionStoreProbe"
        const val DIRECTORY = "sessions-probe"
        const val ALIAS = "fh.session.probe"
        val ORIGIN = HubOrigin.parse("https://probe.example.org")!!
        const val PERSON = "per_probe"

        /** A made-up token, 43 base64url characters; the hex check of the file looks for its `PROBETOKEN` text. */
        val SESSION = StoredSession(
            origin = ORIGIN,
            personId = PERSON,
            sessionId = "ses_probe",
            token = "PROBETOKEN" + "x".repeat(33),
            expiresAt = Instant.parse("2030-01-01T00:00:00Z"),
        )
    }
}
