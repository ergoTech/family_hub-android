package familyhub.app.calls

import android.content.Context
import android.net.Uri
import android.telecom.DisconnectCause
import android.util.Log
import androidx.core.telecom.CallAttributesCompat
import androidx.core.telecom.CallControlResult
import androidx.core.telecom.CallControlScope
import androidx.core.telecom.CallEndpointCompat
import androidx.core.telecom.CallsManager
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.filterNotNull
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.mapNotNull
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull
import java.util.UUID

/** The call on the screen: what the notification ([CallNotifications]) and the call screen ([CallActivity]) draw. */
data class ShownCall(val id: UUID, val caller: String, val handle: String, val phase: Phase) {
    enum class Phase {
        Ringing,

        /** Answered: the text is read out. */
        Active,

        /** Declined or hung up here; the hub is being told. */
        Ending,
    }
}

/**
 * The hub's calls as calls of the phone, through Core-Telecom: a headset, a watch or a car answers and ends them, and a
 * phone call and this one know of each other. The counterpart of `fh:ios/Shared/CallKitSystem.swift` (family-hub
 * v1.23.0); it decides nothing: what a push and the buttons mean is [CallCoordinator]'s.
 *
 * Android draws no screen for an app's own call: [shown] is what the app draws, held up by a foreground service ([raise]).
 * As on iOS there is one call at a time, voice only, never on hold and never in the phone's call log.
 *
 * Everything is called on [scope]'s dispatcher, the main thread.
 *
 * @param raise puts [shown] on the screen and answers whether the system let it.
 */
