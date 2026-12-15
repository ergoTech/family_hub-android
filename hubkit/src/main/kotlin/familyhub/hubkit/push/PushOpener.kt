package familyhub.hubkit.push

import familyhub.hubkit.client.HubOrigin
import familyhub.hubkit.links.LinkAscii
import familyhub.hubkit.links.UrlParts
import kotlinx.serialization.SerializationException
import java.time.Instant

/**
 * What opening a push and the device's own updates need of the device entry the app made for one person on one hub
 * (`fh:docs/PUSH.md`, "Devices" and "The device's own updates"). Refuses a malformed device id or a seal key of another
 * size.
 */
class PushDeviceEntry(
    /** `^[A-Za-z0-9_-]{16,64}$`, random per hub: the `r` of its pushes. */
    val deviceId: String,
    /** The hub. */
    val origin: HubOrigin,
    /** 32 random bytes: the key of the device's sealed payloads. Never log it. */
    val sealKey: ByteArray,
    /** The device's secret from its registration; null until then. Never log it. */
    val secret: String? = null,
) {
    init {
        require(isDeviceId(deviceId)) { "a malformed device id" }
        require(sealKey.size == PushSeal.KEY_BYTES) { "the seal key is not ${PushSeal.KEY_BYTES} bytes" }
    }

    /** The same entry with the secret the hub's registration answered (or none). */
    fun withSecret(secret: String?): PushDeviceEntry = PushDeviceEntry(deviceId, origin, sealKey, secret)

    /** Never prints the key or the secret. */
    override fun toString(): String =
        "PushDeviceEntry($deviceId, $origin, ${if (secret == null) "not registered" else "registered"})"

    companion object {
        /** Whether [text] is a device id the hub takes. */
        fun isDeviceId(text: String): Boolean =
            text.length in 16..64 && text.encodeToByteArray().all(LinkAscii::isBase64Url)
    }
}

/** Where the app finds its device entries when a push arrives. */
fun interface PushKeyStore {
    /**
     * The entry of a device id (a push's `r`), null when there is none.
     *
     * @throws PushKeyStoreException when the store cannot be read now. [PushOpener] takes any other exception the
     *   same way.
     */
    fun entry(deviceId: String): PushDeviceEntry?
}

/** The [PushKeyStore] cannot be read now; this says nothing about the entry. */
class PushKeyStoreException(message: String, cause: Throwable? = null) : Exception(message, cause)

/** Why a push did not open. Whatever the reason, the person still sees the app's own fallback words. */
sealed interface PushOpenError {
    /** `r` is not a device id, or `s` not standard base64 of at least a nonce and a tag. */
    data object Malformed : PushOpenError

    /** No device entry has the id `r` on this device. */
    data object UnknownDevice : PushOpenError

    /** The key store failed while looking the entry up. */
    data object KeyStore : PushOpenError

    /** The AEAD refused the bytes: another key, another app or device, or a changed byte. */
    data object CannotOpen : PushOpenError

    /** The plaintext is not the payload's JSON. */
    data object NotJson : PushOpenError

    /** `v` is not [PushPayload.VERSION]. */
    data class UnsupportedVersion(val version: Int) : PushOpenError

    /** `hub` is not the hub of the device entry `r`. */
    data object WrongHub : PushOpenError

    /** A field of a call or a confirmation is missing or malformed, or an alert carries one. */
    data object BadCall : PushOpenError

    /** `api` is not `hub` + `/api/notify/public/v1`. */
    data object WrongApi : PushOpenError

    /** `url` is not an https URL a hub may send. */
    data object BadUrl : PushOpenError
}

/** Thrown by [PushOpener] and [PushSeal.open]; [error] says why. */
class PushOpenException(val error: PushOpenError, cause: Throwable? = null) : Exception(error.toString(), cause)

/** A push opened and checked. */
@ConsistentCopyVisibility
data class OpenedPush internal constructor(
    /** The device entry `r` named. */
    val entry: PushDeviceEntry,
    val payload: PushPayload,
    /** The call, for a payload with a call's fields (a module's call, a test call). */
    val call: PushCall? = null,
    /** The confirmation, for a payload of kind `confirm`. */
    val confirm: PushConfirmRef? = null,
) {
    /** The hub. */
    val origin: HubOrigin get() = entry.origin

    /** This push's key in a [PushSeenStore]. */
    val seenKey: String get() = PushSeen.key(origin, payload.id)
}

/**
 * Opens the pushes of this app: looks the device entry of `r` up, opens `s` with its key, and checks what it says.
 *
 * Ported from `PushOpener` in `fh:ios/HubKit/Sources/HubKit/Push/PushPayload.swift` (family-hub v1.11.0).
 *
 * @param bundle the app id the device was registered with: the hub seals a payload for it.
 */
class PushOpener(private val store: PushKeyStore, private val bundle: String) {
    /** Opens the push whose data holds `r` and `s`. */
    @Throws(PushOpenException::class)
    fun open(data: Map<String, String>): OpenedPush =
        open(data["r"] ?: fail(PushOpenError.Malformed), data["s"] ?: fail(PushOpenError.Malformed))

