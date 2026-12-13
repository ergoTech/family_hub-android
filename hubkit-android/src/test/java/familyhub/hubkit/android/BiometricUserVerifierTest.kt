package familyhub.hubkit.android

import android.hardware.biometrics.BiometricPrompt
import familyhub.hubkit.auth.PasskeyError
import familyhub.hubkit.auth.PasskeyException
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.fail
import org.junit.Test

/** The prompt's errors as passkey errors (`localAuthenticationErrorsMapToPasskeyErrors` in the iOS tests). */
class BiometricUserVerifierTest {
    @Test
    fun promptErrorsMapToPasskeyErrors() {
        val cases = mapOf(
            BiometricPrompt.BIOMETRIC_ERROR_USER_CANCELED to PasskeyError.CANCELLED,
            BiometricPrompt.BIOMETRIC_ERROR_CANCELED to PasskeyError.CANCELLED,
            BiometricPrompt.BIOMETRIC_ERROR_TIMEOUT to PasskeyError.CANCELLED,
            BiometricPrompt.BIOMETRIC_ERROR_NO_DEVICE_CREDENTIAL to PasskeyError.USER_VERIFICATION_UNAVAILABLE,
            BiometricPrompt.BIOMETRIC_ERROR_HW_NOT_PRESENT to PasskeyError.USER_VERIFICATION_UNAVAILABLE,
            BiometricPrompt.BIOMETRIC_ERROR_NO_BIOMETRICS to PasskeyError.USER_VERIFICATION_UNAVAILABLE,
            BiometricPrompt.BIOMETRIC_ERROR_LOCKOUT to PasskeyError.USER_VERIFICATION_FAILED,
            BiometricPrompt.BIOMETRIC_ERROR_LOCKOUT_PERMANENT to PasskeyError.USER_VERIFICATION_FAILED,
            BiometricPrompt.BIOMETRIC_ERROR_UNABLE_TO_PROCESS to PasskeyError.USER_VERIFICATION_FAILED,
        )
        for ((code, expected) in cases) assertEquals("code $code", expected, BiometricUserVerifier.passkeyError(code))
    }

    @Test
    fun anEmptyReasonOrNoActivityIsRefusedBeforeAnyPrompt() = runBlocking<Unit> {
        var asked = false
        val verifier = BiometricUserVerifier { asked = true; null }
        assertRefused(PasskeyError.USER_VERIFICATION_FAILED) { verifier.verifyUser("") }
        assertEquals("the empty reason is refused before the host is asked for", false, asked)
        assertRefused(PasskeyError.USER_VERIFICATION_UNAVAILABLE) { verifier.verifyUser("Sign in") }
    }

    private suspend fun assertRefused(expected: PasskeyError, block: suspend () -> Unit) {
        try {
            block()
            fail("no error")
        } catch (e: PasskeyException) {
            assertEquals(expected, e.error)
        }
    }
}
