package familyhub.hubkit.links

import familyhub.hubkit.client.HubOrigin

/**
 * O1a: the hub's address as a person types it (the address they open the hub at in a browser).
 *
 * Ported from `ios/FamilyHub/Model/HubAddress.swift` (family-hub v1.11.0), without `AddressFlow`, which belongs to
 * the app's screens.
 */
object HubAddress {
    sealed interface Outcome {
        /** A hub's origin: O7 for it. */
        data class Origin(val origin: HubOrigin) : Outcome

        /** A `/join` link was typed or pasted: handled as O1's paste control handles the same text. */
        data class Link(val text: String) : Outcome

        /** Not a hub's address. */
        data object Refused : Outcome
    }

    /**
     * Reads the field: spaces and newlines around are trimmed; a `/join` link is a link; otherwise `https://` is
     * prepended when no scheme is given, only `https` is taken, path, query and fragment are dropped, and the rest
     * must pass [HubOrigin] (lowercase, no `:443`, no IP, no single label, no user info). A non-ASCII host is taken
     * in its punycode (`java.net.IDN`, where the Swift code relies on Foundation).
     */
    fun read(text: String, appScheme: String): Outcome {
        val trimmed = LinkAscii.trimmedWhitespaceAndNewlines(text)
        if (trimmed.isEmpty()) return Outcome.Refused
        if (LinkInput.read(trimmed, appScheme, expected = null) is LinkInput.Outcome.Link) {
            return Outcome.Link(trimmed)
        }
        val separator = trimmed.indexOf("://")
        val full = if (separator >= 0) {
            if (trimmed.substring(0, separator).lowercase() != "https") return Outcome.Refused
            "https://" + trimmed.substring(separator + 3)
        } else {
            "https://$trimmed"
        }
        val parts = UrlParts.parse(full) ?: return Outcome.Refused
        if (parts.hasUserInfo || parts.host.isEmpty()) return Outcome.Refused
        val host = parts.asciiHost() ?: return Outcome.Refused
        val origin = HubOrigin.parse("https://" + host + (parts.port?.let { ":$it" } ?: ""))
            ?: return Outcome.Refused
        return Outcome.Origin(origin)
    }
}
