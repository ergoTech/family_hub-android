package familyhub.hubkit.auth

/**
 * Why a ceremony of the app authenticator gave no credential (`fh:ios/HubKit/Sources/HubKit/Auth/PasskeyError.swift`,
 * family-hub v1.11.0). Only the cases [WebAuthnWire] and [RelyingParty] raise are here so far; the key store's and
 * the user verification's come with them.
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
}

/** A [PasskeyError], thrown. */
class PasskeyException(val error: PasskeyError) : Exception(error.name)
