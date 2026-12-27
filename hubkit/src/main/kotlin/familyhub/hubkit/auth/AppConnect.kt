package familyhub.hubkit.auth

import familyhub.hubkit.client.HubOrigin
import familyhub.hubkit.client.InstantSerializer
import familyhub.hubkit.links.HubLink
import familyhub.hubkit.links.LinkAscii
import kotlinx.serialization.SerialName
import kotlinx.serialization.Serializable
import java.security.MessageDigest
import java.security.SecureRandom
import java.time.Instant

/**
 * App connect: the app opens the hub's own web page in a Custom Tab, the person signs in there with their own passkey,
 * and a one-time code comes back through the app's URL scheme (OAuth for native apps, RFC 8252, with PKCE, RFC 7636).
 * The code is worthless without the verifier that only this app run holds (`gk:docs/NATIVE.md` v0.13.0, "App connect").
 * Ported from `fh:ios/HubKit/Sources/HubKit/Auth/AppConnect.swift` (family-hub `8b0179f`).
 *
 * The steps, as the app runs them:
 * 1. [AppConnectPkce.make]: a verifier, its challenge and a state.
 * 2. [pageUrl]: the page the Custom Tab opens.
 * 3. [AppConnectCallback.read]: the page's answer, strictly parsed, its state and its issuer (the origin the page was
 *    opened on, RFC 9207) checked.
 * 4. `HubApi.exchangeAppConnect`: the code and the verifier for a device-link token, redeemed as any device link
 *    (`registerBegin`, then [AppAuthenticator.register] with the token as its grant).
 */
object AppConnect {
    /**
     * The page for a person who has an account: `<origin>/connect-app#c=<challenge>&s=<state>`. The values travel in the
     * fragment, so no proxy log or `Referer` holds them.
     */
    fun pageUrl(hub: HubOrigin, pkce: AppConnectPkce): String =
        "${hub.string}/connect-app#c=${pkce.challenge}&s=${pkce.state}"

    /**
     * The page for a one-time link (an invite, a device link or a recovery link) the app scanned or pasted:
     * `<origin>/join#t=<token>&c=<challenge>&s=<state>`. The hub is the link's own.
     */
    fun pageUrl(joining: HubLink.Join, pkce: AppConnectPkce): String =
        "${joining.hub.string}/join#t=${joining.token.value}&c=${pkce.challenge}&s=${pkce.state}"
}

/**
 * The PKCE values of one connect attempt. The verifier is a secret: it is in no description and goes only to
 * `HubApi.exchangeAppConnect`.
 */
class AppConnectPkce private constructor(
    /** 32 random bytes, base64url without padding (43 characters). */
    val verifier: String,
    /** 16 random bytes, base64url (22 characters): checked against the callback's. */
    val state: String,
) {
    /** `base64url(SHA-256(ASCII of the verifier))` (43 characters). */
    val challenge: String = challenge(verifier)

    override fun toString(): String = "AppConnectPkce(redacted)"

    companion object {
        /** Length of a verifier, a challenge and a code: 43 base64url characters. */
        const val VALUE_LENGTH = 43

        /** The lengths of a state the contract allows. */
        internal val STATE_LENGTH = 16..64

        private const val VERIFIER_BYTES = 32
        private const val STATE_BYTES = 16

        /** A new set. [random] answers that many random bytes; tests pass their own. */
        fun make(random: (count: Int) -> ByteArray = ::systemRandom): AppConnectPkce =
            AppConnectPkce(WebAuthnWire.base64Url(random(VERIFIER_BYTES)), WebAuthnWire.base64Url(random(STATE_BYTES)))

        /** A set from a known verifier (43 base64url characters) and state (16 to 64); null when either is malformed. */
        fun of(verifier: String, state: String): AppConnectPkce? =
            if (isBase64Url(verifier, VALUE_LENGTH..VALUE_LENGTH) && isBase64Url(state, STATE_LENGTH)) {
                AppConnectPkce(verifier, state)
            } else {
                null
            }

        /** RFC 7636 section 4.2, method `S256`: `base64url(SHA-256(ASCII(verifier)))`. */
        fun challenge(verifier: String): String =
            WebAuthnWire.base64Url(MessageDigest.getInstance("SHA-256").digest(verifier.encodeToByteArray()))

        /** Whether [text] is base64url characters only, as many of them as [length] allows. */
        fun isBase64Url(text: String, length: IntRange): Boolean {
            val bytes = text.encodeToByteArray()
            return bytes.size in length && bytes.all(LinkAscii::isBase64Url)
        }

        private fun systemRandom(count: Int): ByteArray = ByteArray(count).also(SecureRandom()::nextBytes)
    }
}

