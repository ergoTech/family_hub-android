package familyhub.hubkit.discovery

import familyhub.hubkit.client.ClientIdentity
import familyhub.hubkit.client.HubError
import familyhub.hubkit.client.HubOrigin
import familyhub.hubkit.client.HubTransport
import okhttp3.OkHttpClient
import okhttp3.Request

/**
 * `GET /.well-known/family-hub`: the hub's public description for its app (`gk:docs/NATIVE.md`, "Discovery";
 * `fh:ios/HubKit/Sources/HubKit/Discovery/Discovery.swift`, family-hub v1.11.0; `tab_pages` and
 * `form_fields` from v1.16.0). Wire names are in each field's
 * comment; [Discovery.parse] reads the JSON.
 */
data class DiscoveryDocument(
    /** The product's name, "Family Hub". */
    val name: String,
    /** The server's release: shown, never compared. */
    val version: String,
    /** `api_level`: the level of the hub's own API for apps; grows only on a change that breaks an existing app. */
    val apiLevel: Int,
    val gatekeeper: Gatekeeper,
    /** `app`: the app-link settings, or null when the operator set none. */
    val app: AppLinks? = null,
    /** The hub sends pushes (`docs/PUSH.md`): offer notifications and calls only then. A missing key is false. */
    val push: Boolean = false,
    /** `watch_alerts`: an Apple Watch's own alert token (iOS only). A missing key is false. */
    val watchAlerts: Boolean = false,
    /** `tab_pins`: the hub keeps a per-person pin for each module tab. A missing key is false. */
    val tabPins: Boolean = false,
    /** The hub takes device keys and sends confirmations (`docs/PUSH.md`). A missing key is false. */
    val confirm: Boolean = false,
    /** `tab_pages`: the hub serves a row's own page (`docs/CONTRACT.md`, "Tabs"). A missing key is false. */
    val tabPages: Boolean = false,
    /**
     * `form_fields`: the form field types this hub validates beyond the setup form's own (`docs/CONTRACT.md`,
     * "Forms"), with any name this app does not know kept as is. Empty from an older hub.
     */
    val formFields: List<String> = emptyList(),
    /** The hub serves modules' live screens (`docs/CONTRACT.md`, "Live sessions"; v1.18.0). A missing key is false. */
    val live: Boolean = false,
    /**
     * The hub takes an Android phone's `fcm_token` and pushes to it (`docs/PUSH.md`, "Android"; v1.22.0): the app sends
     * one only then. A missing key is false.
     */
    val fcm: Boolean = false,
) {
    /** The gatekeeper's part. */
    data class Gatekeeper(
        /** `native_level`: the level of the native contract; grows only on a change that breaks an existing app. */
        val nativeLevel: Int,
        /** `public_url`: the origin the app talks to and writes into `clientDataJSON`. */
        val publicUrl: String,
        /** `rp_id`: the WebAuthn RP ID. */
        val rpId: String,
        /** `csrf_header`: the header every write sends with `1`. */
        val csrfHeader: String,
        /** `session_scheme`: "Session". */
        val sessionScheme: String = "Session",
        /** `native_sessions`: the native session transport is on; without it the app is not allowed here. */
        val nativeSessions: Boolean,
        /** `device_links`: "Connect a device" is on. */
        val deviceLinks: Boolean,
        /** `recovery`: "Restore access" is on. */
        val recovery: Boolean,
        /** `app_connect`: "Connect the app" through the hub's own page is on. A missing key is off. */
        val appConnect: Boolean = false,
        /** `app_attest`: the exchange of App Connect needs an Apple App Attest attestation. A missing key is off. */
        val appAttest: Boolean = false,
        /**
         * `android_key_attestation`: the exchange of App Connect takes an Android Key Attestation, and refuses an app
         * that sends no attestation at all. A missing key is off.
         */
        val androidKeyAttestation: Boolean = false,
    ) {
        /**
         * Whether this app can use App Connect on this hub: where the exchange takes an Android Key Attestation, whatever
         * it wants of iPhones, or wants no attestation at all. An Android app cannot make the Apple attestation that
         * `app_attest: true` alone demands. On such a hub the app connects through a device link, an invite, a recovery
         * link or its own key: none of them asks for an attestation (`gk:docs/NATIVE.md`, "App connect").
         */
        val appConnectAvailable: Boolean get() = appConnect && (androidKeyAttestation || !appAttest)

        /**
         * Whether a one-time link may be opened on this hub's page (`/join`), which uses it up before the exchange: only
         * where the exchange wants no attestation. A phone whose attestation the hub refuses would lose the link there,
         * and links are its only way in; redeemed by the app itself, a link needs no attestation.
         */
        val appConnectTakesLinks: Boolean get() = appConnectAvailable && !androidKeyAttestation
    }

    /** The app-link settings. */
    data class AppLinks(
        /** `scheme`: the custom scheme, without `://`. */
        val scheme: String?,
        /** `app_store_url`. */
        val appStoreUrl: String?,
    )

    /** The hub's origin (`gatekeeper.public_url`), null when it is not an https origin. */
    val origin: HubOrigin? get() = HubOrigin.parse(gatekeeper.publicUrl)
}

