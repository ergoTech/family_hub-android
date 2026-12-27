package familyhub.hubkit.android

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
            OwnerPromptError.CANCELLED to PasskeyError.CANCELLED,
            OwnerPromptError.FAILED to PasskeyError.USER_VERIFICATION_FAILED,
            OwnerPromptError.NO_SCREEN_LOCK to PasskeyError.NO_SCREEN_LOCK,
            OwnerPromptError.NO_BIOMETRICS to PasskeyError.USER_VERIFICATION_UNAVAILABLE,
            OwnerPromptError.NO_HARDWARE to PasskeyError.USER_VERIFICATION_UNAVAILABLE,
            OwnerPromptError.UNAVAILABLE to PasskeyError.USER_VERIFICATION_UNAVAILABLE,
        )
        assertEquals(OwnerPromptError.entries.toSet(), cases.keys)
        for ((error, expected) in cases) assertEquals("$error", expected, BiometricUserVerifier.passkeyError(error))
    }

    @Test
    fun anEmptyReasonOrNoActivityIsRefused() = runBlocking<Unit> {
        val verifier = BiometricUserVerifier(OwnerPrompt { null })
        assertRefused(PasskeyError.USER_VERIFICATION_FAILED) { verifier.verifyUser("") }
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
