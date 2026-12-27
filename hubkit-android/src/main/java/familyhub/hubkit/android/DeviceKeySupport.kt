package familyhub.hubkit.android

import android.app.KeyguardManager
import android.content.Context
import androidx.biometric.BiometricManager
import familyhub.hubkit.confirm.DeviceKeyError
import familyhub.hubkit.confirm.DeviceKeyring
import familyhub.hubkit.confirm.FileDeviceKeyStore
import java.io.File

/** The device keys of the app on any Android version: [KeystoreDeviceKeys] where the Keystore can hold them. */
object DeviceKeySupport {
    /** The folder of the records in `noBackupFilesDir`. */
    const val DIRECTORY = "device-keys"

    /**
     * The device keys of the app; null below Android 12, whose Keystore has no key agreement.
     *
     * @param softwareKeys only for a debug build ([KeystoreDeviceKeys]).
     * @param directory differs only in the tests on a device, which must not touch the real records.
     */
    fun keyring(
        context: Context,
        prompt: OwnerPrompt,
        softwareKeys: Boolean = false,
        directory: String = DIRECTORY,
    ): DeviceKeyring? {
        if (!AndroidSupport.supportsDeviceKeys()) return null
        return DeviceKeyring(
            FileDeviceKeyStore(File(context.applicationContext.noBackupFilesDir, directory)),
            KeystoreDeviceKeys(context, prompt, softwareKeys),
        )
    }

    /** What keeps this device from making device keys now: null when nothing does. Asks nobody. */
    fun availability(context: Context): DeviceKeyError? {
        if (!AndroidSupport.supportsDeviceKeys()) return DeviceKeyError.UNSUPPORTED
        val kind = OwnerPrompt.Kind.BIOMETRIC
        val status = BiometricManager.from(context).canAuthenticate(kind.authenticators)
        val deviceSecure = context.getSystemService(KeyguardManager::class.java)?.isDeviceSecure == true
        return OwnerPrompt.availabilityError(kind, status, deviceSecure)?.let(::error)
    }

    /** A prompt's error as a [DeviceKeyError]. */
    fun error(error: OwnerPromptError): DeviceKeyError = when (error) {
        OwnerPromptError.CANCELLED -> DeviceKeyError.CANCELLED
        OwnerPromptError.FAILED, OwnerPromptError.UNAVAILABLE -> DeviceKeyError.FAILED
        OwnerPromptError.NO_BIOMETRICS, OwnerPromptError.NO_SCREEN_LOCK -> DeviceKeyError.NOT_ENROLLED
        OwnerPromptError.NO_HARDWARE -> DeviceKeyError.UNSUPPORTED
    }
}
