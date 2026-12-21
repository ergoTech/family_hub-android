package familyhub.app.model

import androidx.compose.runtime.Stable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import familyhub.app.R
import familyhub.hubkit.client.HubError
import familyhub.hubkit.client.HubErrorCode
import familyhub.hubkit.confirm.ConfirmDecision
import familyhub.hubkit.confirm.PendingConfirm
import kotlinx.coroutines.CancellationException
import java.time.Duration
import java.time.Instant

/**
 * One confirmation on screen (`fh:ios/FamilyHub/Confirm/ConfirmSheetModel.swift`, family-hub v1.16.0), decided through the
 * session routes (`fh:docs/PUSH.md`, "Session routes"): «Approve» is a write with a step-up, «Deny» one without. This
 * device holds no confirmation keys, so a request only such a device approves can be denied here and nothing else. The
 * request is the list's own entry: it has everything this sheet draws, so nothing is loaded first. Read and changed on
 * the main thread; Compose observes its fields.
 *
 * @param settled called once the request is no longer open, however it ended.
 */
@Stable
class ConfirmSheetModel internal constructor(
    val request: PendingConfirm,
    private val hub: ActiveHub,
    private val now: () -> Instant,
    private val settled: (String) -> Unit,
) {
    /** How it ended. */
    sealed interface Outcome {
        data object Approved : Outcome

        data object Denied : Outcome

        /**
         * It had an answer before this one, or ended otherwise. [state] is what the hub says it came to (`approved`,
         * `denied`, `no_devices`, …); null when it did not say, or no longer knows the request.
         */
        data class Decided(val state: String?) : Outcome

        data object Expired : Outcome
    }

    sealed interface Phase {
        /** The request, with «Approve» and «Deny». */
        data object Ready : Phase

        /** The step-up, or the answer on its way. */
        data object Working : Phase

        data class Done(val outcome: Outcome) : Phase

        /** The hub did not take the answer, or did not say that it did: [tryAgain]. */
        data object NotSent : Phase
    }

    var phase: Phase by mutableStateOf(Phase.Ready)
        private set

    /** «Approve» is offered; otherwise the sheet says where the request is approved. */
    var canApprove: Boolean by mutableStateOf(request.approvable)
        private set

    /** The whole seconds left, rounded up; null when the hub's `expires_at` cannot be read. */
    var secondsLeft: Long? by mutableStateOf(null)
        private set

    /**
     * The answers that went out with no word of what became of them. When the hub then says the request has one of these
     * answers, it is most likely this person's: the sheet does not blame another device for it. And the clock alone
     * does not call such a request expired, because the hub may have taken the answer in time.
     */
    private val unanswered = mutableSetOf<ConfirmDecision>()

    init {
        tick()
    }

    /**
     * The clock moved: the countdown, and the end of a request that waits for the person. An answer on its way is the
     * hub's to judge, and one that was not sent keeps saying so.
     */
    fun tick() {
        val expires = request.expires ?: return
        val left = Duration.between(now(), expires)
        secondsLeft = if (left <= Duration.ZERO) 0 else left.plusMillis(999).seconds
        if (secondsLeft == 0L && phase == Phase.Ready) {
            finish(if (unanswered.isEmpty()) Outcome.Expired else Outcome.Decided(null))
        }
    }

    /** «Approve»: with the step-up the hub asks for. */
    suspend fun approve() {
        if (canApprove) {
            decide(ConfirmDecision.APPROVED) {
                hub.call(stepUp = hub.text(R.string.android_stepup_action_confirm, request.moduleLabel)) { api ->
                    sent(ConfirmDecision.APPROVED) { api.approveConfirm(request.id) }
                }
            }
        }
    }

    /** «Deny»: the session is enough. */
    suspend fun deny() = decide(ConfirmDecision.DENIED) {
        hub.call { api -> sent(ConfirmDecision.DENIED) { api.denyConfirm(request.id) } }
    }

    /** Sends one answer, and keeps it in [unanswered] unless the hub said in its own words that it did not take it. */
    private suspend fun sent(decision: ConfirmDecision, send: suspend () -> Unit) {
        try {
            send()
        } catch (e: Exception) {
            if (e !is HubError || e.status !in 400..499) unanswered += decision
            throw e
        }
    }

    /** «Try Again» after [Phase.NotSent]: back to the request. Nothing is sent until the person decides once more. */
    fun tryAgain() {
        if (phase != Phase.NotSent) return
        phase = Phase.Ready
        tick()
    }

    private suspend fun decide(decision: ConfirmDecision, send: suspend () -> Unit) {
        tick()
        if (phase != Phase.Ready) return
        phase = Phase.Working
        try {
            send()
            finish(if (decision == ConfirmDecision.APPROVED) Outcome.Approved else Outcome.Denied)
        } catch (_: ActionDroppedException) {
            // The person cancelled the prompt, or an alert already said why it failed: nothing was decided.
            backToRequest()
        } catch (e: CancellationException) {
            backToRequest()
            throw e
        } catch (e: HubError) {
            refused(e)
        } catch (_: Exception) {
            phase = Phase.NotSent
        }
    }

    private fun backToRequest() {
        phase = Phase.Ready
        tick()
    }

    private fun refused(error: HubError) {
        when (error.code) {
            HubErrorCode.Decided -> {
                val state = error.decidedState
                finish(
                    when {
                        unanswered.none { it.wire == state } -> Outcome.Decided(state)
                        state == ConfirmDecision.APPROVED.wire -> Outcome.Approved
                        else -> Outcome.Denied
                    },
                )
            }
            HubErrorCode.Expired -> finish(Outcome.Expired)
            HubErrorCode.NotFound -> finish(Outcome.Decided(null))
            // Only a device with keys approves it, whatever the list said: denying is what is left.
            HubErrorCode.DeviceRequired -> {
                canApprove = false
                backToRequest()
            }
            else -> phase = Phase.NotSent
        }
    }

    private fun finish(outcome: Outcome) {
        phase = Phase.Done(outcome)
        settled(request.id)
    }
}
