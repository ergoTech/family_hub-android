package familyhub.hubkit.client

import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.contentOrNull

/**
 * An error code: the hub's `error` field, or one of HubKit's own for when no JSON answer came
 * (`fh:ios/HubKit/Sources/HubKit/Client/HubError.swift`, `HubErrorCode`).
 */
sealed interface HubErrorCode {
    /** The code as the hub writes it; HubKit's own codes are `unreachable`, `offline` and `bad_answer`. */
    val wire: String

    /** 401: no session, or it ended. */
    data object NoSession : HubErrorCode { override val wire = "no_session" }

    /** 403: the request needs a fresh passkey assertion. */
    data object StepUpRequired : HubErrorCode { override val wire = "step_up_required" }

    /** 403: the role does not allow it, or the CSRF header is missing. */
    data object Forbidden : HubErrorCode { override val wire = "forbidden" }

    /** 403: the recovery chain does not allow restoring this person's access from here. */
    data object RecoveryRefused : HubErrorCode { override val wire = "recovery_refused" }

    /** 403 at sign-in: the person's term has ended. */
    data object AccessEnded : HubErrorCode { override val wire = "access_ended" }

    /** 403: the module is switched off for the family. */
    data object ModuleOff : HubErrorCode { override val wire = "module_off" }

    /** 422 from a tab action: the module refused it; [HubError.refusal] is its sentence for the person. */
    data object ActionRefused : HubErrorCode { override val wire = "action_refused" }

    /** 422 from a module's form: the module refused it; [HubError.refusal] is its sentence, [HubError.refusalField] the field. */
    data object FormRefused : HubErrorCode { override val wire = "form_refused" }

    /** 404: gone, or out of reach. */
    data object NotFound : HubErrorCode { override val wire = "not_found" }

    /** 404 from a row's page: the module says the row is gone for the person ([HubError.isGone]). */
    data object Gone : HubErrorCode { override val wire = "gone" }

    /** 409: already exists, the last passkey, too many pending links. */
    data object Conflict : HubErrorCode { override val wire = "conflict" }

    /** 409 to the person deleting their own account: they are the family's last owner. */
    data object LastOwner : HubErrorCode { override val wire = "last_owner" }

    /** 409 to the person deleting their own account: they are the hub's superadmin. */
    data object Superadmin : HubErrorCode { override val wire = "superadmin" }

    /** 409 from a confirmation: it has an answer or ended already; `details` carry its `state` ([HubError.decidedState]). */
    data object Decided : HubErrorCode { override val wire = "decided" }

    /** 410 from a confirmation: past its `expires_at`. */
    data object Expired : HubErrorCode { override val wire = "expired" }

    /** 403 from an approval: only a device with keys may approve this confirmation. */
    data object DeviceRequired : HubErrorCode { override val wire = "device_required" }

    /** 409 from a device's registration: the device id is another person's. */
    data object DeviceTaken : HubErrorCode { override val wire = "device_taken" }

    /** 409 from a device's registration: the person has as many devices as the hub takes. */
    data object TooManyDevices : HubErrorCode { override val wire = "too_many_devices" }

    /** 409 from a device's registration: the hub sends no pushes, so it takes no devices. */
    data object PushOff : HubErrorCode { override val wire = "push_off" }

    /** 400: a field is wrong, or a ceremony expired. */
    data object Invalid : HubErrorCode { override val wire = "invalid" }

    /** 400 from the app connect exchange: the hub wants proof that the app is genuine, and got none it accepts. */
    data object AttestationInvalid : HubErrorCode { override val wire = "attestation_invalid" }

    /** 429: wait. */
    data object RateLimited : HubErrorCode { override val wire = "rate_limited" }

    /** 502: a module (or the deployer) failed. */
    data object Upstream : HubErrorCode { override val wire = "upstream" }

    /** 500: something broke on the hub. */
    data object Internal : HubErrorCode { override val wire = "internal" }

    /** HubKit's: the hub did not answer, or answered something that is not its JSON (a proxy's error page). */
    data object Unreachable : HubErrorCode { override val wire = "unreachable" }

    /** HubKit's: the device has no network. */
    data object Offline : HubErrorCode { override val wire = "offline" }

    /** HubKit's: a JSON answer of the right status that does not have the expected shape. */
    data object BadAnswer : HubErrorCode { override val wire = "bad_answer" }

