package familyhub.hubkit.discovery

/**
 * `GET /.well-known/family-hub`: the hub's public description for its app (`gk:docs/NATIVE.md`, "Discovery";
 * `fh:ios/HubKit/Sources/HubKit/Discovery/Discovery.swift`). Wire names are in each field's comment; the JSON reading
 * and the verdict (hub too old, app too old, not allowed) come with the discovery task.
 */
data class DiscoveryDocument(
    /** The product's name, "Family Hub". */
    val name: String,
    /** The server's release: shown, never compared. */
    val version: String,
    /** `api_level`: the level of the hub's own API for apps. */
    val apiLevel: Int,
    val gatekeeper: Gatekeeper,
    /** `app`: the app-link settings, or null when the operator set none. */
    val app: AppLinks? = null,
    /** The hub sends pushes. A missing key is false. */
    val push: Boolean = false,
    /** `watch_alerts`: an Apple Watch's own alert token (iOS only). A missing key is false. */
    val watchAlerts: Boolean = false,
    /** `tab_pins`: the hub keeps a per-person pin for each module tab. A missing key is false. */
    val tabPins: Boolean = false,
    /** The hub takes device keys and sends confirmations. A missing key is false. */
    val confirm: Boolean = false,
) {
    /** The gatekeeper's part. */
    data class Gatekeeper(
        /** `native_level`: the level of the native contract. */
        val nativeLevel: Int,
        /** `public_url`: the origin the app talks to and writes into `clientDataJSON`. */
        val publicUrl: String,
        /** `rp_id`: the WebAuthn RP ID. */
        val rpId: String,
        /** `csrf_header`: the header every write sends with `1`. */
        val csrfHeader: String,
        /** `session_scheme`: "Session". */
        val sessionScheme: String = "Session",
        /** `native_sessions`: without it the app is not allowed here. */
        val nativeSessions: Boolean,
        /** `device_links`: "Connect a device" is on. */
        val deviceLinks: Boolean,
        /** "Restore access" is on. */
        val recovery: Boolean,
        /** `app_connect`: a missing key is off. */
        val appConnect: Boolean = false,
        /** `app_attest`: a missing key is off. */
        val appAttest: Boolean = false,
    )

    /** The app-link settings. */
    data class AppLinks(
        /** The custom scheme, without `://`. */
        val scheme: String?,
        /** `app_store_url`. */
        val appStoreUrl: String?,
    )
}

/** What a fetch of the discovery document found, before any decision. */
sealed interface DiscoveryFetch {
    /** The document, decoded. */
    data class Document(val document: DiscoveryDocument) : DiscoveryFetch

    /** `404`: a hub from before the app existed. */
    data object Missing : DiscoveryFetch

    /** An answer that is not a discovery document. */
    data object NotAHub : DiscoveryFetch
}
