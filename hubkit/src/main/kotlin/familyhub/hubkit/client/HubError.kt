package familyhub.hubkit.client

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

    /** 403 at sign-in: the person's term has ended. */
    data object AccessEnded : HubErrorCode { override val wire = "access_ended" }

    /** 404: gone, or out of reach. */
    data object NotFound : HubErrorCode { override val wire = "not_found" }

    /** 409: already exists, the last passkey, too many pending links. */
    data object Conflict : HubErrorCode { override val wire = "conflict" }

    /** 400: a field is wrong, or a ceremony expired. */
    data object Invalid : HubErrorCode { override val wire = "invalid" }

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
            NoSession, StepUpRequired, Forbidden, AccessEnded, NotFound, Conflict, Invalid, RateLimited, Upstream,
            Internal, Unreachable, Offline, BadAnswer,
        ).associateBy { it.wire }

        /** Reads the hub's `error` field. */
        fun fromWire(wire: String): HubErrorCode = known[wire] ?: Other(wire)
    }
}

/**
 * A failed hub request. [code] decides what the app does. The codes of the contract the app does not meet yet
 * (`app_connect`, the device API, tab actions, forms) join [HubErrorCode] with the calls that return them.
 *
 * @param status the HTTP status, 0 when no answer came.
 */
class HubError(
    val code: HubErrorCode,
    val status: Int = 0,
    message: String = code.wire,
) : Exception(message) {
    /** No network, or no answer the app can read: the hub cannot be reached (`HubError.isConnectivity`). */
    val isConnectivity: Boolean get() = code == HubErrorCode.Offline || code == HubErrorCode.Unreachable

    companion object {
        /** The device has no network. */
        fun offline() = HubError(HubErrorCode.Offline, message = "no network")

        /** The hub did not answer with its JSON. */
        fun unreachable(status: Int = 0, message: String = "the hub did not answer") =
            HubError(HubErrorCode.Unreachable, status, message)
    }
}