class TelecomCalls(
    private val context: Context,
    private val scope: CoroutineScope,
    private val raise: suspend () -> Boolean,
) : CallSystem {
    /** What the calls' events mean. Set once, before the first call. */
    lateinit var coordinator: CallCoordinator

    private val current = MutableStateFlow<ShownCall?>(null)

    /** The call on the screen; null when there is none. */
    val shown: StateFlow<ShownCall?> = current.asStateFlow()

    /** A call Telecom holds. */
    private class Held(val id: UUID) {
        /** Null until Telecom took the call. */
        var control: CallControlScope? = null
        var answering = false
        val endpoint = MutableStateFlow<CallEndpointCompat?>(null)
        val endpoints = MutableStateFlow<List<CallEndpointCompat>>(emptyList())
        val jobs = mutableListOf<Job>()
    }

    private var held: Held? = null

    /** The app as Telecom knows it. Registering it anew would end its calls: once per process. */
    private val manager by lazy { CallsManager(context).apply { registerAppWithTelecom(CallsManager.CAPABILITY_BASELINE) } }

    override suspend fun reportIncoming(call: UUID, caller: String, handle: String) {
        if (held != null) throw CallRefusedException("a call is up already")
        val own = Held(call)
        held = own
        val taken = CompletableDeferred<Unit>()
        scope.launch {
            try {
                val manager = withContext(Dispatchers.IO) { manager }
                // Returns when the call is over.
                manager.addCall(
                    attributes(caller, handle),
                    onAnswer = {
                        own.answering = true
                        // Answered in the app at the same moment: Telecom ends a call whose answer throws.
                        check(isActive(own) || activate(own)) { "the call does not ring" }
                    },
                    onDisconnect = { ending(own) },
                    onSetActive = {},
                    // Another call takes the phone and this one cannot wait on hold: it is over, and its voice with it.
                    onSetInactive = { if (isActive(own)) hangUp(call) },
                ) {
                    own.control = this
                    own.jobs += scope.launch { currentCallEndpoint.collect { own.endpoint.value = it } }
                    own.jobs += scope.launch { availableEndpoints.collect { own.endpoints.value = it } }
                    current.value = ShownCall(call, caller, handle, ShownCall.Phase.Ringing)
                    taken.complete(Unit)
                }
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                // No Telecom on this device, or its refusal: nothing in it is the module's.
                Log.w(TAG, "Telecom: $e")
            } finally {
                taken.completeExceptionally(CallRefusedException("Telecom took no call"))
                gone(own)
            }
        }
        taken.await()
        if (!raise()) {
            drop(own, DisconnectCause.LOCAL)
            throw CallRefusedException("no foreground service now")
        }
    }

    override fun reportEnded(call: UUID, reason: CallEnd) {
        val own = held?.takeIf { it.id == call } ?: return
        // Telecom takes no other causes from an app than these and LOCAL and REJECTED.
        drop(own, if (reason == CallEnd.Missed) DisconnectCause.MISSED else DisconnectCause.REMOTE)
    }

    /** Answer was pressed in the app. */
    fun answer(id: UUID) {
        val own = held?.takeIf { it.id == id && !it.answering } ?: return
        val control = own.control ?: return
        own.answering = true
        scope.launch {
            val result = control.answer(CallAttributesCompat.CALL_TYPE_AUDIO_CALL)
            if (result is CallControlResult.Error) {
                // A phone call is on that cannot be held.
                Log.w(TAG, "Telecom cannot answer: ${result.errorCode}")
                coordinator.cannotAnswer(id)
            } else {
                activate(own)
            }
        }
    }

    /** Decline or End was pressed in the app. */
    fun hangUp(id: UUID) {
        val own = held?.takeIf { it.id == id } ?: return
        val rings = current.value?.phase == ShownCall.Phase.Ringing
        ending(own)
        disconnect(own, if (rings) DisconnectCause.REJECTED else DisconnectCause.LOCAL)
    }

    /** The call is answered, here or from another device through Telecom: it is read out once its audio is where it should be. */
    private fun activate(own: Held): Boolean {
        if (!coordinator.answer(own.id)) return false
        show(own, ShownCall.Phase.Active)
        own.jobs += scope.launch {
            withTimeoutOrNull(ROUTE_MS) { routeToSpeaker(own) }
            coordinator.audioActivated(own.id)
        }
        return true
    }

    private fun isActive(own: Held) = current.value.let { it?.id == own.id && it.phase == ShownCall.Phase.Active }

    /** From the earpiece, where Telecom starts a voice call, to the loudspeaker, as on iOS; a headset keeps the call. */
    private suspend fun routeToSpeaker(own: Held) {
        if (own.endpoint.filterNotNull().first().type != CallEndpointCompat.TYPE_EARPIECE) return
        val speaker = own.endpoints.mapNotNull { all -> all.firstOrNull { it.type == CallEndpointCompat.TYPE_SPEAKER } }.first()
        own.control?.requestEndpointChange(speaker)
        own.endpoint.first { it?.type != CallEndpointCompat.TYPE_EARPIECE }
    }

    /** The person ended the call, here or through Telecom: it stays [ShownCall.Phase.Ending] while the hub is told. */
    private fun ending(own: Held) {
        if (held !== own) return
        held = null
        show(own, ShownCall.Phase.Ending)
        scope.launch {
            coordinator.end(own.id)
            hide(own)
        }
    }

    /** The call is over for Telecom and on the screen. */
    private fun drop(own: Held, cause: Int) {
        if (held === own) held = null
        hide(own)
        disconnect(own, cause)
    }

    private fun disconnect(own: Held, cause: Int) {
        own.jobs.forEach(Job::cancel)
        val control = own.control ?: return
        scope.launch { control.disconnect(DisconnectCause(cause)) }
    }

    /** Telecom has let go of the call: it was over already, or Telecom refused it or dropped it by itself. */
    private fun gone(own: Held) {
        own.jobs.forEach(Job::cancel)
        if (held !== own) return
        held = null
        if (own.control != null) coordinator.reset()
        hide(own)
    }

    private fun show(own: Held, phase: ShownCall.Phase) = current.update { if (it?.id == own.id) it.copy(phase = phase) else it }

    private fun hide(own: Held) = current.update { if (it?.id == own.id) null else it }

    private fun attributes(caller: String, handle: String) = CallAttributesCompat(
        displayName = caller,
        address = Uri.fromParts(SCHEME, handle, null),
        direction = CallAttributesCompat.DIRECTION_INCOMING,
        callType = CallAttributesCompat.CALL_TYPE_AUDIO_CALL,
        callCapabilities = 0,
        // A module's text would land in the phone's list of calls.
        isLogExcluded = true,
    )

    private companion object {
        const val TAG = "TelecomCalls"
        const val SCHEME = "familyhub"

        /** Less than the coordinator's [CallCoordinator.Timing.audioWait]. */
        const val ROUTE_MS = 3_000L
    }
}
