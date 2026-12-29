package familyhub.hubkit.confirm

import familyhub.hubkit.client.HubJson
import java.time.Instant

// The parts of a confirmation the phone hashes and signs (docs/CONTRACT.md "Confirmations"). Every string is kept
// exactly as it came: the phone hashes it as written. ConfirmJson.kt reads them from the hub's JSON.
//
// Ported from ios/HubKit/Sources/HubKit/Confirm/ConfirmModels.swift (family-hub v1.23.0).

/** What the phone answers; [wire] is the decision as the contract writes it. */
enum class ConfirmDecision(val wire: String) {
    APPROVED("approved"),
    DENIED("denied"),
    FAILED("failed"),
}

/** Why the phone answers `denied` or `failed` on its own; [wire] is the reason as the contract writes it. */
enum class ConfirmReason(val wire: String) {
    /** The person did not trust the new receiver. */
    UNTRUSTED("untrusted"),

    /** The phone pinned another identity key for this receiver id. */
    RECEIVER_CHANGED("receiver_changed"),

    /** The receiver's short-lived key is expired, lives too long or is not signed by its identity. */
    RECEIVER_KEY("receiver_key"),

    /** The bundle did not open: not made by this phone, or for something else. */
    OPEN("open"),

    /** `expect` does not hold. */
    MISMATCH("mismatch"),

    /** The envelope or the minted bundle is above its limit. */
    TOO_LARGE("too_large"),

    /** A mint: no value fits its rules, or it breaks the phone's own checks. */
    RULES("rules"),
}

/** The receiver of an envelope (`bundle.receiver`). */
data class ConfirmReceiver(
    val id: String,
    val name: String,
    /** The long-term ECDSA P-256 key, base64url of 65 bytes. */
    val identity: String,
    /** The short-lived P-256 key agreement key for this use, base64url of 65 bytes. */
    val key: String,
    /** When [key] expires, Unix seconds. */
    val keyExp: Long,
    /** The module's nonce for [key]; "" when it gave none. */
    val keyNonce: String = "",
    /** [identity]'s signature over [ConfirmCrypto.receiverKeyStatement], base64url of 64 bytes. */
    val keySig: String,
)

/** The bundle a confirmation names (`bundle`): what the phone opens after the approval, and what it does with it. */
data class ConfirmBundleRef(
    /** The module form whose submission the bundle is. */
    val form: String,
    /** `dsealed.v2.<kid>.<ciphertext>.<signature>`, exactly as the phone sealed and signed it. */
    val value: String,
    /** Text field key → the value the bundle must carry bound in. */
    val expect: Map<String, String> = emptyMap(),
    val receiver: ConfirmReceiver? = null,
    /** The module's own, with a receiver only: the phone copies it into the envelope. */
    val context: String = "",
    /** Instead of a receiver: how many seconds the phone shows the values; 0 with a receiver. */
    val show: Int = 0,
)

/**
 * A receiver's identity key to pin, with no values (`trust`): the module pairs one of its receivers (docs/CONTRACT.md
 * "Pairing a receiver"). The answer to it carries no envelope. [ConfirmCrypto.checkTrust] checks it.
 */
data class ConfirmTrust(
    val id: String,
    val name: String,
    /** The long-term ECDSA P-256 key, base64url of 65 bytes. */
    val identity: String,
) {
    companion object {
        /** What a registration lists under `confirm_features` when the app can pair a receiver. */
        const val FEATURE = "trust"
    }
}

/** A module's confirmation exactly as the hub took it (`item`): what the phone shows and hashes. */
data class ConfirmItem(
    /** The module's id of it (`vault:lr_7`); the hub's notification id is only the route's. */
    val id: String,
    val account: String,
    val person: String,
    val title: String,
    val lines: List<String> = emptyList(),
    val code: String,
    /** `device` or `any`. */
    val requires: String,
    /** RFC 3339, as the module wrote it. */
    val createdAt: String,
    val expiresAt: String,
    val bundle: ConfirmBundleRef? = null,
    /** A receiver to pin: only with `requires: device`, never with a bundle. */
    val trust: ConfirmTrust? = null,
    /** Values for the phone to make: only with `requires: device`, never with a bundle or a trust. */
    val mint: ConfirmMint? = null,
    /** `confirm`: any other kind of item is none this phone decides. */
    val kind: String = KIND,
) {
    /** When it expires; null when `expires_at` is not RFC 3339. */
    val expires: Instant? get() = HubJson.parseTime(expiresAt)

    /** When the module wrote it; null when `created_at` is not RFC 3339. */
    val created: Instant? get() = HubJson.parseTime(createdAt)

    companion object {
        const val KIND = "confirm"
    }
}

