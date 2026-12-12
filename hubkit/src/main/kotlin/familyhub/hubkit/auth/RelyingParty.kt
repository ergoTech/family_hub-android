package familyhub.hubkit.auth

import familyhub.hubkit.client.HubOrigin
import familyhub.hubkit.discovery.DiscoveryDocument

/**
 * The hub a key of the app authenticator is made for and signs for (`AppAuthenticator.RelyingParty` in
 * `fh:ios/HubKit/Sources/HubKit/Auth/AppAuthenticator.swift`, family-hub v1.11.0).
 *
 * @property id the RP ID (discovery's `gatekeeper.rp_id`).
 * @property origin the origin written into `clientDataJSON` (discovery's `gatekeeper.public_url`).
 */
class RelyingParty private constructor(val id: String, val origin: HubOrigin) {
    override fun equals(other: Any?): Boolean = other is RelyingParty && other.id == id && other.origin == origin

    override fun hashCode(): Int = 31 * id.hashCode() + origin.hashCode()

    override fun toString(): String = "RelyingParty($id, $origin)"

    companion object {
        /**
         * The relying party of [id], a lowercase DNS name, at [origin], whose host is [id] or a subdomain of it.
         * Throws [PasskeyException] with [PasskeyError.INVALID_RELYING_PARTY] otherwise.
         */
        fun of(id: String, origin: HubOrigin): RelyingParty {
            if (!origin.allows(id)) throw PasskeyException(PasskeyError.INVALID_RELYING_PARTY)
            return RelyingParty(id, origin)
        }

        /**
         * The hub of a discovery document: `gatekeeper.rp_id`, and `gatekeeper.public_url`, which must already be the
         * canonical origin that goes into `clientDataJSON` verbatim (lowercase, no default port, no trailing slash).
         * Throws [PasskeyException] with [PasskeyError.INVALID_RELYING_PARTY] otherwise.
         */
        fun of(discovery: DiscoveryDocument): RelyingParty {
            val origin = discovery.origin
            if (origin == null || origin.string != discovery.gatekeeper.publicUrl) {
                throw PasskeyException(PasskeyError.INVALID_RELYING_PARTY)
            }
            return of(discovery.gatekeeper.rpId, origin)
        }
    }
}