/**
 * What the page answers: `<scheme>://connect?code=<43>&state=<s>&iss=<origin>` or
 * `<scheme>://connect?error=cancelled&state=<s>&iss=<origin>`. Parsing is strict, and [read] checks the state and the
 * issuer in the same step.
 *
 * The issuer is the origin of the page that sent the callback (RFC 9207). A hostile hub can bounce the tab to the
 * person's real hub and wait for the real hub's code: without the issuer the app would hand that code and its verifier
 * to the hostile hub. The page says who it is from its own `window.location.origin`, and the app refuses a callback
 * that is not from the hub it opened.
 */
sealed interface AppConnectCallback {
    /** The origin the callback names as its issuer. */
    val issuer: HubOrigin

    /** The person approved: the one-time code, to exchange together with the verifier. */
    data class Approved(val code: Code, override val issuer: HubOrigin) : AppConnectCallback

    /** The person tapped «Cancel» on the page: go back quietly. */
    data class Cancelled(override val issuer: HubOrigin) : AppConnectCallback

    /**
     * A one-time code: 43 base64url characters. A secret: it is in no description; send [value] only to
     * `HubApi.exchangeAppConnect`.
     */
    class Code internal constructor(val value: String) {
        override fun equals(other: Any?): Boolean = other is Code && other.value == value

        override fun hashCode(): Int = value.hashCode()

        override fun toString(): String = "AppConnectCallback.Code(redacted)"
    }

    /** Why a callback is refused. */
    enum class ParseError {
        /** Not the app's scheme, not host `connect`, not an empty path, or with a fragment, user info or a port. */
        NOT_A_CONNECT_CALLBACK,

        /** Not exactly `code`, `state` and `iss`, or `error`, `state` and `iss`; or a name twice. */
        BAD_PARAMETERS,

        /** `code` is not 43 base64url characters. */
        BAD_CODE,

        /** `state` is not 16 to 64 base64url characters. */
        BAD_STATE,

        /** `iss` is not an `https` origin as [HubLink.origin] reads it (percent-encoded once). */
        BAD_ISSUER,

        /** `error` is something other than `cancelled`. */
        UNKNOWN_ERROR,

        /** The callback's state is not the one this attempt made: not ours, so nothing in it is used. */
        STATE_MISMATCH,

        /** The callback comes from another origin than the hub the page was opened on: nothing in it is used. */
        ISSUER_MISMATCH,
    }

    /** Thrown by [read] and [parse]. Its message is the [error]'s name: never a piece of the callback. */
    class ParseException(val error: ParseError) : Exception(error.name)

    /** A callback as it was written, before its state and issuer are checked ([parse]). */
    class Parsed internal constructor(val callback: AppConnectCallback, val state: String)