    /** Opens a push's [r] and [s]. */
    @Throws(PushOpenException::class)
    fun open(r: String, s: String): OpenedPush {
        if (!PushDeviceEntry.isDeviceId(r)) fail(PushOpenError.Malformed)
        val entry = try {
            store.entry(r)
        } catch (e: Exception) {
            // A store that broke otherwise than it documents is no entry either: the push shows the fallback words.
            throw PushOpenException(PushOpenError.KeyStore, e)
        } ?: fail(PushOpenError.UnknownDevice)
        return check(PushSeal.open(s, entry.sealKey, bundle, r), entry)
    }

    /** Reads and checks an opened payload's [json] for the device entry it was sealed to. */
    private fun check(json: ByteArray, entry: PushDeviceEntry): OpenedPush {
        val payload = try {
            val versioned = PushPayloadJson.parse(json)
            if (versioned.version != PushPayload.VERSION) fail(PushOpenError.UnsupportedVersion(versioned.version))
            PushPayloadJson.read(versioned.root)
        } catch (_: SerializationException) {
            fail(PushOpenError.NotJson)
        }
        if (HubOrigin.parse(payload.hub) != entry.origin) fail(PushOpenError.WrongHub)
        if (payload.url != null && !isLink(payload.url)) fail(PushOpenError.BadUrl)
        // The kind decides: a confirmation and a call need every field of theirs; an alert may carry `t0` but no other
        // call field; a test is a call when it carries one (the test call), else an alert.
        return when (payload.kind) {
            PushKind.CONFIRM -> OpenedPush(entry, payload, confirm = confirm(payload, entry))
            PushKind.CALL -> OpenedPush(entry, payload, call = call(payload, entry))
            PushKind.TEST -> OpenedPush(entry, payload, call = if (payload.hasCallFields) call(payload, entry) else null)
            PushKind.ALERT -> if (payload.hasCallFields) fail(PushOpenError.BadCall) else OpenedPush(entry, payload)
        }
    }

    private fun call(payload: PushPayload, entry: PushDeviceEntry): PushCall {
        val (cap, exp) = capability(payload)
        val t0 = payload.t0
        if (t0 == null || exp <= t0) fail(PushOpenError.BadCall)
        checkApi(payload, entry)
        return PushCall(entry.origin, payload.id, entry.deviceId, cap, Instant.ofEpochMilli(t0), Instant.ofEpochMilli(exp))
    }

    private fun confirm(payload: PushPayload, entry: PushDeviceEntry): PushConfirmRef {
        val (cap, exp) = capability(payload)
        val module = payload.module ?: fail(PushOpenError.BadCall)
        checkApi(payload, entry)
        return PushConfirmRef(entry.origin, payload.id, entry.deviceId, cap, module, Instant.ofEpochMilli(exp))
    }

    /** The `cap` and `exp` of a call or a confirmation, whose `api` is there too. */
    private fun capability(payload: PushPayload): Pair<String, Long> {
        val cap = payload.cap?.takeIf(::isCapability)
        if (cap == null || payload.exp == null || payload.api == null) fail(PushOpenError.BadCall)
        return cap to payload.exp
    }

    /** `api` is the hub's origin and [PUBLIC_API_PATH], nothing between them. */
    private fun checkApi(payload: PushPayload, entry: PushDeviceEntry) {
        val api = payload.api.orEmpty()
        val origin = api.removeSuffix(PUBLIC_API_PATH)
        // `HubOrigin.parse` takes one trailing slash, which would let `https://hub//api/…` through.
        if (origin == api || origin.endsWith('/') || HubOrigin.parse(origin) != entry.origin) fail(PushOpenError.WrongApi)
    }

    private companion object {
        fun fail(error: PushOpenError): Nothing = throw PushOpenException(error)

        /**
         * 43 base64url characters (32 bytes without padding). The spelling is not checked further: the capability is
         * the hub's opaque string, sent back as it came.
         */
        fun isCapability(text: String): Boolean =
            text.length == 43 && text.encodeToByteArray().all(LinkAscii::isBase64Url)

        /**
         * An https URL with a host and no user info, and none of the characters `fh:docs/CONTRACT.md` ("An item",
         * `url`) keeps out of it: control and format characters, which would hide the real address, `"` and `\`. The
         * hub refuses the same (`fh:internal/notify/item.go`, `httpsURL`). Whether its host can be shown and opened is
         * [familyhub.hubkit.links.LinkHost]'s to say.
         */
        fun isLink(url: String): Boolean {
            val parts = UrlParts.parse(url) ?: return false
            return parts.scheme.equals("https", ignoreCase = true) && parts.host.isNotEmpty() &&
                !parts.hasUserInfo && url.codePoints().noneMatch(::isRefusedInLink)
        }

        fun isRefusedInLink(codePoint: Int): Boolean = codePoint == '"'.code || codePoint == '\\'.code ||
            when (Character.getType(codePoint).toByte()) {
                Character.CONTROL, Character.FORMAT, Character.LINE_SEPARATOR, Character.PARAGRAPH_SEPARATOR -> true
                else -> false
            }
    }
}