/** What the app knows: the API and native levels it was built for. */
data class DiscoveryRequirements(
    /** The lowest `api_level` the app works with. */
    val minApiLevel: Int = 1,
    /** The highest `api_level` the app knows. */
    val maxApiLevel: Int = 1,
    /** The lowest `gatekeeper.native_level` the app works with. */
    val minNativeLevel: Int = 1,
    /** The highest `gatekeeper.native_level` the app knows. */
    val maxNativeLevel: Int = 1,
) {
    companion object {
        /** This HubKit: API level 1, native level 1. */
        val Current = DiscoveryRequirements()
    }
}

/** What a fetch of the discovery document found, before any decision. */
sealed interface DiscoveryFetch {
    /** The document, decoded. */
    data class Document(val document: DiscoveryDocument) : DiscoveryFetch

    /** `404`: a hub from before the app existed. */
    data object Missing : DiscoveryFetch

    /** An answer that is not a discovery document: not JSON, or JSON of another shape. */
    data object NotAHub : DiscoveryFetch
}

/** The app's decision about a hub, from its discovery document (`gk:docs/NATIVE.md`, "Discovery"). */
sealed interface DiscoveryVerdict {
    /** The document, for the verdicts that have one. */
    val document: DiscoveryDocument?

    /** Go on: sign in or redeem the link. */
    data class Ok(override val document: DiscoveryDocument) : DiscoveryVerdict

    /** The hub is older than the app: no document (`404`), or a level below the app's minimum. */
    data class HubTooOld(override val document: DiscoveryDocument?) : DiscoveryVerdict

    /**
     * The app is older than the hub: a level above the highest the app knows (the hub made a change that breaks this
     * app). The app sends the person to the store (`app.app_store_url`).
     */
    data class AppTooOld(override val document: DiscoveryDocument) : DiscoveryVerdict

    /** The hub does not let native apps in (`native_sessions` false). */
    data class NotAllowed(override val document: DiscoveryDocument) : DiscoveryVerdict

    /** The document's `public_url` is not the origin the link came from: refused. */
    data class OriginMismatch(val expected: HubOrigin, val found: String) : DiscoveryVerdict {
        override val document: DiscoveryDocument? get() = null
    }

    /**
     * Not a Family Hub: the answer is not a discovery document, or an unusable one (no https `public_url`, another
     * session scheme, no CSRF header name, an `rp_id` that is neither the hub's host nor a parent domain of it).
     */
    data object NotAHub : DiscoveryVerdict {
        override val document: DiscoveryDocument? get() = null
    }
}

/** The discovery check: the fetch (no session, no cookies), reading the document and the decision. */
object Discovery {
    /** The document's path. */
    const val PATH = "/.well-known/family-hub"