    companion object {
        private const val HOST = "connect"
        private val NAMES = setOf("code", "state", "error", "iss")

        /**
         * Reads the callback [url], then checks its state against [state] (the one this attempt made) and its issuer
         * against [issuer] (the hub the page was opened on), in this order: the shape, the state, the issuer. A refused
         * callback gives nothing to use.
         *
         * @param appScheme the app's custom URL scheme, without `://`.
         * @throws ParseException when the callback is refused.
         */
        fun read(url: String, appScheme: String, state: String, issuer: HubOrigin): AppConnectCallback {
            val parsed = parse(url, appScheme)
            // Compares every byte, wherever the first difference is.
            if (!MessageDigest.isEqual(parsed.state.encodeToByteArray(), state.encodeToByteArray())) fail(ParseError.STATE_MISMATCH)
            if (parsed.callback.issuer != issuer) fail(ParseError.ISSUER_MISMATCH)
            return parsed.callback
        }

        /**
         * Reads the callback [url] without a state or issuer check: the caller must check both ([read] does).
         *
         * @throws ParseException when the text is not a well-formed callback.
         */
        fun parse(url: String, appScheme: String): Parsed {
            val bytes = url.encodeToByteArray()
            val rest = afterScheme(bytes, appScheme)
            // Host `connect`, then `?`: no path, no fragment, no user info, no port.
            val hostEnd = LinkAscii.indexOf(bytes, rest, bytes.size, LinkAscii::endsAuthority)
            if (hostEnd < 0 || bytes[hostEnd] != LinkAscii.QUESTION || LinkAscii.lowercased(bytes, rest, hostEnd) != HOST) {
                fail(ParseError.NOT_A_CONNECT_CALLBACK)
            }
            // The text is visible ASCII from here on: a byte is a character.
            val query = bytes.decodeToString(hostEnd + 1, bytes.size)
            if ('#' in query || '?' in query) fail(ParseError.NOT_A_CONNECT_CALLBACK)

            val values = parameters(query)
            val state = values["state"] ?: fail(ParseError.BAD_PARAMETERS)
            val rawIssuer = values["iss"] ?: fail(ParseError.BAD_PARAMETERS)
            if (values.size != 3) fail(ParseError.BAD_PARAMETERS)
            if (!AppConnectPkce.isBase64Url(state, AppConnectPkce.STATE_LENGTH)) fail(ParseError.BAD_STATE)
            val issuer = issuer(rawIssuer)
            val code = values["code"]
            if (code != null) {
                if (!AppConnectPkce.isBase64Url(code, AppConnectPkce.VALUE_LENGTH..AppConnectPkce.VALUE_LENGTH)) fail(ParseError.BAD_CODE)
                return Parsed(Approved(Code(code), issuer), state)
            }
            if (values["error"] != "cancelled") fail(ParseError.UNKNOWN_ERROR)
            return Parsed(Cancelled(issuer), state)
        }

        /** Where `<appScheme>://` ends in [bytes], which must be visible ASCII all through. */
        private fun afterScheme(bytes: ByteArray, appScheme: String): Int {
            val colon = bytes.indexOf(LinkAscii.COLON)
            val rest = colon + 3
            val matches = appScheme.isNotEmpty() && bytes.all(LinkAscii::isVisible) && colon > 0 && rest <= bytes.size &&
                LinkAscii.lowercased(bytes, 0, colon) == appScheme.lowercase() &&
                bytes[colon + 1] == LinkAscii.SLASH && bytes[colon + 2] == LinkAscii.SLASH
            if (!matches) fail(ParseError.NOT_A_CONNECT_CALLBACK)
            return rest
        }

        /** The query's pairs: only the known names, each at most once, each with its `=`. */
        private fun parameters(query: String): Map<String, String> {
            val values = HashMap<String, String>()
            for (pair in query.split('&')) {
                val equals = pair.indexOf('=')
                if (equals < 0) fail(ParseError.BAD_PARAMETERS)
                val name = pair.substring(0, equals)
                if (name !in NAMES || name in values) fail(ParseError.BAD_PARAMETERS)
                values[name] = pair.substring(equals + 1)
            }
            return values
        }

        /** The page percent-encodes its origin once; the rest is [HubLink.origin]'s strict reading of it. */
        private fun issuer(raw: String): HubOrigin {
            val decoded = LinkAscii.percentDecoded(raw.encodeToByteArray()) ?: fail(ParseError.BAD_ISSUER)
            return try {
                HubLink.origin(decoded)
            } catch (_: HubLink.ParseException) {
                fail(ParseError.BAD_ISSUER)
            }
        }

        private fun fail(error: ParseError): Nothing = throw ParseException(error)
    }
}

/**
 * Marks what makes an [AppConnectToken]: only a hub's answer to the exchange may (`HubClient`, and `FakeHub` for its
 * own), since holding one is what lets a registration skip the owner's prompt.
 */
@RequiresOptIn("Only a hub's answer to the app connect exchange makes a grant.", RequiresOptIn.Level.ERROR)
@Retention(AnnotationRetention.BINARY)
@Target(AnnotationTarget.CONSTRUCTOR)
annotation class AppConnectExchangeAnswer

/**
 * The answer of `POST /api/auth/app-connect/token`: a device-link token, from the callback's code and the verifier.
 *
 * It is also the proof that a registration may skip the app's own prompt ([AppAuthenticator.register] with a grant):
 * the person used a passkey on the hub's page for exactly this token. So it is not serializable, and its constructor
 * is marked ([AppConnectExchangeAnswer]).
 */
class AppConnectToken @AppConnectExchangeAnswer constructor(
    /** The device-link token (43 base64url characters): redeem it as any device link. A secret. */
    val token: String,
    /** When the token stops working (10 minutes after the exchange). */
    val expiresAt: Instant,
) {
    override fun toString(): String = "AppConnectToken(redacted)"

    /** The hub's answer, as `HubClient` decodes it. */
    @Serializable
    internal class Wire(
        @SerialName("token") private val token: String,
        @SerialName("expires_at") @Serializable(with = InstantSerializer::class) private val expiresAt: Instant,
    ) {
        @OptIn(AppConnectExchangeAnswer::class)
        fun grant() = AppConnectToken(token, expiresAt)
    }
}
