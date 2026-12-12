package familyhub.hubkit.links

import familyhub.hubkit.client.HubOrigin

/**
 * The host a person is shown before a module's link opens (a tab row's, a notification's), in ASCII as [HubOrigin]
 * shows an address: an internationalized name in its `xn--` form, so that a look-alike of another domain (a Cyrillic
 * "а" in a Latin name) shows as the gibberish it is, never as the letters it imitates.
 *
 * The hub already refuses a tab link whose host is not ASCII; this is the app's second line.
 *
 * Ported from `ios/HubKit/Sources/HubKit/Links/LinkHost.swift` (family-hub v1.11.0). The Swift code takes a
 * Foundation `URL`, which has already turned a Unicode host into punycode; here the link is its text, and the
 * conversion happens in [UrlParts.asciiHost].
 */
object LinkHost {
    /**
     * The host of [url] in lowercase ASCII, an internationalized name as punycode; null when it cannot be shown that
     * way: no host, a percent-escape (whose decoded letters would be what a browser visits), user info, or any
     * character outside visible ASCII. A link whose host is null is not offered at all.
     *
     * A character RFC 3986 does not allow in a host (`"`, `<`, `\`, a space…) also gives null: Foundation would have
     * percent-escaped it, and an escaped host is refused.
     */
    fun ascii(url: String): String? {
        val parts = UrlParts.parse(url) ?: return null
        if (parts.hasUserInfo || parts.host.isEmpty()) return null
        val host = parts.asciiHost() ?: return null
        val bytes = host.encodeToByteArray()
        if (!bytes.all(LinkAscii::isVisible) || bytes.contains(LinkAscii.PERCENT) || bytes.contains(LinkAscii.AT)) {
            return null
        }
        if (!isHostText(host)) return null
        return LinkAscii.lowercased(bytes)
    }

    /**
     * Whether [url] goes to [origin] itself: https, the same ASCII host and the same port. Such a link opens without
     * the question, as the hub's own pages do.
     */
    fun isOrigin(url: String, origin: HubOrigin): Boolean {
        val parts = UrlParts.parse(url) ?: return false
        if (parts.scheme?.lowercase() != "https") return false
        val host = ascii(url) ?: return false
        val port = if (parts.port == 443) null else parts.port
        return host == origin.host && port == origin.port
    }

    /** RFC 3986's `reg-name` without escapes (unreserved and sub-delims), or an IP literal in brackets. */
    private fun isHostText(host: String): Boolean {
        if (host.startsWith("[") && host.endsWith("]")) {
            return host.substring(1, host.length - 1).all { it.isLetterOrDigitAscii() || it == ':' || it == '.' }
        }
        return host.all { it.isLetterOrDigitAscii() || it in "-._~!$&'()*+,;=" }
    }

    private fun Char.isLetterOrDigitAscii(): Boolean = this in 'a'..'z' || this in 'A'..'Z' || this in '0'..'9'
}
