package familyhub.hubkit.confirm

import familyhub.hubkit.client.HubJson
import java.time.Instant

// The parts of a confirmation the phone hashes and signs (docs/CONTRACT.md "Confirmations"). Every string is kept
// exactly as it came: the phone hashes it as written. Reading [ConfirmItem] and its parts from the hub's JSON is not
// here yet; [PendingConfirm], the banner's list entry, is read by [ConfirmJson].
//
// Ported from ios/HubKit/Sources/HubKit/Confirm/ConfirmModels.swift (family-hub v1.11.0; ConfirmTrust v1.16.0).

/** What the phone answers; [wire] is the decision as the contract writes it. */
enum class ConfirmDecision(val wire: String) {
    APPROVED("approved"),
    DENIED("denied"),
    FAILED("failed"),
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
)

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
)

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

    /** How the app names the module wherever a confirmation shows: `Vault · vault`. */
    val moduleLabel: String get() = ConfirmFormat.moduleLabel(moduleName, module)
}
