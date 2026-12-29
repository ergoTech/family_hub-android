package familyhub.app.calls

import android.util.Log
import familyhub.hubkit.client.HubError
import familyhub.hubkit.push.CallPhase
import familyhub.hubkit.push.CallRetry
import familyhub.hubkit.push.CallState
import familyhub.hubkit.push.OpenedPush
import familyhub.hubkit.push.PushCall
import familyhub.hubkit.push.PushKind
import familyhub.hubkit.push.PushPayload
import familyhub.hubkit.push.PushPublicApi
import familyhub.hubkit.push.PushSeen
import familyhub.hubkit.push.PushSeenStore
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.joinAll
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull
import java.time.Duration
import java.time.Instant
import java.util.UUID
import kotlin.random.Random

/** How a call that rang ended, for the system. */
enum class CallEnd {
    /** The call could not go on. */
    Failed,

    /** Nobody answered it: its ring expired, or the hub says it was missed. */
    Missed,

    /** It was answered here and read out. */
    Over,

    /** Another device of the person answered it. */
    AnsweredElsewhere,

    /** Another device of the person declined it. */
    DeclinedElsewhere,
}

/** The system's calls, as the coordinator needs them: Telecom ([TelecomCalls]) in the app, a stand-in in tests. */
interface CallSystem {
    /**
     * Reports a call that rings: [caller] is the name the screen shows, [handle] what the call is about. Returns once the
     * system took the call and it is on the screen.
     *
     * @throws CallRefusedException when the system does not take it.
     */
    suspend fun reportIncoming(call: UUID, caller: String, handle: String)

    /** The call is over, for this reason: its screen goes. */
    fun reportEnded(call: UUID, reason: CallEnd)
}

/** The system takes no call now, or a call of the app is up already. */
class CallRefusedException(message: String, cause: Throwable? = null) : Exception(message, cause)

/** The app's own words on the call screen, in the app's language. */
data class CallWords(
    /** The caller of the hub's test call. */
    val generic: String,
    /** What the screen shows under the caller of a test call. */
    val testHandle: String,
    /** What a test call says when answered. */
    val testSpeech: String,
)

/**
 * The state machine behind the system's call screen for a hub's calls (`fh:docs/PUSH.md`, "Calls"); ported from
 * `fh:ios/Shared/CallCoordinator.swift` (family-hub v1.23.0).
 *
 * - **A push** ([pushReceived]) rings with its title as the caller and the module's name as the handle (a test call: the
 *   app's name). A call past its `exp`, or one that rang here before ([seen], until `exp` + [PushSeen.CALL_GRACE]), does
 *   not ring. iOS reports those to CallKit and ends them at once, because Apple stops the pushes of an app that does not;
 *   FCM has no such rule, so here nothing shows (what iOS does where the system says a push need not be reported).
 * - **While it rings** the hub is asked where it is every [Timing.poll] ± [Timing.pollJitter], the first time at once;
 *   answered or declined on another device ends the ring as such. No word: it ends at `exp` + [Timing.expiryGrace].
 * - **Answer**: the hub is told ([CallRetry] until `exp` + 15 s), and once the call's audio is on (or after
 *   [Timing.audioWait] anyway) the text is read aloud: `speech`, else `title`, then `body` (a test call: the app's own
 *   sentence); then the call ends.
 * - **End** of a call that rings declines it (told with [CallRetry]; [end] waits [Timing.decline] at most); of a call being
 *   read out stops the voice.
 *
 * A call the system refuses or drops, or one that could not be read aloud, is not lost: its notification shows in its
 * place.
 *
 * Everything but [pushReceived] is called on [scope]'s dispatcher, one thread. No log line holds a module's text, a
 * capability or a key.
 */
