package familyhub.hubkit.auth

/**
 * Why a ceremony of the app authenticator gave no credential, or why one of its keys could not be kept
 * (`fh:ios/HubKit/Sources/HubKit/Auth/PasskeyError.swift`, family-hub v1.11.0). [KEY_STORE] stands for iOS's
 * `keychain(OSStatus)`; [KEY_LOST] is Android's own.
 */
enum class PasskeyError {
    /**
     * The server's options are not WebAuthn options this client can use: not JSON, a missing member, a challenge
     * shorter than 16 bytes or not canonical base64url, a user handle that is empty or longer than 64 bytes.
     */
    INVALID_OPTIONS,

    /**
     * The hub's RP ID or origin (from discovery) is malformed: the origin is not a canonical `https://host[:port]`,
     * the RP ID is not a lowercase DNS name, or the origin's host is neither the RP ID nor a subdomain of it.
     */
    INVALID_RELYING_PARTY,

    /** The options name an RP ID other than the hub's. */
    WRONG_RELYING_PARTY,

    /** `pubKeyCredParams` has no ES256 (`-7`). */
    UNSUPPORTED_ALGORITHM,

    /** `excludeCredentials` lists a key this device holds for the hub: the device is already connected. */
    ALREADY_REGISTERED,

    /** No key of this server: none for its RP ID, or none of them listed in `allowCredentials`. Nothing was signed. */
    NO_KEY_FOR_THIS_SERVER,

    /** The only keys for the RP ID were made for another origin. Nothing was signed. */
    ORIGIN_MISMATCH,

    /** Keys of several people can sign in: the caller asks which ([AppAuthenticator.signInCandidates]) and passes it. */
    ACCOUNT_CHOICE_REQUIRED,

    /** The key is not one this authenticator holds for its hub. */
    UNKNOWN_KEY,

    /** Only a pending key can be discarded. */
    KEY_NOT_PENDING,

    /** A stored private key is unreadable or does not belong to its credential id. */
    CORRUPT_KEY,

    /**
     * The device can no longer use the hub's keys: the Keystore invalidated or deleted them (the screen lock was
     * removed, or the device's credentials were reset). Nothing was signed. The person connects this device again
     * (a device link); a new registration replaces the lost key. Android only: an iCloud Keychain key is not tied to
     * the screen lock.
     */
    KEY_LOST,

    /** The person cancelled the prompt. */
    CANCELLED,

    /** The biometrics or the screen lock failed. */
    USER_VERIFICATION_FAILED,

    /**
     * The device has no secure screen lock (PIN, pattern or password), so it can neither make nor use a key that needs
     * its owner. The person can set one. Android only: iOS says [USER_VERIFICATION_UNAVAILABLE] here too.
     */
    NO_SCREEN_LOCK,

    /**
     * The owner cannot be asked now, though the device has a screen lock: the app has no activity in front, or the
     * system's prompt cannot run (its hardware is busy or needs an update).
     */
    USER_VERIFICATION_UNAVAILABLE,

    /** The key store refused (iOS: `keychain(OSStatus)`); the cause, when there is one, says why. */
    KEY_STORE,
}

/** A [PasskeyError], thrown; [cause] is the platform's failure behind it, when there is one. */
class PasskeyException(val error: PasskeyError, cause: Throwable? = null) : Exception(error.name, cause)
