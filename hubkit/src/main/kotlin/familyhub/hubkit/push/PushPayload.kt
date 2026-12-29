package familyhub.hubkit.push

import familyhub.hubkit.client.HubJson
import familyhub.hubkit.client.HubOrigin
import familyhub.hubkit.live.LiveWire
import familyhub.hubkit.models.bool
import familyhub.hubkit.models.obj
import familyhub.hubkit.models.optional
import familyhub.hubkit.models.required
import familyhub.hubkit.models.str
import familyhub.hubkit.models.string
import kotlinx.serialization.SerializationException
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import java.time.Instant

/** The kind of a push. */
enum class PushKind(internal val wire: String) {
    /** A module's call. */
    CALL("call"),

    /** A module's alert. */
    ALERT("alert"),

    /** The hub's own test call or alert (no module, no title): the app shows and says its own words. */
    TEST("test"),

    /**
     * A module's confirmation (`fh:docs/PUSH.md`, "Confirmations"): an alert whose tap opens the confirmation sheet;
     * the rest is fetched with `cap`.
     */
    CONFIRM("confirm"),
}

/**
 * What a push says, once opened (`fh:docs/PUSH.md`, "The sealed payload"), version [VERSION]. Unknown fields are
 * ignored; empty ones are left out on the wire and null here.
 *
 * Ported from `fh:ios/HubKit/Sources/HubKit/Push/PushPayload.swift` (family-hub v1.11.0); `live` of v1.23.0.
 */
data class PushPayload(
    /** The hub's public URL. */
    val hub: String,
    val kind: PushKind,
    /** The notification's id; a call's id in the public call API. */
    val id: String,
    val module: String? = null,
    val moduleName: String? = null,
    val title: String? = null,
    val subtitle: String? = null,
    val body: String? = null,
    /** What a call says when answered (else [title], then [body]). */
    val speech: String? = null,
    /** https only: a tap opens it. */
    val url: String? = null,
    /**
     * An alert's live session of [module] for the same person (never with [url]): a tap opens its viewer. Only an id of
     * the hub's form ([LiveWire.isSessionId]) is kept; anything else reads as none.
     */
    val live: String? = null,
    /** A time-sensitive alert. */
    val urgent: Boolean = false,
    /** A confirmation's short code, shown in the notification's body. */
    val code: String? = null,
    /** When the hub sent a call or took an alert, Unix milliseconds. It alone does not make a payload a call. */
    val t0: Long? = null,
    /** When a call stops ringing or a confirmation expires, Unix milliseconds. */
    val exp: Long? = null,
    /** The device's capability for this call or confirmation. Never log it. */
    val cap: String? = null,
    /** The public API: [hub] + `/api/notify/public/v1`. */
    val api: String? = null,
    /**
     * Android only (`fh:docs/PUSH.md`, "Android"): a hub alert that comes without a sound, which an iPhone's push says
     * in its `aps`.
     */
    val quiet: Boolean = false,
    /**
     * Android only: the group of a hub alert, whose later alert takes the place of the earlier one; an iPhone's
     * `apns-collapse-id`.
     */
    val collapse: String? = null,
) {
    /** What a call reads aloud on answer; null for a test (the app's own words). */
    val spokenText: String? get() = speech ?: title ?: body

    /** Whether the payload carries a field only a call has ([t0] is not one: alerts carry it too). */
    internal val hasCallFields: Boolean get() = exp != null || cap != null || api != null

    /** Never prints the capability or what the module wrote. */
    override fun toString(): String = "PushPayload(${kind.wire}, $hub, $id, $module)"

    companion object {
        /** The only version this app reads. */
        const val VERSION = 1
    }
}

/**
 * A call a device may answer: from a payload whose `api` was checked against the hub of its device entry, so [api] is
 * that hub's. Only [PushOpener] makes one.
 */
@ConsistentCopyVisibility
data class PushCall internal constructor(
    /** The hub, from the device entry. */
    val origin: HubOrigin,
    /** The call's id: the payload's `id`. */
    val id: String,
    /** The device id the call rang on. */
    val device: String,
    /** This device's capability for this call. Never log it. */
    val cap: String,
    /** When the hub sent the push. */
    val t0: Instant,
    /** When it stops ringing. */
    val exp: Instant,
) {
    /** The public call API's base. */
    val api: String get() = origin.string + PUBLIC_API_PATH

    /** The hub decides a call `missed` 15 seconds after [exp]; answers and declines are retried until then. */
    val answerDeadline: Instant get() = exp.plusSeconds(ANSWER_GRACE_SECONDS)

    /** Whether the call still rings at [now]: the app does not ring a call whose [exp] has passed. */
    fun isRinging(now: Instant): Boolean = now < exp

    /** Never prints the capability. */
    override fun toString(): String = "PushCall($origin, $id, $device, exp ${HubJson.formatTime(exp)})"

    private companion object {
        const val ANSWER_GRACE_SECONDS = 15L
    }
}