    /** Any other code the hub sends. */
    data class Other(override val wire: String) : HubErrorCode

    companion object {
        private val known: Map<String, HubErrorCode> = listOf(
            NoSession, StepUpRequired, Forbidden, RecoveryRefused, AccessEnded, ModuleOff, ActionRefused, FormRefused, NotFound, Gone, Conflict, LastOwner,
            Superadmin, Decided, Expired, DeviceRequired, DeviceTaken, TooManyDevices, PushOff, Invalid, AttestationInvalid, RateLimited, Upstream, Internal, Unreachable, Offline, BadAnswer,
        ).associateBy { it.wire }

        /** Reads the hub's `error` field. */
        fun fromWire(wire: String): HubErrorCode = known[wire] ?: Other(wire)
    }
}

/**
 * A failed hub request (`fh:ios/HubKit/Sources/HubKit/Client/HubError.swift`). [code] decides what the app does; the
 * English [message] is for logs, never for the screen.
 *
 * @param status the HTTP status, 0 when no answer came.
 * @param module the module that failed, on `upstream`.
 * @param reason why it failed, on `upstream` (e.g. `not_deployed`).
 * @param retryAfter seconds to wait, on `rate_limited` (the `Retry-After` header); null when not said.
 * @param details every other key of the error body besides `error` and `message`.
 */
class HubError(
    val code: HubErrorCode,
    val status: Int = 0,
    message: String = code.wire,
    val module: String? = null,
    val reason: String? = null,
    val retryAfter: Int? = null,
    val details: JsonObject = JsonObject(emptyMap()),
    cause: Throwable? = null,
) : Exception(message, cause) {
    /** The caller should sign in again. */
    val needsSignIn: Boolean get() = code == HubErrorCode.NoSession

    /** The caller should step up and repeat the request once. */
    val needsStepUp: Boolean get() = code == HubErrorCode.StepUpRequired

    /** No network, or no answer the app can read: the hub cannot be reached (`HubError.isConnectivity`). */
    val isConnectivity: Boolean get() = code == HubErrorCode.Offline || code == HubErrorCode.Unreachable

    /** A row's page is not there any more: the module's `gone`, or the hub's own `not_found` (the module or its tab went). */
    val isGone: Boolean get() = code == HubErrorCode.Gone || code == HubErrorCode.NotFound

    /**
     * The module's sentence for the person when it refused a tab action (`action_refused`) or a form (`form_refused`):
     * show it as plain text. Null for any other error.
     */
    val refusal: String?
        get() = if ((code == HubErrorCode.ActionRefused || code == HubErrorCode.FormRefused) && !message.isNullOrEmpty()) message else null

    /** The field a module's refusal of a form names (`field`); null when it names none, or for any other error. */
    val refusalField: String? get() = formDetail("field")

    /** The module's code of a refused form (`code`, e.g. `key_expired`); null when it has none, or for any other error. */
    val refusalCode: String? get() = formDetail("code")

    private fun formDetail(key: String): String? =
        if (code != HubErrorCode.FormRefused) {
            null
        } else {
            (details[key] as? JsonPrimitive)?.takeIf { it.isString }?.content?.takeIf { it.isNotEmpty() }
        }

    /**
     * What a confirmation came to before this answer (`decided`): `approved`, `denied`, or another end of it
     * (`no_devices`, `refused`, `failed`). Null for any other error, or when the hub did not say.
     */
    val decidedState: String?
        get() = if (code == HubErrorCode.Decided) (details["state"] as? JsonPrimitive)?.contentOrNull else null

    override fun toString(): String = buildString {
        append("HubError(").append(code.wire)
        if (status != 0) append(", ").append(status)
        if (!message.isNullOrEmpty()) append(": ").append(message)
        append(")")
    }

    companion object {
        /** The device has no network. */
        fun offline(cause: Throwable? = null) = HubError(HubErrorCode.Offline, message = "no network", cause = cause)

        /** The hub did not answer with its JSON. */
        fun unreachable(status: Int = 0, message: String = "the hub did not answer", cause: Throwable? = null) =
            HubError(HubErrorCode.Unreachable, status, message, cause = cause)

        /** A JSON answer of the right status without the expected shape. */
        fun badAnswer(status: Int, message: String, cause: Throwable? = null) =
            HubError(HubErrorCode.BadAnswer, status, message, cause = cause)
    }
}
