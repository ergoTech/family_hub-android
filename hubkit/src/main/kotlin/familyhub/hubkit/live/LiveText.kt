package familyhub.hubkit.live

import familyhub.hubkit.links.UrlParts

/**
 * A page's address as the viewer's bar shows it: the scheme and host, then the rest. All of it is visible ASCII.
 *
 * @param domain the host (and its port) alone; "" for text that is no address with a host.
 */
data class LiveAddress(val scheme: String, val domain: String, val rest: String) {
    /** The scheme and host together; "" without a host. */
    val head: String get() = if (domain.isEmpty()) "" else "$scheme://$domain"

    /** The whole address. */
    val text: String get() = head + rest

    val isSecure: Boolean get() = scheme == "https"

    override fun toString() = "LiveAddress(redacted)"
}

/** Untrusted words of a page (its title, its address): shown as plain text, never as markup or a link. */
object LiveText {
    private const val MAX_CHARS = 2048

    /**
     * The page's address for the bar, in visible ASCII only: the host in lowercase, an internationalized name in its
     * `xn--` form, so that a look-alike of another domain shows as the gibberish it is; no user info; everything else
     * outside visible ASCII percent-encoded. Text that is no URL with a host this app can name for certain is all
     * [LiveAddress.rest]: a backslash, which browsers read as a slash, or an escape in the host among it.
     */
    fun address(raw: String): LiveAddress {
        val plain = LiveAddress("", "", ascii(raw))
        val parts = UrlParts.parse(raw) ?: return plain
        if (parts.host.isEmpty() || '\\' in raw) return plain
        val host = parts.asciiHost()?.lowercase()?.takeIf { it.isNotEmpty() && it.all(::isHostChar) } ?: return plain
        val port = parts.port?.let { ":$it" }.orEmpty()
        val authority = raw.indexOf("://") + 3
        val rest = raw.indexOfAny(charArrayOf('/', '?', '#'), authority).let { if (it < 0) "" else raw.substring(it) }
        return LiveAddress(parts.scheme.orEmpty().lowercase(), host + port, ascii(rest))
    }

    private fun isHostChar(c: Char): Boolean = c in 'a'..'z' || c in '0'..'9' || c in "-._~[]:"

    /** [s] with every character outside visible ASCII (the space too) percent-encoded as its UTF-8 bytes. */
    private fun ascii(s: String): String = buildString {
        for (b in s.encodeToByteArray()) {
            val c = b.toInt() and 0xFF
            if (c in 0x21..0x7E) append(c.toChar()) else append('%').append(HEX[c shr 4]).append(HEX[c and 0xF])
        }
    }

    private const val HEX = "0123456789ABCDEF"

    /**
     * [s] without control and format characters (bidi overrides and isolates, zero-width marks): a line break or a tab
     * becomes a space, the others go; trimmed, and cut to 2048 characters.
     */
    fun clean(s: String): String {
        val out = StringBuilder()
        var i = 0
        while (i < s.length) {
            val cp = s.codePointAt(i)
            i += Character.charCount(cp)
            when (Character.getType(cp).toByte()) {
                Character.LINE_SEPARATOR, Character.PARAGRAPH_SEPARATOR -> out.append(' ')
                Character.CONTROL -> if (cp == '\n'.code || cp == '\r'.code || cp == '\t'.code) out.append(' ')
                Character.FORMAT, Character.SURROGATE -> Unit
                else -> out.appendCodePoint(cp)
            }
        }
        val trimmed = out.trim { Character.isSpaceChar(it) }.toString()
        if (trimmed.codePointCount(0, trimmed.length) <= MAX_CHARS) return trimmed
        return trimmed.substring(0, trimmed.offsetByCodePoints(0, MAX_CHARS))
    }
}
