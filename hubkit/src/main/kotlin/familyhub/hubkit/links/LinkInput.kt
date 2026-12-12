package familyhub.hubkit.links

import familyhub.hubkit.client.HubOrigin

/**
 * Text from the app's scanner or the system paste control (or typed into O1a), read as a one-time link ([HubLink]):
 * the only ways a token link enters the app.
 *
 * Ported from `ios/FamilyHub/Model/LinkInput.swift` (family-hub v1.11.0), without `AppModel.paste`, which belongs to
 * the app's screens.
 */
object LinkInput {
    sealed interface Outcome {
        /** A `/join` link. */
        data class Link(val link: HubLink) : Outcome

        /** Not a Family Hub link. */
        data object NotLink : Outcome

        /** A `/join` link of another hub than the one the app link named (`familyhub://open?hub=…`). */
        data class OtherHub(val hub: HubOrigin) : Outcome

        /** A setup link (`/setup#…`): web only, handed to the browser unchanged (O9). */
        data class Setup(val url: String) : Outcome
    }

    /**
     * Reads scanned or pasted text. Only a `/join` link is taken; an app link (`familyhub://…`) carries no token, so
     * it is not something to paste or scan.
     *
     * @param expected the hub of the app link the paste screen was opened with; a link of another hub is refused.
     */
    fun read(text: String, appScheme: String, expected: HubOrigin?): Outcome {
        val link = try {
            HubLink.parse(text, appScheme)
        } catch (_: HubLink.ParseException) {
            null
        }
        if (link !is HubLink.Join) return setupUrl(text)?.let(Outcome::Setup) ?: Outcome.NotLink
        if (expected != null && expected != link.hub) return Outcome.OtherHub(link.hub)
        return Outcome.Link(link)
    }

    /**
     * The text of a setup link (`https://<host>/setup…`), trimmed, which the app never parses further or keeps.
     * The path is compared after decoding its escapes, as Foundation's `URLComponents.path` gives it.
     */
    fun setupUrl(text: String): String? {
        val trimmed = LinkAscii.trimmedWhitespaceAndNewlines(text)
        val parts = UrlParts.parse(trimmed) ?: return null
        if (parts.scheme?.lowercase() != "https" || parts.host.isEmpty()) return null
        val pathBytes = parts.path.encodeToByteArray()
        if (LinkAscii.percentDecoded(pathBytes) != "/setup") return null
        return trimmed
    }
}
