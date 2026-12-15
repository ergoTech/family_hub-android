package familyhub.hubkit.android

import android.app.Activity
import android.hardware.biometrics.BiometricManager
import android.hardware.biometrics.BiometricManager.Authenticators.BIOMETRIC_STRONG
import android.hardware.biometrics.BiometricManager.Authenticators.DEVICE_CREDENTIAL
import android.hardware.biometrics.BiometricPrompt
import android.os.CancellationSignal
import familyhub.hubkit.auth.PasskeyError
import familyhub.hubkit.auth.PasskeyException
import familyhub.hubkit.auth.UserVerifier
import kotlinx.coroutines.suspendCancellableCoroutine
import java.security.Signature
import kotlin.coroutines.resume
import kotlin.coroutines.resumeWithException

/**
 * The device owner's prompt: the system's `BiometricPrompt` with strong biometrics or the screen lock
 * (`BIOMETRIC_STRONG or DEVICE_CREDENTIAL`), the counterpart of iOS's `DeviceOwnerVerifier`
 * (`fh:ios/HubKit/Sources/HubKit/Auth/UserVerifier.swift:14-31`, family-hub v1.11.0; PLAN 6.5).
 *
 * - A signature goes through the prompt as a `CryptoObject`: the Keystore key of [KeystoreAppKeyStore] signs only
 *   through the object the prompt authorized.
 * - A registration's prompt has no crypto object: making a key needs no private key, and `fmt: none` signs nothing.
 *
 * The platform's prompt, not AndroidX's: from Android 11 (the app's minimum) it takes a crypto object together with
 * the screen lock, and it needs no `FragmentActivity`. It does not survive a configuration change: a rotation cancels
 * it ([PasskeyError.CANCELLED]), and the person starts again.
 *
 * Every call is a new prompt. Cancelling the coroutine cancels the prompt.
 *
 * @param host the activity to show the prompt over, or null when the app has none in front
 *   ([PasskeyError.USER_VERIFICATION_UNAVAILABLE], iOS's `notInteractive`).
 */
class BiometricUserVerifier(private val host: () -> Activity?) : UserVerifier {
    override suspend fun verifyUser(reason: String) {
        prompt(reason, crypto = null)
    }

    override suspend fun verifyUser(reason: String, signature: Signature): Signature =
        prompt(reason, BiometricPrompt.CryptoObject(signature))?.signature ?: signature

    private suspend fun prompt(reason: String, crypto: BiometricPrompt.CryptoObject?): BiometricPrompt.CryptoObject? {
        // The prompt refuses an empty title, as LocalAuthentication refuses an empty reason.
        if (reason.isEmpty()) throw PasskeyException(PasskeyError.USER_VERIFICATION_FAILED)
        val activity = host()?.takeUnless { it.isFinishing || it.isDestroyed }
            ?: throw PasskeyException(PasskeyError.USER_VERIFICATION_UNAVAILABLE)
        val manager = activity.getSystemService(BiometricManager::class.java)
        val available = manager?.canAuthenticate(AUTHENTICATORS)
        if (available != BiometricManager.BIOMETRIC_SUCCESS) {
            throw PasskeyException(PasskeyError.USER_VERIFICATION_UNAVAILABLE)
        }
        val prompt = BiometricPrompt.Builder(activity)
            .setTitle(reason)
            .setAllowedAuthenticators(AUTHENTICATORS)
            // The person just tapped the button that asked for it: a face that unlocks passively needs no second tap.
            .setConfirmationRequired(false)
            .build()
        return suspendCancellableCoroutine { continuation ->
            val cancel = CancellationSignal()
            continuation.invokeOnCancellation { cancel.cancel() }
            val callback = object : BiometricPrompt.AuthenticationCallback() {
                override fun onAuthenticationSucceeded(result: BiometricPrompt.AuthenticationResult) {
                    if (continuation.isActive) continuation.resume(result.cryptoObject)
                }

                override fun onAuthenticationError(errorCode: Int, errString: CharSequence?) {
                    if (continuation.isActive) {
                        continuation.resumeWithException(PasskeyException(passkeyError(errorCode)))
                    }
                }
                // onAuthenticationFailed: one finger that did not match; the prompt stays and the person tries again.
            }
            activity.runOnUiThread {
                if (cancel.isCanceled) return@runOnUiThread
                try {
                    if (crypto != null) {
                        prompt.authenticate(crypto, cancel, activity.mainExecutor, callback)
                    } else {
                        prompt.authenticate(cancel, activity.mainExecutor, callback)
                    }
                } catch (e: RuntimeException) {
                    // The platform refuses a crypto object it cannot use with these authenticators, among others.
                    if (continuation.isActive) {
                        continuation.resumeWithException(PasskeyException(PasskeyError.USER_VERIFICATION_FAILED, e))
                    }
                }
            }
        }
    }

    companion object {
        /** Strong biometrics or the screen lock (PIN, pattern, password). */
        const val AUTHENTICATORS: Int = BIOMETRIC_STRONG or DEVICE_CREDENTIAL

        /**
         * A prompt's error as a [PasskeyError], as iOS maps LocalAuthentication's: the person or the system cancelling
         * is [PasskeyError.CANCELLED]; nothing to verify with is [PasskeyError.USER_VERIFICATION_UNAVAILABLE]; the
         * rest, a lockout among them, is [PasskeyError.USER_VERIFICATION_FAILED].
         */
        fun passkeyError(code: Int): PasskeyError = when (code) {
            BiometricPrompt.BIOMETRIC_ERROR_USER_CANCELED,
            BiometricPrompt.BIOMETRIC_ERROR_CANCELED,
            BiometricPrompt.BIOMETRIC_ERROR_TIMEOUT,
            -> PasskeyError.CANCELLED

            BiometricPrompt.BIOMETRIC_ERROR_NO_DEVICE_CREDENTIAL,
            BiometricPrompt.BIOMETRIC_ERROR_HW_NOT_PRESENT,
            BiometricPrompt.BIOMETRIC_ERROR_HW_UNAVAILABLE,
            BiometricPrompt.BIOMETRIC_ERROR_NO_BIOMETRICS,
            BiometricPrompt.BIOMETRIC_ERROR_SECURITY_UPDATE_REQUIRED,
            -> PasskeyError.USER_VERIFICATION_UNAVAILABLE

            else -> PasskeyError.USER_VERIFICATION_FAILED
        }
    }
}
