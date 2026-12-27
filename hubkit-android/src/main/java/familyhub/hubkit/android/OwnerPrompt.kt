package familyhub.hubkit.android

import android.app.KeyguardManager
import androidx.biometric.BiometricManager
import androidx.biometric.BiometricManager.Authenticators.BIOMETRIC_STRONG
import androidx.biometric.BiometricManager.Authenticators.DEVICE_CREDENTIAL
import androidx.biometric.BiometricPrompt
import androidx.core.content.ContextCompat
import androidx.fragment.app.FragmentActivity
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull
import java.util.concurrent.atomic.AtomicBoolean
import kotlin.coroutines.resume
import kotlin.coroutines.resumeWithException

/** Why the system's prompt authorized nothing. */
enum class OwnerPromptError {
    /** The person or the system closed the prompt. */
    CANCELLED,

    /** The biometrics or the screen lock failed, a lockout among them. */
    FAILED,

    /** [OwnerPrompt.Kind.OWNER]: the device has no secure screen lock. */
    NO_SCREEN_LOCK,

    /** [OwnerPrompt.Kind.BIOMETRIC]: no fingerprint or face that counts as strong is enrolled. */
    NO_BIOMETRICS,

    /** [OwnerPrompt.Kind.BIOMETRIC]: the device has no strong biometric hardware. */
    NO_HARDWARE,

    /** The prompt cannot run now: no activity in front, or the hardware is busy or needs an update. */
    UNAVAILABLE,
}

/** An [OwnerPromptError], thrown; [cause] is the platform's failure behind it, when there is one. */
class OwnerPromptException(val error: OwnerPromptError, cause: Throwable? = null) : Exception(error.name, cause)

/**
 * The system's biometric prompt as a suspending call, for the sign-in keys ([BiometricUserVerifier]) and the device keys
 * ([KeystoreDeviceKeys]).
 *
 * AndroidX's prompt, not the platform's: it stays up when the activity is made again (a rotation, a fold), and its
 * answer still reaches the caller, whose coroutine must outlive the activity too (the app's model scope, not a
 * composition's).
 *
 * One prompt at a time: AndroidX drops a second one without a word, so a call waits for the prompt before it. Cancelling
 * the coroutine closes the prompt.
 *
 * @param host the activity to show the prompt over, or null when the app has none in front.
 */
class OwnerPrompt(private val host: () -> FragmentActivity?) {
    /** What the prompt takes. */
    enum class Kind(internal val authenticators: Int) {
        /** Strong biometrics or the screen lock (PIN, pattern, password). */
        OWNER(BIOMETRIC_STRONG or DEVICE_CREDENTIAL),

        /** Strong biometrics only, no way out through the screen lock. */
        BIOMETRIC(BIOMETRIC_STRONG),
    }

    private val turn = Mutex()

    /**
     * Shows the prompt titled [title] and returns [crypto] once the person authorized it (null when there was none).
     * Every call is a new prompt.
     *
     * @throws OwnerPromptException when the person was not verified.
     */
    suspend fun ask(
        title: String,
        kind: Kind,
        crypto: BiometricPrompt.CryptoObject? = null,
    ): BiometricPrompt.CryptoObject? {
        // The prompt refuses an empty title, as LocalAuthentication refuses an empty reason.
        if (title.isEmpty()) throw OwnerPromptException(OwnerPromptError.FAILED)
        return turn.withLock { show(title, kind, crypto) }
    }

    private suspend fun show(
        title: String,
        kind: Kind,
        crypto: BiometricPrompt.CryptoObject?,
    ): BiometricPrompt.CryptoObject? {
        val activity = current() ?: throw OwnerPromptException(OwnerPromptError.UNAVAILABLE)
        val status = BiometricManager.from(activity).canAuthenticate(kind.authenticators)
        val deviceSecure = activity.getSystemService(KeyguardManager::class.java)?.isDeviceSecure == true
        availabilityError(kind, status, deviceSecure)?.let { throw OwnerPromptException(it) }
        // Set once the prompt was asked to show; completed when it has answered.
        val ended = CompletableDeferred<Unit>()
        val shows = AtomicBoolean(false)
        try {
            return awaitAnswer(activity, title, kind, crypto, ended) { shows.set(true) }
        } catch (e: CancellationException) {
            // AndroidX shows no next prompt before this one is gone: keep the turn until its last answer came. An
            // activity that is gone for good never brings it.
            if (shows.get()) withContext(NonCancellable) { withTimeoutOrNull(CLOSE_WAIT_MS) { ended.await() } }
            throw e
        }
    }

