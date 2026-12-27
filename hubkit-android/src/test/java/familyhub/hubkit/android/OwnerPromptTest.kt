package familyhub.hubkit.android

import androidx.biometric.BiometricManager
import androidx.biometric.BiometricPrompt
import familyhub.hubkit.confirm.DeviceKeyError
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Test

/** What the platform says about the prompt, as the app's own errors, for both kinds of prompt. */
class OwnerPromptTest {
    private val owner = OwnerPrompt.Kind.OWNER
    private val biometric = OwnerPrompt.Kind.BIOMETRIC

    /** A weak face unlock and no PIN answers "no hardware": the person still has to hear about the screen lock. */
    @Test
    fun theOwnersPromptTellsNoScreenLockFromAPromptThatCannotRun() {
        assertNull(OwnerPrompt.availabilityError(owner, BiometricManager.BIOMETRIC_SUCCESS, deviceSecure = true))
        for (status in statuses) {
            assertEquals(
                "status $status, no screen lock",
                OwnerPromptError.NO_SCREEN_LOCK, OwnerPrompt.availabilityError(owner, status, deviceSecure = false),
            )
            assertEquals(
                "status $status, a screen lock",
                OwnerPromptError.UNAVAILABLE, OwnerPrompt.availabilityError(owner, status, deviceSecure = true),
            )
        }
    }

    @Test
    fun theBiometricPromptTellsNothingEnrolledFromNoHardware() {
        assertNull(OwnerPrompt.availabilityError(biometric, BiometricManager.BIOMETRIC_SUCCESS, deviceSecure = true))
        val expected = mapOf(
            BiometricManager.BIOMETRIC_ERROR_NONE_ENROLLED to OwnerPromptError.NO_BIOMETRICS,
            BiometricManager.BIOMETRIC_ERROR_NO_HARDWARE to OwnerPromptError.NO_HARDWARE,
        )
        for (status in statuses) {
            assertEquals(
                "status $status",
                expected[status] ?: OwnerPromptError.UNAVAILABLE,
                OwnerPrompt.availabilityError(biometric, status, deviceSecure = true),
            )
        }
    }

    private val statuses = listOf(
        BiometricManager.BIOMETRIC_ERROR_NONE_ENROLLED,
        BiometricManager.BIOMETRIC_ERROR_NO_HARDWARE,
        BiometricManager.BIOMETRIC_ERROR_HW_UNAVAILABLE,
        BiometricManager.BIOMETRIC_ERROR_SECURITY_UPDATE_REQUIRED,
        BiometricManager.BIOMETRIC_STATUS_UNKNOWN,
    )

    @Test
    fun thePromptsOwnErrors() {
        val both = mapOf(
            BiometricPrompt.ERROR_USER_CANCELED to OwnerPromptError.CANCELLED,
            BiometricPrompt.ERROR_NEGATIVE_BUTTON to OwnerPromptError.CANCELLED,
            BiometricPrompt.ERROR_CANCELED to OwnerPromptError.CANCELLED,
            BiometricPrompt.ERROR_TIMEOUT to OwnerPromptError.CANCELLED,
            BiometricPrompt.ERROR_LOCKOUT to OwnerPromptError.FAILED,
            BiometricPrompt.ERROR_LOCKOUT_PERMANENT to OwnerPromptError.FAILED,
            BiometricPrompt.ERROR_UNABLE_TO_PROCESS to OwnerPromptError.FAILED,
            BiometricPrompt.ERROR_NO_DEVICE_CREDENTIAL to OwnerPromptError.NO_SCREEN_LOCK,
            BiometricPrompt.ERROR_HW_UNAVAILABLE to OwnerPromptError.UNAVAILABLE,
        )
        for (kind in OwnerPrompt.Kind.entries) {
            for ((code, expected) in both) assertEquals("$kind, code $code", expected, OwnerPrompt.promptError(kind, code))
        }
        assertEquals(OwnerPromptError.NO_SCREEN_LOCK, OwnerPrompt.promptError(owner, BiometricPrompt.ERROR_NO_BIOMETRICS))
        assertEquals(OwnerPromptError.NO_BIOMETRICS, OwnerPrompt.promptError(biometric, BiometricPrompt.ERROR_NO_BIOMETRICS))
        assertEquals(OwnerPromptError.UNAVAILABLE, OwnerPrompt.promptError(owner, BiometricPrompt.ERROR_HW_NOT_PRESENT))
        assertEquals(OwnerPromptError.NO_HARDWARE, OwnerPrompt.promptError(biometric, BiometricPrompt.ERROR_HW_NOT_PRESENT))
    }

    @Test
    fun anErrorOfThePromptIsAnErrorOfTheDeviceKeys() {
        val cases = mapOf(
            OwnerPromptError.CANCELLED to DeviceKeyError.CANCELLED,
            OwnerPromptError.FAILED to DeviceKeyError.FAILED,
            OwnerPromptError.UNAVAILABLE to DeviceKeyError.FAILED,
            OwnerPromptError.NO_BIOMETRICS to DeviceKeyError.NOT_ENROLLED,
            OwnerPromptError.NO_SCREEN_LOCK to DeviceKeyError.NOT_ENROLLED,
            OwnerPromptError.NO_HARDWARE to DeviceKeyError.UNSUPPORTED,
        )
        assertEquals(OwnerPromptError.entries.toSet(), cases.keys)
        for ((error, expected) in cases) assertEquals(expected, DeviceKeySupport.error(error))
    }

    @Test
    fun anEmptyTitleOrNoActivityIsRefusedBeforeAnyPrompt() = runBlocking {
        var asked = false
        val prompt = OwnerPrompt { asked = true; null }
        assertEquals(OwnerPromptError.FAILED, refusal { prompt.ask("", biometric) })
        assertFalse("the empty title is refused before the host is asked for", asked)
        assertEquals(OwnerPromptError.UNAVAILABLE, refusal { prompt.ask("Sign in", owner) })
        assertEquals("the turn was given back", OwnerPromptError.UNAVAILABLE, refusal { prompt.ask("Sign in", owner) })
    }

    private suspend fun refusal(block: suspend () -> Unit): OwnerPromptError? = try {
        block()
        null
    } catch (e: OwnerPromptException) {
        e.error
    }
}
