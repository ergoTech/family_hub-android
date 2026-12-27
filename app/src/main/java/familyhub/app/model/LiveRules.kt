package familyhub.app.model

import familyhub.hubkit.client.HubError
import familyhub.hubkit.client.HubErrorCode
import familyhub.hubkit.live.LiveClose
import familyhub.hubkit.live.LiveEndReason
import familyhub.hubkit.live.LiveModuleState
import familyhub.hubkit.live.LiveNotice

// The rules of a live screen's viewer, without state (`LiveRules` of `fh:ios/FamilyHub/UI/Live/LiveModel.swift`,
// family-hub v1.22.0; the contract is `fh:docs/CONTRACT.md`, "Live sessions").

/** What the viewer opens: a module's live session on a hub. */
data class LiveTarget(
    val origin: String,
    val module: String,
    val session: String,
    /** The module's name when the entry knows it (the tab's label, a push's); else the hub's list of modules says it. */
    val moduleName: String? = null,
)

/** How a screen ended: each has its card. */
enum class LiveEnd {
    /** 4002: opened on another device. «Open here» takes it back. */
    Replaced,

    /** The person's «Done», or the module's `state` done. */
    Done,

    /** 4001: the session's time ran out. */
    Expired,

    /** 4000 without «Done», or the module's `state` ended: the module closed it. */
    Ended,

    /** 4004: the hub has no such session for this person: it is over already. Never someone else's. */
    Gone,

    /** The module's `state` ended with the reason `idle`: it closed the person's own screen because nobody used it. */
    EndedIdle,

    /** 4008 `idle`: two minutes without a frame or input; the session lives on. «Open again». */
    Idle,

    /** 4003, or an upgrade the hub refused: the person may not open it (any more). */
    NoAccess,

    /** 4009, or another 4008: the module does not answer. «Try again». */
    Unavailable,
    ;

    /** The person may open it again from the card. */
    val reopens: Boolean get() = this == Replaced || this == Idle || this == Unavailable
}

/** Where the viewer is. */
sealed interface LivePhase {
    /** Before the first `meta` or frame. */
    data object Connecting : LivePhase

    /** Frames flow, input goes. */
    data object Live : LivePhase

    /**
     * The line went (no network, the hub restarting, the app in the background): the last picture stays, input waits,
     * and the viewer connects again by itself.
     */
    data object Reconnecting : LivePhase

    /** The screen is over; its card shows. */
    data class Over(val end: LiveEnd) : LivePhase
}

/** Who drives the page while the screen is live. */
enum class LiveMode {
    /** The person's input goes to the page. */
    Control,

    /** The assistant works and the person watches; nothing of theirs goes to the page. */
    Watching,
}

/** The app's own line while the person drives a screen reached from watch. */
enum class LiveControlLine {
    /** The assistant asked the person to step in. */
    Handoff,

    /** The person took control, and the assistant waits for «Done». */
    YouControl,
}

/** The screen's state as the dot in the address says it, where the words of it have no room. */
enum class LiveDot { Live, Handoff, Waiting }

/** The assistant's click; [id] counts them, so two clicks at one point show twice. */
data class LiveAgentTap(val id: Int, val x: Double, val y: Double)

/** A result line on screen; [id] counts them, so the same one again shows (and goes) again. */
data class LiveNoticeLine(val id: Int, val notice: LiveNotice)

object LiveRules {
    /**
     * The end a close of the viewer's WebSocket means; null for one to connect again from (the hub stopping, a drop).
     *
     * @param doneSent the person tapped «Done»: the module's normal end is that done.
     */
    fun end(close: LiveClose, doneSent: Boolean): LiveEnd? = when (close.code) {
        LiveClose.ENDED, LiveClose.NORMAL -> if (doneSent) LiveEnd.Done else LiveEnd.Ended
        LiveClose.EXPIRED -> LiveEnd.Expired
        LiveClose.REPLACED -> LiveEnd.Replaced
        LiveClose.ACCESS -> LiveEnd.NoAccess
        LiveClose.UNKNOWN -> LiveEnd.Gone
        LiveClose.LIMITS -> if (close.reason == "idle") LiveEnd.Idle else LiveEnd.Unavailable
        LiveClose.UNAVAILABLE -> LiveEnd.Unavailable
        else -> null
    }

    /** The end the module's `state` says; null for `live`, `waiting`, `watching` and words this app does not know. */
    fun end(state: LiveModuleState): LiveEnd? = when (state.state) {
        "done" -> LiveEnd.Done
        "ended" -> if (state.endReason == LiveEndReason.Idle) LiveEnd.EndedIdle else LiveEnd.Ended
        else -> null
    }

    /** The mode the module's `state` says; null for any word but `watching` and `live`, which keeps the mode as it is. */
    fun mode(state: LiveModuleState): LiveMode? = when {
        state.isWatching -> LiveMode.Watching
        state.state == "live" -> LiveMode.Control
        else -> null
    }

    /** The end of an upgrade the hub refused; null for a failure to try again (no network, no answer, too many). */
    fun end(openError: Exception): LiveEnd? = when ((openError as? HubError)?.code) {
        HubErrorCode.Forbidden, HubErrorCode.NotFound, HubErrorCode.AccessEnded, HubErrorCode.ModuleOff, HubErrorCode.Invalid ->
            LiveEnd.NoAccess
        else -> null
    }

    private val STEPS = listOf(1, 2, 4, 8, 15)

    /** The seconds before the [attempt]-th try again: 1, 2, 4, 8, then 15, or what a 429 asks. */
    fun retrySeconds(attempt: Int, after: Exception? = null): Int {
        if (after is HubError && after.code == HubErrorCode.RateLimited) return (after.retryAfter ?: 5).coerceIn(2, 60)
        return STEPS[attempt.coerceIn(1, STEPS.size) - 1]
    }
}
