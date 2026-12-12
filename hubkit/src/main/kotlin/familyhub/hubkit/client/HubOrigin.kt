package familyhub.hubkit.client

import familyhub.hubkit.links.HubLink
import familyhub.hubkit.links.LinkAscii

/**
 * A hub's origin, as NATIVE.md writes `public_url`: `https`, a lowercase ASCII host, a port only when it is not 443,
 * and nothing after it (no path but `/`, no query, fragment or user info). Two origins are equal when these are.
 *
 * This is the app's one rule for what a hub's address is; [HubLink] and discovery both go through it. The text is
 * read byte by byte and **nothing is ever decoded**: no percent-escape, no punycode, no Unicode normalization. An
 * internationalized host stays in its `xn--` form (so a look-alike of another domain shows as the gibberish it is,
 * never as the letters it imitates), and [string] is the only form the app compares and shows.
 *
 * The rule:
 * - the text is visible ASCII only (no space, control or non-ASCII character), and starts `https://` in any case;
 * - the host is 2 or more dot-separated labels of ASCII letters, digits and hyphens, each 1 to 63 long and neither
 *   starting nor ending with a hyphen, 253 bytes at most, lowercased; the last label starts with a letter, so no IP
 *   address (dotted, hexadecimal, a bare number or a `[…]` literal) passes; no trailing dot; no `%`;
 * - an optional `:port`, 1 to 65535 without a leading zero; `:443` is dropped;
 * - no user info; after the authority nothing, or a single `/`.
 *
 * Ported from `ios/HubKit/Sources/HubKit/Client/HubOrigin.swift` (family-hub v1.11.0).
 */
class HubOrigin private constructor(
    /** The lowercase host: ASCII, internationalized names in their `xn--` form. */
    val host: String,
    /** The port, null for 443. */
    val port: Int?,
) {
    /** `https://host[:port]`, without a trailing slash. */
    val string: String = if (port == null) "https://$host" else "https://$host:$port"

    /**
     * Whether [rpId] may be the WebAuthn RP ID of a hub at this origin: a canonical lowercase ASCII DNS name (two or
     * more labels, never an IP address) that is this origin's host or a parent domain of it at a label boundary
     * (`example.org` for `hub.example.org`; not `ample.org`, not `evil.net`, not a single label like `org`).
     */
    fun allows(rpId: String): Boolean = HubLink.isDnsName(rpId) && (host == rpId || host.endsWith(".$rpId"))

    override fun equals(other: Any?): Boolean = other is HubOrigin && other.host == host && other.port == port

    override fun hashCode(): Int = 31 * host.hashCode() + (port ?: 0)

    override fun toString(): String = string

    /** Why an authority is not a hub's `host[:port]`. */
    internal enum class Failure { USER_INFO, BAD_HOST, BAD_PORT }

    internal class AuthorityException(val failure: Failure) : Exception(failure.name)

    companion object {
        private val SEPARATOR = "://".encodeToByteArray()

        /**
         * Reads an origin from a string such as `https://hub.example.org` or `https://Hub.Example.org:8443/`.
         * Null for any other scheme, a host that is not a plain ASCII DNS name (an IP address, an escape, a Unicode
         * letter), user info, a bad port, anything after the authority but a single `/`, or any character outside
         * visible ASCII (white space included).
         */
        fun parse(string: String): HubOrigin? {
            val bytes = string.encodeToByteArray()
            if (!bytes.all(LinkAscii::isVisible)) return null
            val separator = LinkAscii.indexOf(bytes, SEPARATOR)
            if (separator < 0 || LinkAscii.lowercased(bytes, 0, separator) != "https") return null
            val rest = separator + SEPARATOR.size
            val authorityEnd = LinkAscii.indexOf(bytes, rest, bytes.size, LinkAscii::endsAuthority)
                .let { if (it < 0) bytes.size else it }
            val afterLength = bytes.size - authorityEnd
            if (!(afterLength == 0 || (afterLength == 1 && bytes[authorityEnd] == LinkAscii.SLASH))) return null
            return try {
                fromAuthority(bytes, rest, authorityEnd)
            } catch (_: AuthorityException) {
                null
            }
        }

        /** `host[:port]` in `bytes[from, to)`, after `https://` and before any `/`, `?` or `#`. The one place the
         *  rule is written. */
        internal fun fromAuthority(bytes: ByteArray, from: Int, to: Int): HubOrigin {
            for (i in from until to) if (bytes[i] == LinkAscii.AT) throw AuthorityException(Failure.USER_INFO)
            for (i in from until to) {
                if (bytes[i] == LinkAscii.LEFT_BRACKET || bytes[i] == LinkAscii.RIGHT_BRACKET) {
                    throw AuthorityException(Failure.BAD_HOST) // an IP literal
                }
            }
            var hostEnd = to
            var port: Int? = null
            val colon = (to - 1 downTo from).firstOrNull { bytes[it] == LinkAscii.COLON }
            if (colon != null) {
                hostEnd = colon
                port = port(bytes, colon + 1, to)
            }
            val host = dnsName(bytes, from, hostEnd) ?: throw AuthorityException(Failure.BAD_HOST)
            return HubOrigin(host, port)
        }

        /** The host in `bytes[from, to)` in lowercase if it is a plain ASCII DNS name as the type's rule describes,
         *  else null. */
        internal fun dnsName(bytes: ByteArray, from: Int = 0, to: Int = bytes.size): String? {
            val count = to - from
            if (count !in 1..253) return null
            val lower = ByteArray(count) { LinkAscii.lowercased(bytes[from + it]) }
            // Splits on every dot, keeping empty labels.
            var labels = 0
            var start = 0
            var lastLabelStart = 0
            for (i in 0..count) {
                if (i < count && lower[i] != LinkAscii.DOT) continue
                if (!isLabel(lower, start, i)) return null
                labels++
                lastLabelStart = start
                start = i + 1
            }
            if (labels < 2) return null
            if (!LinkAscii.isLetter(lower[lastLabelStart])) return null
            return lower.decodeToString()
        }

        private fun isLabel(bytes: ByteArray, from: Int, to: Int): Boolean {
            if (to - from !in 1..63) return false
            for (i in from until to) {
                val b = bytes[i]
                if (!(LinkAscii.isLetter(b) || LinkAscii.isDigit(b) || b == LinkAscii.HYPHEN)) return false
            }
            return bytes[from] != LinkAscii.HYPHEN && bytes[to - 1] != LinkAscii.HYPHEN
        }

        /** 1 to 65535, written without a leading zero; null for 443. */
        private fun port(bytes: ByteArray, from: Int, to: Int): Int? {
            val count = to - from
            if (count !in 1..5) throw AuthorityException(Failure.BAD_PORT)
            for (i in from until to) if (!LinkAscii.isDigit(bytes[i])) throw AuthorityException(Failure.BAD_PORT)
            if (bytes[from] == LinkAscii.ZERO) throw AuthorityException(Failure.BAD_PORT)
            val value = bytes.decodeToString(from, to).toInt()
            if (value !in 1..65535) throw AuthorityException(Failure.BAD_PORT)
            return if (value == 443) null else value
        }
    }
}
