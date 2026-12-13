package familyhub.hubkit.android

import android.app.KeyguardManager
import android.content.Context
import android.content.pm.PackageManager
import android.security.keystore.KeyGenParameterSpec
import android.security.keystore.KeyPermanentlyInvalidatedException
import android.security.keystore.KeyProperties
import android.security.keystore.StrongBoxUnavailableException
import familyhub.hubkit.auth.AppKey
import familyhub.hubkit.auth.AppKeyStore
import familyhub.hubkit.auth.NewAppKey
import familyhub.hubkit.auth.PasskeyError
import familyhub.hubkit.auth.PasskeyException
import familyhub.hubkit.auth.WebAuthnWire
import java.io.File
import java.io.IOException
import java.security.GeneralSecurityException
import java.security.KeyPairGenerator
import java.security.KeyStore
import java.security.PrivateKey
import java.security.Signature
import java.security.UnrecoverableKeyException
import java.security.interfaces.ECPublicKey
import java.security.spec.ECGenParameterSpec
import java.util.UUID

/**
 * The app authenticator's keys on this device (PLAN 6.5; the counterpart of iOS's `KeychainAppKeyStore`,
 * `fh:ios/HubKit/Sources/HubKit/Auth/KeychainAppKeyStore.swift`, family-hub v1.11.0).
 *
 * - The private key: P-256 in the Android Keystore, signing only (`PURPOSE_SIGN`, `DIGEST_SHA256`), in StrongBox when
 *   the device has one and in the TEE otherwise. It signs only after the device owner authenticated for that very
 *   signature: `setUserAuthenticationParameters(0, AUTH_BIOMETRIC_STRONG or AUTH_DEVICE_CREDENTIAL)`, so through
 *   `BiometricPrompt` with a `CryptoObject` ([BiometricUserVerifier]). A new fingerprint does not invalidate it
 *   (`setInvalidatedByBiometricEnrollment(false)`): iOS's key asks for Face ID or the passcode, not for one enrolled
 *   set. The key never leaves the device and does not sync: one phone, one key (PLAN 5, D6).
 * - The record: [AppKeyRecord], one file per key in `noBackupFilesDir`/[directory], named by the credential id.
 *
 * Removing the secure screen lock makes the Keystore invalidate or delete such keys. Their records stay, so the hub is
 * still listed, and [isLost] tells it apart: the app says the key is lost instead of failing on a prompt.
 *
 * Every call reads the Keystore on the calling thread; nothing here prompts.
 *
 * @param directory and [aliasPrefix] differ only in the tests on a device, which must not touch the real keys.
 */
