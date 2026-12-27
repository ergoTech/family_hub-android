package familyhub.hubkit.android

import androidx.biometric.BiometricPrompt
import familyhub.hubkit.auth.PasskeyError
import familyhub.hubkit.auth.PasskeyException
import familyhub.hubkit.auth.UserVerifier
import java.security.Signature

/**
 * The device owner's prompt before a sign-in key is made or used: the system's biometric prompt with strong biometrics
 * or the screen lock, the counterpart of iOS's `DeviceOwnerVerifier`
 * (`fh:ios/HubKit/Sources/HubKit/Auth/UserVerifier.swift:14-31`, family-hub v1.11.0; PLAN 6.5).
 *
 * - A signature goes through the prompt as a `CryptoObject`: the Keystore key of [KeystoreAppKeyStore] signs only
 *   through the object the prompt authorized.
 * - A registration's prompt has no crypto object: making a key needs no private key, and `fmt: none` signs nothing.
 *
 * Every call is a new prompt. Cancelling the coroutine cancels the prompt.
 */
class BiometricUserVerifier(private val prompt: OwnerPrompt) : UserVerifier {
    override suspend fun verifyUser(reason: String) {
        ask(reason, crypto = null)
    }

    override suspend fun verifyUser(reason: String, signature: Signature): Signature =
        ask(reason, BiometricPrompt.CryptoObject(signature))?.signature ?: signature

    private suspend fun ask(reason: String, crypto: BiometricPrompt.CryptoObject?): BiometricPrompt.CryptoObject? = try {
        prompt.ask(reason, OwnerPrompt.Kind.OWNER, crypto)
    } catch (e: OwnerPromptException) {
        throw PasskeyException(passkeyError(e.error), e)
    }

    companion object {
        /**
         * A prompt's error as a [PasskeyError], as iOS maps LocalAuthentication's: the person or the system cancelling
         * is [PasskeyError.CANCELLED]; a device without a screen lock is [PasskeyError.NO_SCREEN_LOCK]; a prompt that
         * cannot run is [PasskeyError.USER_VERIFICATION_UNAVAILABLE]; the rest, a lockout among them, is
         * [PasskeyError.USER_VERIFICATION_FAILED].
         */
        fun passkeyError(error: OwnerPromptError): PasskeyError = when (error) {
            OwnerPromptError.CANCELLED -> PasskeyError.CANCELLED
            OwnerPromptError.FAILED -> PasskeyError.USER_VERIFICATION_FAILED
            OwnerPromptError.NO_SCREEN_LOCK -> PasskeyError.NO_SCREEN_LOCK
            OwnerPromptError.NO_BIOMETRICS, OwnerPromptError.NO_HARDWARE, OwnerPromptError.UNAVAILABLE ->
                PasskeyError.USER_VERIFICATION_UNAVAILABLE
        }
    }
}
