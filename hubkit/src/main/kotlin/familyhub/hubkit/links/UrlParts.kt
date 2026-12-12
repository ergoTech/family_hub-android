package familyhub.hubkit.links

import java.net.IDN
import java.util.Locale

/**
 * The parts of an absolute URL that [LinkHost], [HubAddress] and [LinkInput] read where the Swift code asks
 * Foundation's `URLComponents`: the scheme, whether there is user info, the host, the port and the path.
 *
 * It follows RFC 3986's split (`scheme ":" ["//" authority] path ["?" query] ["#" fragment]`) and nothing more:
 * no escape in the host is decoded, and a non-ASCII host is turned into its punycode only by [asciiHost]. It is
 * not used for a hub's origin or a hub link: those are [familyhub.hubkit.client.HubOrigin] and [HubLink].
 */
internal class UrlParts private constructor(
    /** The scheme as written, null for a text without one. */
    val scheme: String?,
    /** Whether `user[:password]@` comes before the host. */
    val hasUserInfo: Boolean,
    /** The host as written: empty when there is no authority; an IP literal keeps its brackets. */
    val host: String,
    /** The port, null when absent or empty. Leading zeros are read as a number, as Foundation does. */
    val port: Int?,
    /** The path as written, escapes not decoded. */
    val path: String,
) {
    /**
     * The host in ASCII: an internationalized name in its punycode, anything else as written. Null when the name
     * cannot be converted, or when the result might not be the host a browser or Foundation visits.
     *
     * `java.net.IDN` implements IDNA2003; browsers and Foundation implement UTS #46 (nontransitional). The two give
     * different hosts for some names: `claß.com` is `class.com` in IDNA2003 and `xn--cla-7ka.com` in UTS #46. So a
     * name is converted only when IDNA2003 leaves its (lowercased) letters exactly as they are, which leaves nothing
     * for the two to map differently, and never when it holds a default-ignorable code point, which UTS #46 drops
     * and IDNA2003 may keep.
     */
    fun asciiHost(): String? {
        if (host.all { it.code < 0x80 }) return host
        if (host.codePoints().anyMatch(::isDefaultIgnorable)) return null
        val lower = host.lowercase(Locale.ROOT)
        return try {
            val ascii = IDN.toASCII(lower)
            if (IDN.toUnicode(ascii) == lower) ascii else null
        } catch (_: IllegalArgumentException) {
            null
        }
    }

    companion object {
        /** Splits [text] as an absolute URL; null when it has no scheme or its port is not a number. */
        fun parse(text: String): UrlParts? {
            val schemeEnd = text.indexOf(':')
            if (schemeEnd <= 0 || !isScheme(text, schemeEnd)) return null
            val scheme = text.substring(0, schemeEnd)
            var rest = schemeEnd + 1
            var hasUserInfo = false
            var host = ""
            var port: Int? = null
            if (text.startsWith("//", rest)) {
                val authorityStart = rest + 2
                val authorityEnd = text.indexOfAny(charArrayOf('/', '?', '#'), authorityStart)
                    .let { if (it < 0) text.length else it }
                val at = text.lastIndexOf('@', authorityEnd - 1).takeIf { it >= authorityStart }
                hasUserInfo = at != null
                val hostStart = if (at != null) at + 1 else authorityStart
                val hostEnd: Int
                val portStart: Int
                if (hostStart < authorityEnd && text[hostStart] == '[') {
                    val close = text.indexOf(']', hostStart).takeIf { it in hostStart until authorityEnd } ?: return null
                    hostEnd = close + 1
                    portStart = when {
                        hostEnd == authorityEnd -> -1
                        text[hostEnd] == ':' -> hostEnd + 1
                        else -> return null
                    }
                } else {
                    val colon = text.indexOf(':', hostStart).takeIf { it in hostStart until authorityEnd }
                    hostEnd = colon ?: authorityEnd
                    portStart = if (colon != null) colon + 1 else -1
                }
                host = text.substring(hostStart, hostEnd)
                if (portStart >= 0 && portStart < authorityEnd) {
                    val digits = text.substring(portStart, authorityEnd)
                    if (!digits.all { it in '0'..'9' }) return null
                    port = digits.toIntOrNull() ?: return null
                }
                rest = authorityEnd
            }
            val pathEnd = text.indexOfAny(charArrayOf('?', '#'), rest).let { if (it < 0) text.length else it }
            return UrlParts(scheme, hasUserInfo, host, port, text.substring(rest, pathEnd))
        }

        /** Unicode's `Default_Ignorable_Code_Point` (DerivedCoreProperties.txt). */
        private fun isDefaultIgnorable(cp: Int): Boolean =
            cp == 0x00AD || cp == 0x034F || cp == 0x061C || cp in 0x115F..0x1160 || cp in 0x17B4..0x17B5 ||
                cp in 0x180B..0x180F || cp in 0x200B..0x200F || cp in 0x202A..0x202E || cp in 0x2060..0x206F ||
                cp == 0x3164 || cp in 0xFE00..0xFE0F || cp == 0xFEFF || cp == 0xFFA0 || cp in 0xFFF0..0xFFF8 ||
                cp in 0x1BCA0..0x1BCA3 || cp in 0x1D173..0x1D17A || cp in 0xE0000..0xE0FFF

        /** RFC 3986: `ALPHA *( ALPHA / DIGIT / "+" / "-" / "." )`. */
        private fun isScheme(text: String, end: Int): Boolean {
            if (text[0] !in 'A'..'Z' && text[0] !in 'a'..'z') return false
            for (i in 1 until end) {
                val c = text[i]
                if (!(c in 'A'..'Z' || c in 'a'..'z' || c in '0'..'9' || c == '+' || c == '-' || c == '.')) return false
            }
            return true
        }
    }
}