class KeystoreAppKeyStore(
    context: Context,
    directory: String = DIRECTORY,
    private val aliasPrefix: String = ALIAS_PREFIX,
) : AppKeyStore {
    private val context = context.applicationContext
    private val dir = File(this.context.noBackupFilesDir, directory)

    override fun keys(rpId: String): List<AppKey> = allKeys().filter { it.rpId == rpId }

    override fun allKeys(): List<AppKey> = synchronized(LOCK) { records().map { it.key } }

    override fun create(record: (credentialId: ByteArray) -> AppKey): NewAppKey = synchronized(LOCK) {
        val keyguard = context.getSystemService(KeyguardManager::class.java)
        fun secure() = keyguard?.isDeviceSecure == true
        if (!secure()) throw PasskeyException(PasskeyError.USER_VERIFICATION_UNAVAILABLE)
        sweepOrphans()
        val alias = aliasPrefix + UUID.randomUUID()
        val publicKey = try {
            try {
                generate(alias, strongBox = hasStrongBox())
            } catch (_: StrongBoxUnavailableException) {
                generate(alias, strongBox = false)
            }
        } catch (e: PasskeyException) {
            throw e
        } catch (e: Exception) {
            deleteAlias(alias)
            // The Keystore refuses a key that needs the owner when there is no secure screen lock; the check above
            // can race with the person removing it.
            throw PasskeyException(
                if (secure()) PasskeyError.KEY_STORE else PasskeyError.USER_VERIFICATION_UNAVAILABLE,
                e,
            )
        }
        try {
            val credentialId = WebAuthnWire.credentialId(publicKey)
            val key = record(credentialId)
            if (!key.hasCredentialId(credentialId)) throw PasskeyException(PasskeyError.KEY_STORE)
            if (file(key).exists()) throw PasskeyException(PasskeyError.KEY_STORE)
            write(key, alias)
            NewAppKey(key, publicKey)
        } catch (e: Throwable) {
            deleteAlias(alias)
            throw e
        }
    }

    override fun update(key: AppKey) = synchronized(LOCK) {
        val kept = read(key) ?: throw PasskeyException(PasskeyError.UNKNOWN_KEY)
        write(key, kept.alias)
    }

    override fun publicKey(key: AppKey): ECPublicKey = synchronized(LOCK) {
        val alias = aliasOf(key)
        val certificate = try {
            keyStore().getCertificate(alias)
        } catch (e: Exception) {
            throw keyStoreFailure(e)
        }
        certificate?.publicKey as? ECPublicKey ?: throw PasskeyException(PasskeyError.KEY_LOST)
    }

    override fun signature(key: AppKey): Signature = synchronized(LOCK) {
        val alias = aliasOf(key)
        try {
            val privateKey = keyStore().getKey(alias, null) as? PrivateKey
                ?: throw PasskeyException(PasskeyError.KEY_LOST)
            Signature.getInstance(SIGNATURE).apply { initSign(privateKey) }
        } catch (e: PasskeyException) {
            throw e
        } catch (e: Exception) {
            if (isLostFailure(e)) throw PasskeyException(PasskeyError.KEY_LOST, e)
            throw keyStoreFailure(e)
        }
    }

    /**
     * Loads the private key and nothing more: `initSign` would begin a Keystore operation that nothing finishes. A lost
     * key does not load (checked on emulators): Android 11 throws `UnrecoverableKeyException`, Android 16 has deleted
     * the entry.
     */
    override fun isLost(key: AppKey): Boolean = synchronized(LOCK) {
        val alias = try {
            aliasOf(key)
        } catch (_: PasskeyException) {
            return@synchronized false
        }
        try {
            keyStore().getKey(alias, null) !is PrivateKey
        } catch (e: Exception) {
            isLostFailure(e)
        }
    }

    override fun delete(key: AppKey) = synchronized(LOCK) {
        val kept = read(key) ?: return@synchronized
        if (!file(key).delete() && file(key).exists()) throw PasskeyException(PasskeyError.KEY_STORE)
        deleteAlias(kept.alias)
    }

    // The Keystore

    private fun generate(alias: String, strongBox: Boolean): ECPublicKey {
        val spec = KeyGenParameterSpec.Builder(alias, KeyProperties.PURPOSE_SIGN)
            .setAlgorithmParameterSpec(ECGenParameterSpec("secp256r1"))
            .setDigests(KeyProperties.DIGEST_SHA256)
            .setUserAuthenticationRequired(true)
            .setUserAuthenticationParameters(0, KeyProperties.AUTH_BIOMETRIC_STRONG or KeyProperties.AUTH_DEVICE_CREDENTIAL)
            .setInvalidatedByBiometricEnrollment(false)
            .setIsStrongBoxBacked(strongBox)
            .build()
        val pair = KeyPairGenerator.getInstance(KeyProperties.KEY_ALGORITHM_EC, KEYSTORE).run {
            initialize(spec)
            generateKeyPair()
        }
        return pair.public as? ECPublicKey ?: run {
            deleteAlias(alias)
            throw PasskeyException(PasskeyError.KEY_STORE)
        }
    }

    private fun hasStrongBox(): Boolean =
        context.packageManager.hasSystemFeature(PackageManager.FEATURE_STRONGBOX_KEYSTORE)

    private fun keyStore(): KeyStore = KeyStore.getInstance(KEYSTORE).apply { load(null) }

    private fun deleteAlias(alias: String) {
        try {
            keyStore().deleteEntry(alias)
        } catch (_: GeneralSecurityException) {
            // Left behind: the next create sweeps it.
        } catch (_: IOException) {
        }
    }

    /**
     * Deletes the Keystore entries of this store that no record names: a create the process did not finish. Runs
     * under [LOCK] before a create, so never under a create in flight.
     */
    private fun sweepOrphans() {
        // Only when every record file reads: an alias whose record cannot be read now (a failed read, a record of
        // another version) may still be a working key.
        val files = recordFiles()
        val named = records()
        if (named.size != files.size) return
        val store = try {
            keyStore()
        } catch (_: Exception) {
            return
        }
        for (alias in store.aliases().toList()) {
            if (alias.startsWith(aliasPrefix) && named.none { it.alias == alias }) deleteAlias(alias)
        }
    }

    private fun keyStoreFailure(e: Exception) = PasskeyException(PasskeyError.KEY_STORE, e)

    /**
     * Whether a failure to load or use a key means the key is lost. `KeyPermanentlyInvalidatedException` always does.
     * So does `UnrecoverableKeyException` on an unlocked device: that is how Android 11 reports it (no screen lock:
     * "Keystore not initialized"; a new one: "User changed or deleted their auth credentials", checked on an API 30
     * emulator). While the device is locked it may be the Keystore that is locked, so it stays [PasskeyError.KEY_STORE].
     */
    private fun isLostFailure(e: Throwable): Boolean {
        val chain = generateSequence(e) { it.cause }.take(8).toList()
        if (chain.any { it is KeyPermanentlyInvalidatedException }) return true
        if (chain.none { it is UnrecoverableKeyException }) return false
        val keyguard = context.getSystemService(KeyguardManager::class.java) ?: return false
        return !keyguard.isDeviceLocked
    }

    // The records

    private fun file(key: AppKey) = File(dir, WebAuthnWire.base64Url(key.credentialId) + SUFFIX)

    private fun aliasOf(key: AppKey): String = (read(key) ?: throw PasskeyException(PasskeyError.UNKNOWN_KEY)).alias

    private fun read(key: AppKey): AppKeyRecord.Read? {
        val file = file(key)
        val bytes = try {
            file.readBytes()
        } catch (_: IOException) {
            return null
        }
        return AppKeyRecord.decode(bytes, file.name.removeSuffix(SUFFIX))
    }

    /** Every readable record; a damaged one is skipped, not fatal (iOS's `allKeys`). */
    private fun records(): List<AppKeyRecord.Read> = recordFiles()
        .mapNotNull { file ->
            val bytes = try {
                file.readBytes()
            } catch (_: IOException) {
                return@mapNotNull null
            }
            AppKeyRecord.decode(bytes, file.name.removeSuffix(SUFFIX))
        }

    private fun recordFiles(): List<File> =
        dir.listFiles().orEmpty().filter { it.isFile && it.name.endsWith(SUFFIX) }

    /** Writes a record whole or not at all: a temporary file, then a rename over the old one. */
    private fun write(key: AppKey, alias: String) {
        try {
            if (!dir.isDirectory && !dir.mkdirs()) throw IOException("cannot make $dir")
            val target = file(key)
            val temporary = File(dir, target.name + ".tmp")
            temporary.outputStream().use { out ->
                out.write(AppKeyRecord.encode(key, alias))
                out.fd.sync()
            }
            if (!temporary.renameTo(target)) {
                temporary.delete()
                throw IOException("cannot rename to $target")
            }
        } catch (e: IOException) {
            throw PasskeyException(PasskeyError.KEY_STORE, e)
        }
    }

    companion object {
        /** The folder in `noBackupFilesDir`. */
        const val DIRECTORY = "app-keys"

        /** The prefix of the Keystore aliases; a random UUID follows. */
        const val ALIAS_PREFIX = "fh.appkey.v1."

        private const val SUFFIX = ".json"
        private const val KEYSTORE = "AndroidKeyStore"
        private const val SIGNATURE = "SHA256withECDSA"

        /** One lock for every store: a record and its Keystore entry change together. */
        private val LOCK = Any()
    }
}