/**
 * A confirmation a device may decide: from a payload of kind `confirm` whose `api` was checked against the hub of its
 * device entry, or from the session's `GET /api/me/confirms/{id}?device=`.
 */
data class PushConfirmRef(
    /** The hub, from the device entry. */
    val origin: HubOrigin,
    /** The hub's notification id: the route's. */
    val id: String,
    /** The device id it was sent to. */
    val device: String,
    /** This device's capability for it. Never log it. */
    val cap: String,
    /** The module the push named. */
    val module: String?,
    /** Its `expires_at`, from the push; null from the session route. */
    val exp: Instant? = null,
) {
    /** The public notify API's base. */
    val api: String get() = origin.string + PUBLIC_API_PATH

    /** Never prints the capability. */
    override fun toString(): String = "PushConfirmRef($origin, $id, $device)"
}

/** The public notify API under a hub's origin (`fh:docs/PUSH.md`). */
internal const val PUBLIC_API_PATH = "/api/notify/public/v1"

/** The payload's JSON. A failure to read is a [SerializationException], which never quotes the payload. */
internal object PushPayloadJson {
    /** The payload's JSON value and its version, read before anything else of it. */
    class Versioned(val root: JsonObject, val version: Int)

    fun parse(json: ByteArray): Versioned {
        val root = HubJson.parse(json).obj()
        val version = root.required("v").integer()
        if (version !in Int.MIN_VALUE..Int.MAX_VALUE) throw SerializationException("v is out of range")
        return Versioned(root, version.toInt())
    }

    fun read(root: JsonObject): PushPayload {
        val kind = root.string("kind")
        return PushPayload(
            hub = root.string("hub"),
            kind = PushKind.entries.firstOrNull { it.wire == kind } ?: throw SerializationException("an unknown kind"),
            // The hub leaves empty fields out, so an empty id is a missing one: nothing could be answered, fetched or
            // told from another push with it.
            id = root.text("id") ?: throw SerializationException("no id"),
            module = root.text("module"),
            moduleName = root.text("module_name"),
            title = root.text("title"),
            subtitle = root.text("subtitle"),
            body = root.text("body"),
            speech = root.text("speech"),
            url = root.text("url"),
            live = root.text("live")?.takeIf(LiveWire::isSessionId),
            urgent = root.optional("urgent")?.bool() ?: false,
            code = root.text("code"),
            t0 = root.optional("t0")?.integer(),
            exp = root.optional("exp")?.integer(),
            cap = root.text("cap"),
            api = root.text("api"),
            quiet = root.optional("quiet")?.bool() ?: false,
            collapse = root.text("collapse"),
        )
    }

    /**
     * [payload] as JSON in the field order of `fh:internal/notify/payload.go`, empty texts left out: for the fake hub
     * and the tests. Not the hub's bytes in every case: Go also leaves out a zero `t0` or `exp` and escapes U+2028.
     */
    fun write(payload: PushPayload): ByteArray {
        val fields = LinkedHashMap<String, JsonElement>()
        fun put(key: String, value: String?) {
            if (!value.isNullOrEmpty()) fields[key] = JsonPrimitive(value)
        }
        fields["v"] = JsonPrimitive(PushPayload.VERSION)
        put("hub", payload.hub)
        put("kind", payload.kind.wire)
        put("id", payload.id)
        put("module", payload.module)
        put("module_name", payload.moduleName)
        put("title", payload.title)
        put("subtitle", payload.subtitle)
        put("body", payload.body)
        put("speech", payload.speech)
        put("url", payload.url)
        put("live", payload.live)
        if (payload.urgent) fields["urgent"] = JsonPrimitive(true)
        put("code", payload.code)
        payload.t0?.let { fields["t0"] = JsonPrimitive(it) }
        payload.exp?.let { fields["exp"] = JsonPrimitive(it) }
        put("cap", payload.cap)
        put("api", payload.api)
        if (payload.quiet) fields["quiet"] = JsonPrimitive(true)
        put("collapse", payload.collapse)
        return HubJson.json.encodeToString(JsonElement.serializer(), JsonObject(fields)).encodeToByteArray()
    }

    /** A text field; an empty one is absent. */
    private fun JsonObject.text(key: String): String? = optional(key)?.str()?.ifEmpty { null }

    /** A JSON integer, without a fraction or an exponent. */
    private fun JsonElement.integer(): Long =
        (this as? JsonPrimitive)?.takeIf { !it.isString }?.content?.toLongOrNull()
            ?: throw SerializationException("not an integer")
}