    private suspend fun awaitAnswer(
        activity: FragmentActivity,
        title: String,
        kind: Kind,
        crypto: BiometricPrompt.CryptoObject?,
        ended: CompletableDeferred<Unit>,
        onShown: () -> Unit,
    ): BiometricPrompt.CryptoObject? =
        suspendCancellableCoroutine { continuation ->
            val callback = object : BiometricPrompt.AuthenticationCallback() {
                override fun onAuthenticationSucceeded(result: BiometricPrompt.AuthenticationResult) {
                    ended.complete(Unit)
                    if (continuation.isActive) continuation.resume(result.cryptoObject ?: crypto)
                }

                override fun onAuthenticationError(errorCode: Int, errString: CharSequence) {
                    ended.complete(Unit)
                    if (continuation.isActive) {
                        continuation.resumeWithException(OwnerPromptException(promptError(kind, errorCode)))
                    }
                }
                // onAuthenticationFailed: one finger that did not match; the prompt stays and the person tries again.
            }
            val main = ContextCompat.getMainExecutor(activity)
            continuation.invokeOnCancellation {
                // Over the activity in front now: the one the prompt was shown over may be gone since a rotation.
                main.execute { (current() ?: activity).let { BiometricPrompt(it, main, callback).cancelAuthentication() } }
            }
            main.execute {
                if (!continuation.isActive) return@execute
                // The activity may have stopped since: AndroidX would then show nothing and answer nothing.
                val shown = current()
                if (shown == null || shown.supportFragmentManager.isStateSaved) {
                    continuation.resumeWithException(OwnerPromptException(OwnerPromptError.UNAVAILABLE))
                    return@execute
                }
                val info = BiometricPrompt.PromptInfo.Builder()
                    .setTitle(title)
                    .setAllowedAuthenticators(kind.authenticators)
                    // The person just tapped the button that asked for it: a face that unlocks passively needs no
                    // second tap.
                    .setConfirmationRequired(false)
                    // The system's own word, in the app's language; the prompt has its own way out with a screen lock.
                    .apply { if (kind == Kind.BIOMETRIC) setNegativeButtonText(shown.getString(android.R.string.cancel)) }
                    .build()
                try {
                    val prompt = BiometricPrompt(shown, main, callback)
                    onShown()
                    if (crypto != null) prompt.authenticate(info, crypto) else prompt.authenticate(info)
                } catch (e: RuntimeException) {
                    // The platform refuses a crypto object it cannot use with these authenticators, among others.
                    ended.complete(Unit)
                    if (continuation.isActive) {
                        continuation.resumeWithException(OwnerPromptException(OwnerPromptError.FAILED, e))
                    }
                }
            }
        }

    private fun current(): FragmentActivity? = host()?.takeUnless { it.isFinishing || it.isDestroyed }

    companion object {
        /** How long a cancelled prompt may take to say that it closed. */
        private const val CLOSE_WAIT_MS = 2_000L

        /**
         * What `BiometricManager.canAuthenticate` says about a prompt of [kind]: null when it can run.
         *
         * @param deviceSecure whether the device has a screen lock (`KeyguardManager.isDeviceSecure`). Without one the
         *   status is about the sensor (a weak face unlock counts as no hardware), and the owner's prompt lacks the lock.
         */
        fun availabilityError(kind: Kind, status: Int, deviceSecure: Boolean): OwnerPromptError? = when {
            status == BiometricManager.BIOMETRIC_SUCCESS -> null
            kind == Kind.OWNER -> if (deviceSecure) OwnerPromptError.UNAVAILABLE else OwnerPromptError.NO_SCREEN_LOCK
            status == BiometricManager.BIOMETRIC_ERROR_NONE_ENROLLED -> OwnerPromptError.NO_BIOMETRICS
            status == BiometricManager.BIOMETRIC_ERROR_NO_HARDWARE ||
                status == BiometricManager.BIOMETRIC_ERROR_UNSUPPORTED -> OwnerPromptError.NO_HARDWARE
            else -> OwnerPromptError.UNAVAILABLE
        }

        /** What the prompt's own error [code] means for a prompt of [kind]. */
        fun promptError(kind: Kind, code: Int): OwnerPromptError = when (code) {
            BiometricPrompt.ERROR_USER_CANCELED,
            BiometricPrompt.ERROR_NEGATIVE_BUTTON,
            BiometricPrompt.ERROR_CANCELED,
            BiometricPrompt.ERROR_TIMEOUT,
            -> OwnerPromptError.CANCELLED

            BiometricPrompt.ERROR_NO_DEVICE_CREDENTIAL -> OwnerPromptError.NO_SCREEN_LOCK
            // With the screen lock allowed too, nothing to verify with is a device without one.
            BiometricPrompt.ERROR_NO_BIOMETRICS ->
                if (kind == Kind.BIOMETRIC) OwnerPromptError.NO_BIOMETRICS else OwnerPromptError.NO_SCREEN_LOCK
            BiometricPrompt.ERROR_HW_NOT_PRESENT ->
                if (kind == Kind.BIOMETRIC) OwnerPromptError.NO_HARDWARE else OwnerPromptError.UNAVAILABLE
            BiometricPrompt.ERROR_HW_UNAVAILABLE, BiometricPrompt.ERROR_SECURITY_UPDATE_REQUIRED ->
                OwnerPromptError.UNAVAILABLE

            else -> OwnerPromptError.FAILED
        }
    }
}