class CallCoordinator(
    private val system: CallSystem,
    private val api: PushPublicApi,
    private val speaker: CallSpeaker,
    private val words: () -> CallWords,
    /** The calls that rang here: a replayed or re-sent push of one never rings again. */
    private val seen: PushSeenStore,
    private val scope: CoroutineScope,
    private val timing: Timing = Timing(),
    private val retry: CallRetry = CallRetry(),
    private val now: () -> Instant = Instant::now,
) {
    data class Timing(
        val poll: Duration = Duration.ofSeconds(3),
        val pollJitter: Duration = Duration.ofMillis(500),
        /** How long after `exp` a ring nobody ended is ended here: the hub's own word comes first. */
        val expiryGrace: Duration = Duration.ofSeconds(1),
        /**
         * The longest a ring lasts here whatever its push says: a clock that is wrong on either side must not leave a call
         * on the screen for ever.
         */
        val longestRing: Duration = Duration.ofSeconds(90),
        /** How long an answered call waits for its audio before it speaks anyway: a Bluetooth headset takes seconds. */
        val audioWait: Duration = Duration.ofSeconds(4),
        /** How long [end] of a ringing call waits for the decline to be told. */
        val decline: Duration = Duration.ofSeconds(6),
    )

    private enum class Phase {
        Ringing,

        /** Answered: the hub is told, the text is read out. */
        Active,
    }

    /** A call the system shows. */
    private class Call(val id: UUID, val push: OpenedPush, val call: PushCall, val instead: () -> Unit) {
        var phase = Phase.Ringing

        /** The polling, the expiry timer, the voice. */
        val jobs = mutableListOf<Job>()

        val audioOn = CompletableDeferred<Unit>()

        fun release() {
            jobs.forEach(Job::cancel)
            jobs.clear()
        }

        /** What the log says of the call: its module and the start of its id. */
        val label get() = "${push.payload.module ?: "test"} ${call.id.take(10)}"
    }

    private val calls = mutableMapOf<UUID, Call>()

    /** The answers and declines being told to the hub. */
    private val telling = mutableSetOf<Job>()

    /** Whether a call is on the screen, from its ring to its end. */
    val hasCall: Boolean get() = calls.isNotEmpty()

    /** Waits until the hub was told of every answer and decline so far, or cannot be. */
    suspend fun told() = telling.toList().joinAll()

    // A push

    /**
     * A call's push arrived. Returns once its screen is up, or when it does not ring. Reads and writes [seen]: not on the
     * main thread.
     *
     * @param instead shows the call's notification, when the call cannot ring or be read aloud.
     */
    suspend fun pushReceived(push: OpenedPush, instead: () -> Unit) {
        val pushCall = push.call ?: return
        val at = now()
        if (!pushCall.isRinging(at)) {
            Log.i(TAG, "a call's push is stale")
            return
        }
        // A call that rings now is on the list too.
        if (!seen.markFirst(push.seenKey, pushCall.exp.plus(PushSeen.CALL_GRACE), at)) {
            Log.i(TAG, "a second push of a call that rang already")
            return
        }
        withContext(scope.coroutineContext.minusKey(Job)) { ring(Call(UUID.randomUUID(), push, pushCall, instead)) }
    }

    private suspend fun ring(call: Call) {
        calls[call.id] = call
        val (caller, handle) = names(call.push.payload, words())
        try {
            system.reportIncoming(call.id, caller, handle)
        } catch (e: CallRefusedException) {
            Log.w(TAG, "the system took no call ${call.label}: ${e.message}")
            // Not when it was over meanwhile.
            if (calls.remove(call.id) != null) call.instead()
            return
        }
        // The person may have ended or answered it before the report came back.
        if (calls[call.id] === call && call.phase == Phase.Ringing) follow(call)
    }

    /** The call is on the screen: ask the hub where it is, and end it at its expiry if nobody does. */
    private fun follow(call: Call) {
        call.jobs += scope.launch {
            while (true) {
                val jitter = timing.pollJitter.toMillis()
                var wait = timing.poll.toMillis() + if (jitter > 0) Random.nextLong(-jitter, jitter + 1) else 0
                try {
                    heard(api.callState(call.call), call)
                } catch (e: CancellationException) {
                    throw e
                } catch (e: Exception) {
                    (e as? HubError)?.retryAfter?.let { wait = maxOf(wait, it * 1000L) }
                }
                delay(wait)
            }
        }
        val left = Duration.between(now(), call.call.exp).coerceIn(Duration.ZERO, timing.longestRing)
        call.jobs += scope.launch {
            delay(left.plus(timing.expiryGrace).toMillis())
            Log.i(TAG, "call ${call.label} is over by its expiry")
            ended(call, CallEnd.Missed)
        }
    }

    /** The hub's word on a call while it rings. */
    private fun heard(state: CallState, call: Call) = when (state.state) {
        CallPhase.Ringing -> Unit
        CallPhase.Answered -> ended(call, CallEnd.AnsweredElsewhere)
        CallPhase.Declined -> ended(call, CallEnd.DeclinedElsewhere)
        CallPhase.Missed, is CallPhase.Other -> ended(call, CallEnd.Missed)
    }

    /** A ringing call is over for a reason that is not the person's here: its screen goes. */
    private fun ended(call: Call, reason: CallEnd) {
        if (calls[call.id] !== call || call.phase != Phase.Ringing) return
        calls.remove(call.id)
        call.release()
        system.reportEnded(call.id, reason)
    }

    // What the person does on the screen

    /**
     * Answer was pressed. True: the call is answered (the screen shows it in progress while the text is read); false for a
     * call that does not ring.
     */
    fun answer(id: UUID): Boolean {
        val call = calls[id]?.takeIf { it.phase == Phase.Ringing } ?: return false
        call.release()
        call.phase = Phase.Active
        speaker.prepare()
        Log.i(TAG, "answering call ${call.label}")
        tell(call.call, answer = true)
        call.jobs += scope.launch { speak(call) }
        return true
    }

    /** Reads an answered call aloud once its audio is on (or after [Timing.audioWait]), then ends it. */
    private suspend fun speak(call: Call) {
        withTimeoutOrNull(timing.audioWait.toMillis()) { call.audioOn.await() }
        val said = speaker.speak(spokenText(call.push.payload, words()))
        if (calls[call.id] !== call) return // the person ended it while it spoke
        calls.remove(call.id)
        if (!said) {
            Log.w(TAG, "call ${call.label} could not be read aloud")
            call.instead()
        }
        system.reportEnded(call.id, CallEnd.Over)
    }

    /**
     * End was pressed, or the system ends the call. A ringing call is declined: this returns once the hub was told or
     * [Timing.decline] passed (the telling goes on meanwhile). An answered call stops speaking.
     */
    suspend fun end(id: UUID) {
        val call = calls.remove(id) ?: return
        call.release()
        if (call.phase == Phase.Active) {
            speaker.stop()
            return
        }
        Log.i(TAG, "declining call ${call.label}")
        val told = tell(call.call, answer = false)
        withTimeoutOrNull(timing.decline.toMillis()) { told.join() }
    }

    /** The person pressed Answer and the system cannot make the call active: they read it instead. The hub is told nothing. */
    fun cannotAnswer(id: UUID) {
        val call = calls[id]?.takeIf { it.phase == Phase.Ringing } ?: return
        ended(call, CallEnd.Failed)
        call.instead()
    }

    /** Tells the hub an answer or a decline, retried until the call's `answerDeadline`. */
    private fun tell(call: PushCall, answer: Boolean): Job {
        val job = scope.launch {
            try {
                retry.run(call.answerDeadline) { if (answer) api.answer(call) else api.decline(call) }
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                val why = (e as? HubError)?.code ?: e.javaClass.simpleName
                Log.w(TAG, "the hub was not told ${if (answer) "the answer" else "the decline"}: $why")
            }
        }
        telling += job
        job.invokeOnCompletion { scope.launch { telling -= job } }
        return job
    }

    /** The system dropped the app's calls by itself: every call is over, and its notification shows in its place. */
    fun reset() {
        val all = calls.values.toList()
        calls.clear()
        all.forEach(Call::release)
        if (all.any { it.phase == Phase.Active }) speaker.stop()
        all.forEach { it.instead() }
    }

    /** The audio of the answered call is on. */
    fun audioActivated(id: UUID) {
        calls[id]?.takeIf { it.phase == Phase.Active }?.audioOn?.complete(Unit)
    }

    /** What the screen shows of a call. */
    data class Names(val caller: String, val handle: String)

    companion object {
        private const val TAG = "Calls"

        /**
         * The title as the caller and the module's name as the handle; the module's name for both without a title; the
         * app's own words for a test call.
         */
        fun names(payload: PushPayload, words: CallWords): Names {
            if (payload.kind == PushKind.TEST) return Names(words.generic, words.testHandle)
            val module = payload.moduleName ?: payload.module ?: words.generic
            return Names(payload.title ?: module, module)
        }

        /** What an answered call says: `speech`, else `title`, then `body`; the app's own sentence for a test call. */
        fun spokenText(payload: PushPayload, words: CallWords): String =
            if (payload.kind == PushKind.TEST) words.testSpeech else payload.spokenText ?: payload.moduleName ?: words.generic
    }
}