/**
 * A confirmation as the phone reads it before it shows anything: by the push's capability (`GET confirms/{id}?cap=`), or
 * by the session for one of its devices (`GET /api/me/confirms/{id}?device=`), which adds that device's [cap]. Once it is
 * settled only [state] is there.
 */
class ConfirmDocument(
    /** `open`, or how it ended: `approved`, `denied`, `failed`, `expired`, `no_devices`. */
    val state: String,
    /** The hub's public URL, as hashed. */
    val hub: String? = null,
    /** The hub's notification id. */
    val id: String? = null,
    val module: String? = null,
    /** The hub's name of the module. */
    val moduleName: String? = null,
    val item: ConfirmItem? = null,
    /** The device's capability, from the session route only. Never log it. */
    val cap: String? = null,
) {
    val isOpen: Boolean get() = state == "open"

    /** Never prints the capability or the item. */
    override fun toString(): String = "ConfirmDocument($state, $id, $module)"
}

/** What the phone answers (`POST confirms/{id}/answer`). A denial it needs no key for has no [deviceKey] and [sig]. */
class ConfirmAnswerBody(
    val cap: String,
    val device: String,
    val decision: ConfirmDecision,
    /** "" without one. */
    val reason: String = "",
    /** Unix milliseconds of the phone's clock. */
    val decidedAt: Long,
    /** The signing key's id. */
    val deviceKey: String? = null,
    /** The values for the receiver. */
    val envelope: String? = null,
    /** The bundle a mint made. */
    val bundle: String? = null,
    /** The signature over [ConfirmCrypto.decisionStatement], base64url of `r || s`. */
    val sig: String? = null,
) {
    val isSigned: Boolean get() = sig != null

    /** Never prints the capability, the envelope or the bundle. */
    override fun toString(): String = "ConfirmAnswerBody(${decision.wire}, reason $reason, device $device, " +
        "signed: $isSigned, envelope: ${envelope != null}, bundle: ${bundle != null})"
}

/**
 * One of the viewer's open confirmations (`GET /api/me/confirms`, docs/PUSH.md "Session routes"): what the banner shows.
 * Every string is as the hub sent it; a key the hub left out reads as empty.
 */
data class PendingConfirm(
    /** The hub's notification id. */
    val id: String,
    val module: String,
    /** The hub's label of the module, ending with its id (`Vault · vault`); see [moduleLabel]. */
    val moduleName: String,
    val title: String,
    val lines: List<String> = emptyList(),
    val code: String,
    /** `device` or `any`. */
    val requires: String,
    val createdAt: String,
    val expiresAt: String,
    /** The web app may approve it (`requires: any` and no bundle). */
    val web: Boolean = false,
    /** With a bundle for a receiver, or the receiver a trust confirmation pairs. */
    val receiver: Receiver? = null,
) {
    /** The receiver a bundle is for, or the one a pairing pins: its name and its identity key's fingerprint. */
    data class Receiver(val name: String, val fingerprint: String)

    /**
     * This app may approve it through its session, with a step-up. False for one that only a device with keys approves
     * (`requires: device`, a bundle, a pairing): here it can only be denied.
     */
    val approvable: Boolean get() = web && requires == "any"

    /** When it expires; null when `expires_at` is not RFC 3339. */
    val expires: Instant? get() = HubJson.parseTime(expiresAt)

    /** When the module wrote it; null when `created_at` is not RFC 3339. */
    val created: Instant? get() = HubJson.parseTime(createdAt)

    /** How the app names the module wherever a confirmation shows: `Vault · vault`. */
    val moduleLabel: String get() = ConfirmFormat.moduleLabel(moduleName, module)
}
