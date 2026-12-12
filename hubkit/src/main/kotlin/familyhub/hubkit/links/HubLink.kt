package familyhub.hubkit.links

import familyhub.hubkit.client.HubOrigin

/**
 * A link that brings a hub into the app: the one parser of the gatekeeper's `docs/NATIVE.md` ("One parser in the
 * app"). The app's own URL scheme, QR codes and pasted text all go through it.
 *
 * Two forms are accepted:
 *
 * - `https://<host>[:port]/join#…t=<token>`: an invite, a device link or a recovery link. `https` only, no userinfo,
 *   the path exactly `/join`; the fragment's `&`-separated pairs hold `t`, exactly once, with 43 base64url
 *   characters. A query is ignored. Gives the hub's origin and the token.
 * - `<scheme>://open?hub=<https origin>[&kind=invite|device|recovery|connect]`, in the app's own scheme. Gives the
 *   hub's origin and a hint of the link's kind, **never a token**: any app can claim a custom scheme, so a `t` (and
 *   any other parameter, and the fragment) is ignored, never read. `hub` is `https://host[:port]` and nothing after
 *   it.
 *
 * Everything else is refused, the setup link (`/setup#t=`, web only) included. The input must be visible ASCII, and
 * the host follows [HubOrigin]'s one rule: a plain ASCII DNS name (nothing decoded, so a look-alike in another
 * script never parses, and one in punycode stays the `xn--` text it is), no IP address, no userinfo trick. The
 * origin given is always the host the link really points at, in canonical form (lowercase, no port 443); the app
 * shows it and asks before it saves a hub it does not know.
 *
 * Ported from `ios/HubKit/Sources/HubKit/Links/HubLink.swift` (family-hub v1.11.0).
 */
sealed class HubLink {
    /** The hub the link points at. */
    abstract val hub: HubOrigin

    /** The link's token: only a `/join` link has one. */
    abstract val token: Token?

    /** A one-time link (`/join#t=`): an invite, a device link or a recovery link. The kind comes from
     *  `POST /api/auth/token`. */
    data class Join(override val hub: HubOrigin, override val token: Token) : HubLink()

    /** An app link (`<scheme>://open?hub=…`): opens the hub; [kind] only picks the app's words. */
    data class Open(override val hub: HubOrigin, val kind: Kind?) : HubLink() {
        override val token: Token? get() = null
    }

    /** The kind hint of an app link. `connect` comes from the hub's pages after joining on the web and from the
     *  Passkeys page: the app connects through the hub's page (App connect), no link is pasted. */
    enum class Kind(val rawValue: String) {
        INVITE("invite"),
        DEVICE("device"),
        RECOVERY("recovery"),
        CONNECT("connect"),
        ;

        companion object {
            fun fromRawValue(value: String): Kind? = entries.firstOrNull { it.rawValue == value }
        }
    }

    /**
     * A one-time link's token: 43 base64url characters. A secret: [toString] is redacted, so printing a link never
     * shows it; send [value] only to `POST /api/auth/token` and `register/begin`.
     */
    class Token internal constructor(
        /** The token as the link carried it. */
        val value: String,
    ) {
        override fun equals(other: Any?): Boolean = other is Token && other.value == value

        override fun hashCode(): Int = value.hashCode()

        override fun toString(): String = "HubLink.Token(redacted)"

        internal companion object {
            const val LENGTH = 43
        }
    }

    /** Why a text is not a hub link. */
    enum class ParseError {
        /** Not a link of either form: another scheme, no `://`, empty. */
        UNSUPPORTED,

        /** A character outside visible ASCII: a look-alike letter, a space, a control character. */
        INVALID_CHARACTERS,

        /** `http`, or an origin that is not `https`. */
        NOT_HTTPS,

        /** `user[:password]@` before the host. */
        USER_INFO,

        /** The host is not a plain ASCII DNS name (an IP address, a single label, an empty label, a trailing dot, a
         *  bad character, an escape). */
        BAD_HOST,

        /** The port is empty, not a number from 1 to 65535, or has a leading zero. */
        BAD_PORT,

        /** Something other than `https://host[:port]` where only an origin may be. */
        NOT_AN_ORIGIN,

        /** An https link whose path is not exactly `/join`. */
        WRONG_PATH,

        /** A `/join` link without `t` in its fragment. */
        MISSING_TOKEN,

        /** `t` is not 43 base64url characters, or appears twice. */
        BAD_TOKEN,

        /** An app link that is not `<scheme>://open?…`, or names `hub` twice. */
        BAD_APP_LINK,

        /** An app link without `hub`. */
        MISSING_HUB,

        /** An app link whose `kind` is not `invite`, `device`, `recovery` or `connect`, or appears twice. */
        BAD_KIND,
    }

