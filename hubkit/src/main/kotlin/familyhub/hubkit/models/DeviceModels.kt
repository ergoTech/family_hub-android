package familyhub.hubkit.models

import java.time.Instant
import familyhub.hubkit.confirm.DeviceKeysWire
import familyhub.hubkit.push.PushDeviceEntry
import familyhub.hubkit.push.NotifyKind
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import java.util.Base64

// The device API of the session (`fh:docs/PUSH.md`, "Devices" and "Android"), ported from
// `fh:ios/HubKit/Sources/HubKit/Push/PushModels.swift` (family-hub v1.22.0).

/**
 * A device of the viewer on this hub, as every device API answers it: an iPhone and a watch are listed beside this phone.
 * Never carries a token, a key or the secret. The parts the app does not show yet (`ring`, the times) join with the page
 * that shows them.
 */
data class PushDevice(
    val id: String,
    /** `android`, `ios`, `watchos`, or a platform this app does not know. */
    val platform: String,
    /** The kind of the device (`Android phone`), never the person's own name for it. */
    val name: String,
    /** Only a device with keys can confirm. */
    val keys: DeviceKeysInfo? = null,
    /** The hub has a token to send its alerts to: on an Android phone its `fcm_token`, for every push. */
    val alerts: Boolean = false,
    /** «Ring this device»: a module's call rings it. */
    val ring: Boolean = true,
    /** The last push sent to it or update from it. */
    val lastUsedAt: Instant? = null,
)

/** The fingerprints of a device's keys, as the hub shows them. */
data class DeviceKeysInfo(val sign: String, val agree: String)

/**
 * The body of `PUT /api/me/devices/{device}` for this phone: `platform` `android`, `env` `production` and `name`
 * `Android phone` are the contract's for every Android device, and it has none of Apple's tokens.
 */
class DeviceRegistration(
    /** The applicationId, which the hub's `FH_APP_BUNDLES` must name as `android:<applicationId>`. */
    val bundle: String,
    /** The device entry's key (32 bytes). Never log it. */
    val sealKey: ByteArray,
    /** The device keys and their proof; null keeps the hub's. */
    val keys: DeviceKeysWire? = null,
    /** The kinds of confirmation beyond the plain ones that this app can approve, sent with [keys]; null keeps the hub's. */
    val confirmFeatures: List<String>? = null,
    /** The language the app shows the hub in; one the hub would refuse is left out ([languageTag]). */
    lang: String? = null,
    /**
     * The FCM registration token, only for a hub whose discovery says `fcm`; null keeps the hub's. One the hub would
     * refuse is left out ([pushToken]). Never log it.
     */
    fcmToken: String? = null,
) {
    val lang: String? = lang?.let(::languageTag)
    val fcmToken: String? = fcmToken?.let(::pushToken)

    constructor(
        entry: PushDeviceEntry,
        bundle: String,
        keys: DeviceKeysWire? = null,
        confirmFeatures: List<String>? = null,
        lang: String? = null,
        fcmToken: String? = null,
    ) : this(bundle, entry.sealKey, keys, confirmFeatures, lang, fcmToken)

    companion object {
        const val PLATFORM = "android"
        const val ENVIRONMENT = "production"
        const val DEVICE_NAME = "Android phone"

        private const val MAX_TAG = 35
        private val TAG = Regex("[A-Za-z]{2,3}(-[A-Za-z0-9]{1,8}){0,3}")

        private val FCM_TOKEN = Regex("[A-Za-z0-9_:-]{16,1024}")

        /** [token] when the hub takes it as a device's `fcm_token`; null otherwise. */
        fun pushToken(token: String): String? = token.takeIf(FCM_TOKEN::matches)

        /** [tag] when the hub takes it as a device's `lang`; null otherwise. */
        fun languageTag(tag: String): String? = tag.takeIf { it.length <= MAX_TAG && TAG.matches(it) }
    }
}

/**
 * The answer of `PUT /api/me/devices/{device}`: the device and, for a new one, its secret, shown this once. Keep the
 * secret in the device's [PushDeviceEntry]; it is the device's own credential.
 */
class DeviceRegistered(val device: PushDevice, val secret: String? = null) {
    /** Never prints the secret. */
    override fun toString(): String = "DeviceRegistered(${device.id}, secret: ${if (secret == null) "none" else "<redacted>"})"
}

internal object DeviceJson {
    fun device(e: JsonElement): PushDevice {
        val o = e.obj()
        return PushDevice(
            id = o.string("id"),
            platform = o.string("platform"),
            name = o.optional("name")?.str().orEmpty(),
            keys = orNull { o.optional("keys")?.obj()?.let { DeviceKeysInfo(it.string("sign"), it.string("agree")) } },
            alerts = orNull { o.optional("alerts")?.bool() } ?: false,
            ring = orNull { o.optional("ring")?.bool() } ?: true,
            lastUsedAt = orNull { o.optional("last_used_at")?.time() },
        )
    }

    fun ringBody(ring: Boolean): JsonObject = JsonObject(mapOf("ring" to JsonPrimitive(ring)))

    fun testBody(kind: NotifyKind): JsonObject = JsonObject(mapOf("kind" to JsonPrimitive(kind.wire)))

    fun body(r: DeviceRegistration): JsonObject = JsonObject(
        buildMap {
            put("platform", JsonPrimitive(DeviceRegistration.PLATFORM))
            put("bundle", JsonPrimitive(r.bundle))
            put("env", JsonPrimitive(DeviceRegistration.ENVIRONMENT))
            put("name", JsonPrimitive(DeviceRegistration.DEVICE_NAME))
            put("seal_key", JsonPrimitive(Base64.getEncoder().encodeToString(r.sealKey)))
            r.keys?.let {
                put(
                    "keys",
                    JsonObject(
                        mapOf("sign" to JsonPrimitive(it.sign), "agree" to JsonPrimitive(it.agree), "proof" to JsonPrimitive(it.proof)),
                    ),
                )
            }
            r.confirmFeatures?.let { put("confirm_features", JsonArray(it.map(::JsonPrimitive))) }
            r.lang?.let { put("lang", JsonPrimitive(it)) }
            r.fcmToken?.let { put("fcm_token", JsonPrimitive(it)) }
        },
    )
}

/** The answer of `PUT /api/me/devices/{device}`. */
internal object DeviceRegisteredJson : WireStrategy<DeviceRegistered>("familyhub.DeviceRegistered") {
    override fun read(root: JsonElement): DeviceRegistered {
        val o = root.obj()
        return DeviceRegistered(DeviceJson.device(o.required("device")), o.optional("secret")?.str()?.takeIf { it.isNotEmpty() })
    }
}

/** The answer of `PATCH /api/me/devices/{device}`. */
internal object DeviceAnswerJson : WireStrategy<PushDevice>("familyhub.PushDevice") {
    override fun read(root: JsonElement): PushDevice = DeviceJson.device(root.obj().required("device"))
}

/** The answer of `POST /api/me/devices/{device}/test`: the notification's id. */
internal object TestAnswerJson : WireStrategy<String>("familyhub.DeviceTest") {
    override fun read(root: JsonElement): String = root.obj().string("id")
}