    /**
     * Decides about a fetched document, for a hub reached through [linkOrigin] (the origin of the link, QR code or
     * saved hub the app came from). The order: not a hub; origin mismatch; hub too old; app too old; not allowed.
     * A hub too old and too new at once (a level below and another above) counts as too old.
     */
    fun verdict(
        fetch: DiscoveryFetch,
        linkOrigin: HubOrigin,
        requirements: DiscoveryRequirements = DiscoveryRequirements.Current,
    ): DiscoveryVerdict {
        val document = when (fetch) {
            DiscoveryFetch.Missing -> return DiscoveryVerdict.HubTooOld(null)
            DiscoveryFetch.NotAHub -> return DiscoveryVerdict.NotAHub
            is DiscoveryFetch.Document -> fetch.document
        }
        val gatekeeper = document.gatekeeper
        // The RP ID must be the hub's own host or a parent domain of it: a hub cannot name another site's domain.
        val origin = document.origin
        if (origin == null || gatekeeper.sessionScheme != "Session" || !isHeaderName(gatekeeper.csrfHeader) ||
            !origin.allows(gatekeeper.rpId)
        ) {
            return DiscoveryVerdict.NotAHub
        }
        if (origin != linkOrigin) return DiscoveryVerdict.OriginMismatch(expected = linkOrigin, found = gatekeeper.publicUrl)
        if (document.apiLevel < requirements.minApiLevel || gatekeeper.nativeLevel < requirements.minNativeLevel) {
            return DiscoveryVerdict.HubTooOld(document)
        }
        if (document.apiLevel > requirements.maxApiLevel || gatekeeper.nativeLevel > requirements.maxNativeLevel) {
            return DiscoveryVerdict.AppTooOld(document)
        }
        if (!gatekeeper.nativeSessions) return DiscoveryVerdict.NotAllowed(document)
        return DiscoveryVerdict.Ok(document)
    }

    /**
     * Fetches `<origin>/.well-known/family-hub` (`Discovery.fetch` in `Discovery.swift`): `GET` with `Accept` and the
     * app's `User-Agent`, and no session. A `404` is [DiscoveryFetch.Missing], whatever its body; a `2xx` that is not
     * JSON, or not a document, is [DiscoveryFetch.NotAHub]; no answer, a redirect, a proxy's page or any other status
     * throws [HubError] (`offline`, `unreachable`, or the hub's code).
     *
     * @param http the base OkHttp client; cookies, caching and redirects are switched off on a copy.
     * @param isOnline whether the device has a network, asked when the request fails.
     */
    suspend fun fetch(
        origin: HubOrigin,
        identity: ClientIdentity,
        http: OkHttpClient = HubTransport.defaultClient,
        isOnline: () -> Boolean = { true },
    ): DiscoveryFetch {
        val request = Request.Builder()
            .url(origin.string + PATH)
            .get()
            .header("Accept", "application/json")
            .header("User-Agent", identity.userAgent)
            .build()
        val answer = HubTransport.send(HubTransport.hardened(http), request, isOnline)
        if (answer.status == 404) return DiscoveryFetch.Missing
        if (answer.status !in 200..299) throw HubTransport.error(answer)
        if (!HubTransport.isJson(answer.headers)) return DiscoveryFetch.NotAHub
        return read(answer.body)
    }

    /** Fetches and decides in one step, for a hub reached through [linkOrigin]. */
    suspend fun check(
        linkOrigin: HubOrigin,
        identity: ClientIdentity,
        requirements: DiscoveryRequirements = DiscoveryRequirements.Current,
        http: OkHttpClient = HubTransport.defaultClient,
        isOnline: () -> Boolean = { true },
    ): DiscoveryVerdict = verdict(fetch(linkOrigin, identity, http, isOnline), linkOrigin, requirements)

    /**
     * The body of a `2xx` JSON answer as a [DiscoveryFetch]: the document, or [DiscoveryFetch.NotAHub] when the bytes
     * are not UTF-8 JSON of the document's shape.
     */
    fun read(body: ByteArray): DiscoveryFetch = parse(body)?.let(DiscoveryFetch::Document) ?: DiscoveryFetch.NotAHub

    /**
     * Reads a discovery document from JSON, or null when the text is not JSON or not of the document's shape:
     * a required key (`name`, `version`, `api_level`, `gatekeeper` and its `native_level`, `public_url`, `rp_id`,
     * `csrf_header`, `session_scheme`) is missing or has another type. An optional key that is missing or `null`
     * takes its default (false for the flags); one of another type makes the whole text unreadable, except
     * `form_fields`, which is then empty (as in `Discovery.swift`). Unknown keys are ignored.
     */
    fun parse(json: String): DiscoveryDocument? = DiscoveryJson.parse(json)

    /** [parse] of UTF-8 bytes; bytes that are not valid UTF-8 are not a document. */
    fun parse(body: ByteArray): DiscoveryDocument? = DiscoveryJson.parse(body)

    /** An HTTP header name (RFC 9110 token), 1 to 64 ASCII characters. */
    internal fun isHeaderName(name: String): Boolean =
        name.length in 1..64 && name.all { it in 'a'..'z' || it in 'A'..'Z' || it in '0'..'9' || it in TOKEN_MARKS }

    private const val TOKEN_MARKS = "!#$%&'*+-.^_`|~"
}