    /** Thrown by [parse] and [origin]: [error] says why the text is not a hub link. */
    class ParseException(val error: ParseError) : Exception(error.name)

    companion object {
        private val SEPARATOR = "://".encodeToByteArray()

        /**
         * Parses a link the system handed to the app (the app's own scheme), a QR code's payload or pasted text.
         * Surrounding white space is ignored.
         *
         * @param appScheme the app's custom URL scheme, without `://` (Family Hub's is `familyhub`).
         * @throws ParseException when the text is not a hub link.
         */
        fun parse(text: String, appScheme: String): HubLink {
            val bytes = LinkAscii.trimmedWhitespaceAndNewlines(text).encodeToByteArray()
            if (bytes.isEmpty()) fail(ParseError.UNSUPPORTED)
            if (!bytes.all(LinkAscii::isVisible)) fail(ParseError.INVALID_CHARACTERS)
            val colon = bytes.indexOf(LinkAscii.COLON)
            if (colon < 0) fail(ParseError.UNSUPPORTED)
            val scheme = LinkAscii.lowercased(bytes, 0, colon)
            val afterScheme = colon + 1
            if (!(afterScheme + 2 <= bytes.size && bytes[afterScheme] == LinkAscii.SLASH &&
                    bytes[afterScheme + 1] == LinkAscii.SLASH)
            ) {
                fail(ParseError.UNSUPPORTED)
            }
            val rest = afterScheme + 2
            return when (scheme) {
                "https" -> parseJoin(bytes, rest)
                "http" -> fail(ParseError.NOT_HTTPS)
                normalizedAppScheme(appScheme) -> parseOpen(bytes, rest)
                else -> fail(ParseError.UNSUPPORTED)
            }
        }

        /**
         * Parses an origin strictly: `https://host[:port]` and nothing more (no path, not even `/`, no query,
         * fragment or userinfo), the host as [HubOrigin] reads it. The scheme and host may be in any case; the result
         * is canonical.
         *
         * @throws ParseException when the text is not such an origin.
         */
        fun origin(text: String): HubOrigin {
            val bytes = text.encodeToByteArray()
            if (!bytes.all(LinkAscii::isVisible)) fail(ParseError.INVALID_CHARACTERS)
            val separator = LinkAscii.indexOf(bytes, SEPARATOR)
            if (separator < 0) fail(ParseError.NOT_AN_ORIGIN)
            when (LinkAscii.lowercased(bytes, 0, separator)) {
                "https" -> Unit
                "http" -> fail(ParseError.NOT_HTTPS)
                else -> fail(ParseError.NOT_AN_ORIGIN)
            }
            val authority = separator + SEPARATOR.size
            if (LinkAscii.indexOf(bytes, authority, bytes.size, LinkAscii::endsAuthority) >= 0) {
                fail(ParseError.NOT_AN_ORIGIN)
            }
            return origin(bytes, authority, bytes.size)
        }

        /**
         * Whether [host] is a hub host as [HubOrigin] accepts it, already in canonical form: lowercase ASCII, two or
         * more labels of letters, digits and hyphens, 253 characters at most, no IP address, no trailing dot. An
         * internationalized label is only ever its `xn--…` form.
         */
        internal fun isDnsName(host: String): Boolean = HubOrigin.dnsName(host.encodeToByteArray()) == host

        private fun fail(error: ParseError): Nothing = throw ParseException(error)

        // The forms

        /** The app's scheme in lowercase, or null when it is not a valid custom scheme (RFC 3986's grammar; `http`
         *  and `https` are never an app's scheme). */
        private fun normalizedAppScheme(scheme: String): String? {
            val bytes = scheme.encodeToByteArray()
            if (bytes.isEmpty() || !LinkAscii.isLetter(bytes[0])) return null
            val allowed = bytes.all {
                LinkAscii.isLetter(it) || LinkAscii.isDigit(it) || it == PLUS || it == LinkAscii.HYPHEN ||
                    it == LinkAscii.DOT
            }
            if (!allowed) return null
            val lower = LinkAscii.lowercased(bytes)
            return if (lower == "http" || lower == "https") null else lower
        }

        private const val PLUS: Byte = 0x2B

        /** `host[:port]/join[?query]#fragment`, from `bytes[rest]` after `https://`. */
        private fun parseJoin(bytes: ByteArray, rest: Int): HubLink {
            val end = bytes.size
            val authorityEnd = LinkAscii.indexOf(bytes, rest, end, LinkAscii::endsAuthority).let { if (it < 0) end else it }
            val hub = origin(bytes, rest, authorityEnd)
            val pathEnd = LinkAscii.indexOf(bytes, authorityEnd, end, LinkAscii::endsPath).let { if (it < 0) end else it }
            if (!LinkAscii.equalsText(bytes, authorityEnd, pathEnd, "/join")) fail(ParseError.WRONG_PATH)
            val hash = LinkAscii.indexOf(bytes, pathEnd, end) { it == LinkAscii.HASH }
            if (hash < 0) fail(ParseError.MISSING_TOKEN)
            return Join(hub, token(bytes, hash + 1, end))
        }

        /** The `t` of a fragment's `&`-separated pairs in `bytes[from, to)`: exactly once, 43 base64url characters. */
        private fun token(bytes: ByteArray, from: Int, to: Int): Token {
            var found: Token? = null
            for ((start, stop) in pairs(bytes, from, to)) {
                val equals = LinkAscii.indexOf(bytes, start, stop) { it == LinkAscii.EQUALS }
                val nameEnd = if (equals < 0) stop else equals
                if (!LinkAscii.equalsText(bytes, start, nameEnd, "t")) continue
                if (found != null) fail(ParseError.BAD_TOKEN)
                val valueStart = if (equals < 0) stop else equals + 1
                val valueOk = stop - valueStart == Token.LENGTH &&
                    (valueStart until stop).all { LinkAscii.isBase64Url(bytes[it]) }
                if (!valueOk) fail(ParseError.BAD_TOKEN)
                found = Token(bytes.decodeToString(valueStart, stop))
            }
            return found ?: fail(ParseError.MISSING_TOKEN)
        }

        /** `open?query[#fragment]`, from `bytes[rest]` after `<scheme>://`. Only `hub` and `kind` are read. */
        private fun parseOpen(bytes: ByteArray, rest: Int): HubLink {
            val end = bytes.size
            val authorityEnd = LinkAscii.indexOf(bytes, rest, end, LinkAscii::endsAuthority).let { if (it < 0) end else it }
            if (LinkAscii.lowercased(bytes, rest, authorityEnd) != "open") fail(ParseError.BAD_APP_LINK)
            if (authorityEnd >= end || bytes[authorityEnd] == LinkAscii.HASH) fail(ParseError.MISSING_HUB)
            if (bytes[authorityEnd] != LinkAscii.QUESTION) fail(ParseError.BAD_APP_LINK)
            val query = authorityEnd + 1
            val queryEnd = LinkAscii.indexOf(bytes, query, end) { it == LinkAscii.HASH }.let { if (it < 0) end else it }

            var hub: HubOrigin? = null
            var kind: Kind? = null
            var sawKind = false
            for ((start, stop) in pairs(bytes, query, queryEnd)) {
                val equals = LinkAscii.indexOf(bytes, start, stop) { it == LinkAscii.EQUALS }
                val name = bytes.decodeToString(start, if (equals < 0) stop else equals)
                val rawStart = if (equals < 0) stop else equals + 1
                when (name) {
                    "hub" -> {
                        if (hub != null) fail(ParseError.BAD_APP_LINK)
                        val value = LinkAscii.percentDecoded(bytes, rawStart, stop) ?: fail(ParseError.NOT_AN_ORIGIN)
                        hub = origin(value)
                    }
                    "kind" -> {
                        if (sawKind) fail(ParseError.BAD_KIND)
                        sawKind = true
                        val value = LinkAscii.percentDecoded(bytes, rawStart, stop)
                        kind = value?.let(Kind::fromRawValue) ?: fail(ParseError.BAD_KIND)
                    }
                    else -> continue // `t` and anything else: ignored, never read
                }
            }
            return Open(hub ?: fail(ParseError.MISSING_HUB), kind)
        }

        /** The non-empty `&`-separated pieces of `bytes[from, to)`, as `[start, stop)` pairs (Swift's `split`). */
        private fun pairs(bytes: ByteArray, from: Int, to: Int): List<Pair<Int, Int>> {
            val out = mutableListOf<Pair<Int, Int>>()
            var start = from
            for (i in from..to) {
                if (i < to && bytes[i] != LinkAscii.AMPERSAND) continue
                if (i > start) out += start to i
                start = i + 1
            }
            return out
        }

        // Origins

        /** `host[:port]` in `bytes[from, to)`, nothing else. The rule is [HubOrigin]'s; this only names why it said
         *  no. */
        private fun origin(bytes: ByteArray, from: Int, to: Int): HubOrigin = try {
            HubOrigin.fromAuthority(bytes, from, to)
        } catch (e: HubOrigin.AuthorityException) {
            fail(
                when (e.failure) {
                    HubOrigin.Failure.USER_INFO -> ParseError.USER_INFO
                    HubOrigin.Failure.BAD_HOST -> ParseError.BAD_HOST
                    HubOrigin.Failure.BAD_PORT -> ParseError.BAD_PORT
                },
            )
        }
    }
}
