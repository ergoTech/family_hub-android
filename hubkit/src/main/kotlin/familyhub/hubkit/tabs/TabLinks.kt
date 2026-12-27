package familyhub.hubkit.tabs

import familyhub.hubkit.client.HubOrigin
import familyhub.hubkit.links.LinkHost
import familyhub.hubkit.links.UrlParts

/**
 * How a link of a module's tab opens (`fh:docs/CONTRACT.md`, "Actions the apps run"): one to the module's own public
 * sub-path on the hub opens at once, any other shows its host first. Ported from
 * `fh:ios/HubKit/Sources/HubKit/Tabs/TabLinks.swift` (family-hub v1.22.0).
 */
object TabLinks {
    /** What a link's length may be, in bytes (`contract.tabURL`). */
    private const val MAX_BYTES = 2048

    /**
     * [url] is one the app offers: https, a host that shows in ASCII ([LinkHost]), no user info. The hub refuses any
     * other, so this is a guard.
     */
    fun isHttps(url: String): Boolean =
        url.encodeToByteArray().size <= MAX_BYTES && UrlParts.parse(url)?.scheme?.lowercase() == "https" && LinkHost.ascii(url) != null

    /**
     * [url] is under [module]'s public sub-path on [origin]: the hub's own scheme, host and port, and a path that starts
     * with `/api/<module>/public/` and has no dot segment, no escaped dot or slash, no backslash and no white space or
     * control character (a browser drops some) after it. The path is compared as it was sent, never decoded.
     */
    fun opensAtOnce(url: String, origin: HubOrigin, module: String): Boolean {
        if (module.isEmpty() || !isHttps(url) || !LinkHost.isOrigin(url, origin)) return false
        val prefix = "/api/$module/public/"
        val path = UrlParts.parse(url)?.path?.takeIf { it.startsWith(prefix) } ?: return false
        val rest = path.removePrefix(prefix).lowercase()
        return rest.split('/').none { it == "." || it == ".." } && ESCAPES.none { it in rest } &&
            rest.none { it.isWhitespace() || it.isISOControl() }
    }

    private val ESCAPES = listOf("%2e", "%2f", "%5c", "\\")
}
