package familyhub.hubkit.client

/**
 * What the app says about itself in its User-Agent, which the hub turns into a session's label ("Family Hub AI on
 * Pixel 9"). NATIVE.md's grammar (`gk:docs/NATIVE.md` v0.9.0, "Kind and label"):
 * `<Product>/<version> (<model>; <system> <system version>)`. HubKit reads nothing from the device: the app passes
 * the values in (`:hubkit-android` reads `Build.MODEL` and `Build.VERSION.RELEASE`).
 *
 * Every part is cleaned to the grammar, so the header always matches the server's pattern ([SERVER_PATTERN]):
 * characters outside a part's set become `-` (`_` in the product), each part is cut to its length limit, and a part
 * that must start with a letter or digit gets one. Ported from `fh:ios/HubKit/Sources/HubKit/Client/ClientIdentity.swift`
 * (family-hub v1.11.0), with one fix: the server wants `<model>` and `<system> <system version>` to start with a
 * letter or digit, which the Swift cleaning does not ensure (a model in Cyrillic letters becomes "-----" there and the server
 * labels the session from its platform table instead).
 */
class ClientIdentity(
    product: String = FAMILY_HUB_PRODUCT,
    version: String,
    model: String,
    system: String = "Android",
    systemVersion: String,
) {
    /** The product name the hub knows the app by (`auth.App.Product`), "FamilyHub". */
    val product: String = clean(product, limit = 40, allowed = PRODUCT_CHARS, fallback = "App", replacement = '_')

    /** The app's version, e.g. "1.0.0". */
    val version: String = cleanVersion(version)

    /** The device model, e.g. "Pixel 9". */
    val model: String = cleanFree(model, fallback = "Android")

    /** The system's name, "Android". */
    val system: String = cleanFree(system, fallback = "Android")

    /** The system's version, e.g. "16". */
    val systemVersion: String = cleanFree(systemVersion, fallback = "0")

    /** The header's value, e.g. `FamilyHub/1.0.0 (Pixel 9; Android 16)`. */
    val userAgent: String get() = "$product/$version ($model; ${"$system $systemVersion".take(FREE_LIMIT)})"

    override fun equals(other: Any?): Boolean = other is ClientIdentity && other.userAgent == userAgent

    override fun hashCode(): Int = userAgent.hashCode()

    override fun toString(): String = userAgent

    companion object {
        /** The product name of the Family Hub app. */
        const val FAMILY_HUB_PRODUCT = "FamilyHub"

        /**
         * The server's pattern, verbatim from `gk:auth/sessions.go:28-29` (mcp-gatekeeper v0.9.0), the same as
         * `gk:docs/NATIVE.md` "Kind and label". The server matches it at the start of the User-Agent.
         */
        const val SERVER_PATTERN =
            "^([A-Za-z0-9][A-Za-z0-9._-]{0,39})/([0-9A-Za-z.+-]{1,20}) " +
                "\\(([A-Za-z0-9][A-Za-z0-9 .,_-]{0,39}); ([A-Za-z0-9][A-Za-z0-9 .,_-]{0,39})\\)"

        private const val FREE_LIMIT = 40
        private const val ALNUM = "ABCDEFGHIJKLMNOPQRSTUVWXYZabcdefghijklmnopqrstuvwxyz0123456789"
        private const val PRODUCT_CHARS = "$ALNUM._-"
        private const val VERSION_CHARS = "$ALNUM.+-"

        /** What the server accepts in `<model>`, `<system>` and `<system version>`. */
        private const val FREE_CHARS = "$ALNUM .,_-"

        private fun isAlnum(c: Char) = c in ALNUM

        /** Each code point outside [allowed] becomes [replacement]; cut to [limit]; a first character that is not a
         *  letter or digit gets an `A` before it. */
        private fun clean(s: String, limit: Int, allowed: String, fallback: String, replacement: Char): String {
            var out = mapCodePoints(s, allowed, replacement).take(limit)
            if (out.isNotEmpty() && !isAlnum(out[0])) out = ("A" + out).take(limit)
            return out.ifEmpty { fallback }
        }

        private fun cleanVersion(s: String): String = mapCodePoints(s, VERSION_CHARS, '-').take(20).ifEmpty { "0" }

        /**
         * A free part (model, system, its version): ASCII letters, digits, space, `.`, `,`, `_` and `-` only (any
         * other code point becomes `-`), without the leading characters that are not a letter or digit and without
         * trailing spaces, then cut to 40 characters.
         */
        private fun cleanFree(s: String, fallback: String): String {
            val mapped = mapCodePoints(s, FREE_CHARS, '-')
            val out = mapped.dropWhile { !isAlnum(it) }.trimEnd(' ').take(FREE_LIMIT)
            return out.ifEmpty { fallback }
        }

        private fun mapCodePoints(s: String, allowed: String, replacement: Char): String {
            val out = StringBuilder()
            var i = 0
            while (i < s.length) {
                val cp = s.codePointAt(i)
                out.append(if (cp < 0x80 && cp.toChar() in allowed) cp.toChar() else replacement)
                i += Character.charCount(cp)
            }
            return out.toString()
        }
    }
}
