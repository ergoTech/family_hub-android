package familyhub.hubkit.push

import familyhub.hubkit.models.WireStrategy
import familyhub.hubkit.models.obj
import familyhub.hubkit.models.optional
import familyhub.hubkit.models.str
import familyhub.hubkit.models.string
import kotlinx.serialization.json.JsonElement

/**
 * A call's state as the hub answers `GET /api/notify/public/v1/calls/{call}` (`fh:docs/PUSH.md`, "Calls"). Ported from
 * `CallState` in `fh:ios/HubKit/Sources/HubKit/Push/PushModels.swift` (family-hub v1.11.0).
 */
data class CallState(
    val state: CallPhase,
    /** The kind of device that answered or declined (`iPhone`), when it is over that way. */
    val device: String? = null,
) {
    /** The call still rings: keep ringing here. */
    val isRinging: Boolean get() = state == CallPhase.Ringing
}

/** A call's phase. */
sealed interface CallPhase {
    /** The state as the hub writes it. */
    val wire: String

    data object Ringing : CallPhase { override val wire = "ringing" }

    data object Answered : CallPhase { override val wire = "answered" }

    data object Declined : CallPhase { override val wire = "declined" }

    data object Missed : CallPhase { override val wire = "missed" }

    /** A state this app does not know: treat it as over. */
    data class Other(override val wire: String) : CallPhase

    companion object {
        /** Reads the hub's `state`. */
        fun fromWire(wire: String): CallPhase = when (wire) {
            Ringing.wire -> Ringing
            Answered.wire -> Answered
            Declined.wire -> Declined
            Missed.wire -> Missed
            else -> Other(wire)
        }
    }
}

/** `{"state": "…", "device": "…"}`: `state` a string, `device` an optional string. */
internal object CallStateJson : WireStrategy<CallState>("familyhub.CallState") {
    override fun read(root: JsonElement): CallState {
        val o = root.obj()
        return CallState(CallPhase.fromWire(o.string("state")), o.optional("device")?.str())
    }
}
