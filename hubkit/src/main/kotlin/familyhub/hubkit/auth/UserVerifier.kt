package familyhub.hubkit.auth

import java.security.Signature

/**
 * The gate before every use of an app-held key: the device owner proves they are there
 * (`fh:ios/HubKit/Sources/HubKit/Auth/UserVerifier.swift`, family-hub v1.11.0). `BiometricUserVerifier`
 * (`:hubkit-android`, the system's BiometricPrompt: strong biometrics or the screen lock) is the real one; tests inject
 * a fake.
 *
 * iOS asks once, the same way, before a registration and before a signature. Here a signature goes through the prompt
 * itself: the Keystore lets a key that needs the owner sign only through the object the prompt authorized
 * (`CryptoObject`), so the signing call hands the [Signature] in and takes the authorized one back.
 *
 * Every call is a new prompt; an earlier match is never reused. Returns only when the owner authenticated; throws
 * [PasskeyException] otherwise: [PasskeyError.CANCELLED], [PasskeyError.USER_VERIFICATION_FAILED],
 * [PasskeyError.NO_SCREEN_LOCK] or [PasskeyError.USER_VERIFICATION_UNAVAILABLE].
 */
interface UserVerifier {
    /** Asks the device owner to authenticate, showing [reason] (localized by the app): a registration's prompt. */
    suspend fun verifyUser(reason: String)

    /**
     * Asks the device owner to authenticate for [signature] (initialized for signing), showing [reason], and returns
     * the signature that may now sign: a sign-in's prompt.
     */
    suspend fun verifyUser(reason: String, signature: Signature): Signature
}
