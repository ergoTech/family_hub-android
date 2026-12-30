package familyhub.app.calls

import familyhub.fakehub.FakeHub
import familyhub.hubkit.client.HubError
import familyhub.hubkit.client.HubErrorCode
import familyhub.hubkit.push.CallPhase
import familyhub.hubkit.push.CallRetry
import familyhub.hubkit.push.CallState
import familyhub.hubkit.push.InMemoryPushEntryStore
import familyhub.hubkit.push.InMemoryPushSeenStore
import familyhub.hubkit.push.NotifyKind
import familyhub.hubkit.push.PushCall
import familyhub.hubkit.push.PushKind
import familyhub.hubkit.push.PushOpener
import familyhub.hubkit.push.PushPayload
import familyhub.hubkit.push.PushPublicApi
import familyhub.hubkit.push.PushSeenStore
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.delay
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import java.time.Duration
import java.time.Instant
import java.util.UUID

/**
 * The call flow (`fh:docs/PUSH.md`, "Calls"): the cases of `fh:ios/FamilyHubTests/Push/CallCoordinatorTests.swift`
 * (family-hub v1.23.0). A push from FakeHub, opened with the device's own entry, rings on a fake call screen. Where iOS
 * reports a push that cannot ring and ends it at once (Apple's rule), nothing rings here; a push that does not open never
 * gets this far (`PushInboxTest`).
 */
@RunWith(RobolectricTestRunner::class)
class CallCoordinatorTest {
    private var clock = Instant.parse("2026-12-29T12:00:00Z")
    private val hub = FakeHub(stepUpFresh = true, now = { clock })
    private val entries = InMemoryPushEntryStore()
    private val entry = hub.addPhone(entries, BUNDLE)
    private val system = FakeCallSystem()
    private val speaker = FakeSpeaker()

    /** How often the hub was asked where the call is. */
    private var asked = 0

    /** What the next answers and declines end in, before they reach the hub. */
    private val failures = ArrayDeque<HubError>()

    /** Set: an answer or a decline waits for it. */
    private var gate: CompletableDeferred<Unit>? = null

    /** The calls shown as notifications instead. */
    private var instead = 0

    private val api = object : PushPublicApi by hub {
        override suspend fun callState(call: PushCall): CallState {
            asked++
            return hub.callState(call)
        }

        override suspend fun answer(call: PushCall) = told { hub.answer(call) }

        override suspend fun decline(call: PushCall) = told { hub.decline(call) }

        private suspend fun told(tell: suspend () -> Unit) {
            gate?.await()
            failures.removeFirstOrNull()?.let { throw it }
            tell()
        }
    }

    private lateinit var scope: CoroutineScope
    private lateinit var calls: CallCoordinator

    private fun coordinator(system: CallSystem = this.system, seen: PushSeenStore = InMemoryPushSeenStore()) = CallCoordinator(
        system = system, api = api, speaker = speaker, words = { WORDS }, seen = seen, scope = scope,
        timing = CallCoordinator.Timing(
            poll = Duration.ofMillis(40), pollJitter = Duration.ZERO, expiryGrace = Duration.ofMillis(30),
            audioWait = Duration.ofMillis(150), decline = Duration.ofMillis(400),
        ),
        retry = CallRetry(now = { clock }, sleep = {}), now = { clock },
    )

    private fun test(seen: PushSeenStore = InMemoryPushSeenStore(), block: suspend () -> Unit) = runBlocking {
        scope = CoroutineScope(coroutineContext + SupervisorJob())
        calls = coordinator(seen = seen)
        try {
            block()
        } finally {
            scope.cancel()
        }
    }

    private suspend fun until(what: () -> Boolean) = withTimeout(5_000) { while (!what()) delay(5) }

    /** A module's call to the viewer, as it comes to this phone. */
    private fun ring(
        title: String = "Pick up Bella",
        speech: String? = "Time to pick up Bella from school",
        ringFor: Duration = Duration.ofSeconds(45),
    ): FakeHub.FakePush {
        assertEquals(
            FakeHub.NotifyOutcome.Delivered(1),
            hub.notify("school", NotifyKind.CALL, title, speech = speech, ringFor = ringFor),
        )
        return hub.takePushes().single()
    }

    /** Hands a push to the coordinator; answers the id of the call the screen took, if it did. */
    private suspend fun receive(push: FakeHub.FakePush, by: CallCoordinator = calls): UUID? {
        val before = system.reported.size
        by.pushReceived(PushOpener(entries, BUNDLE).open(push.data)) { instead++ }
        return system.reported.getOrNull(before)?.id
    }

    private fun phase(push: FakeHub.FakePush) = hub.callPhase(push.payload.id)!!.state

    @Test
    fun aCallRingsWithTheTitleAsTheCaller() = test {
        val push = ring()
        val id = receive(push)!!
        assertEquals(FakeCallSystem.Reported(id, "Pick up Bella", push.payload.moduleName!!), system.reported.single())
        assertTrue(system.ended.isEmpty())
        assertTrue(calls.hasCall)
        assertEquals(0, instead)
    }

    @Test
    fun withoutATitleTheModuleIsTheCaller() {
        val payload = PushPayload(hub = hub.origin, kind = PushKind.CALL, id = "c1", module = "school", moduleName = "School")
        assertEquals(CallCoordinator.Names("School", "School"), CallCoordinator.names(payload, WORDS))
    }

    @Test
    fun answeringTellsTheHubReadsTheTextAndEnds() = test {
        val push = ring()
        val id = receive(push)!!
        assertTrue(calls.answer(id))
        calls.audioActivated(id)
        until { system.ended[id] == CallEnd.Over }
        assertEquals(listOf("Time to pick up Bella from school"), speaker.spoken)
        assertEquals(1, speaker.prepared)
        calls.told()
        assertEquals(CallPhase.Answered, phase(push))
        assertFalse(calls.hasCall)
        assertEquals(0, instead)
    }

    @Test
    fun withoutSpeechTheTitleIsRead() = test {
        val id = receive(ring(title = "Dinner is ready", speech = null))!!
        assertTrue(calls.answer(id))
        // No word of the audio: spoken anyway after the wait.
        until { system.ended[id] == CallEnd.Over }
        assertEquals(listOf("Dinner is ready"), speaker.spoken)
    }

    @Test
    fun endingARingingCallDeclinesIt() = test {
        val push = ring()
        val id = receive(push)!!
        calls.end(id)
        assertEquals(CallPhase.Declined, phase(push))
        assertTrue(speaker.spoken.isEmpty())
        assertNull("the system ended it itself: it is not told again", system.ended[id])
        assertFalse(calls.hasCall)
    }

    @Test
    fun endingWhileSpeakingStopsTheVoice() = test {
        speaker.speakingMs = 200
        val id = receive(ring())!!
        assertTrue(calls.answer(id))
        calls.audioActivated(id)
        until { speaker.spoken.isNotEmpty() }
        calls.end(id)
        assertTrue(speaker.stopped >= 1)
        delay(300)
        assertNull("the person ended it", system.ended[id])
        assertEquals(0, instead)
    }

    @Test
    fun answeredElsewhereEndsTheRing() = endedElsewhere(CallEnd.AnsweredElsewhere) { hub.answer(it) }

    @Test
    fun declinedElsewhereEndsTheRing() = endedElsewhere(CallEnd.DeclinedElsewhere) { hub.decline(it) }

    /** A second device of the person answers or declines: the ring here ends as such. */
    private fun endedElsewhere(reason: CallEnd, there: suspend (PushCall) -> Unit) = test {
        val otherEntries = InMemoryPushEntryStore()
        val other = hub.addPhone(otherEntries, BUNDLE)
        hub.notify("school", NotifyKind.CALL, "Pick up Bella")
        val pushes = hub.takePushes()
        assertEquals(2, pushes.size)
        val id = receive(pushes.first { it.device == entry.deviceId })!!
        val theirs = pushes.first { it.device == other.deviceId }
        there(PushOpener(otherEntries, BUNDLE).open(theirs.data).call!!)
        until { system.ended[id] != null }
        assertEquals(reason, system.ended[id])
        assertTrue(speaker.spoken.isEmpty())
        val polls = asked
        delay(120)
        assertEquals("the hub is not asked about a call that is over", polls, asked)
    }

    @Test
    fun aCallNobodyAnswersEndsAtItsExpiry() = test {
        val push = ring(ringFor = Duration.ofSeconds(15))
        clock = clock.plusMillis(14_850) // 150 ms of the ring are left
        val id = receive(push)!!
        assertNull(system.ended[id])
        until { system.ended[id] == CallEnd.Missed }
        assertEquals("the hub decides missed itself", CallPhase.Ringing, phase(push))
        assertEquals(0, instead)
    }

    @Test
    fun aStalePushDoesNotRing() = test {
        val push = ring(ringFor = Duration.ofSeconds(15))
        clock = clock.plusSeconds(16)
        assertNull(receive(push))
        assertFalse(calls.hasCall)
        assertEquals(0, instead)
    }

    @Test
    fun aSecondPushOfARingingCallDoesNotRing() = test {
        val push = ring()
        val first = receive(push)!!
        assertNull(receive(push))
        assertNull("the first rings on", system.ended[first])
        assertTrue(calls.hasCall)
        assertEquals(0, instead)
    }

    /** A replayed or re-sent push of a call that rang and is over. */
    @Test
    fun aCallThatRangAndEndedIsNeverRungAgain() = test {
        val push = ring()
        calls.end(receive(push)!!)
        assertNull(receive(push))
        assertFalse(calls.hasCall)
        assertEquals(0, instead)
    }

    /** The list outlives the process: a new coordinator on the same list does not ring the call either. */
    @Test
    fun aCallThatRangBeforeARelaunchIsNotRungAgain() {
        val seen = InMemoryPushSeenStore()
        test(seen) {
            val push = ring()
            assertNotNull(receive(push))
            val relaunched = coordinator(seen = seen)
            assertNull(receive(push, by = relaunched))
            assertFalse(relaunched.hasCall)
        }
    }

    @Test
    fun anotherCallStillRings() = test {
        calls.end(receive(ring())!!)
        val ringing = receive(ring(title = "Dinner is ready"))!!
        assertNull(system.ended[ringing])
        assertTrue(calls.hasCall)
    }

    @Test
    fun theTestCallSaysTheAppsOwnWords() = test {
        hub.testCall(entry.deviceId)
        val push = hub.takePushes().single()
        assertEquals(PushKind.TEST, push.payload.kind)
        val id = receive(push)!!
        assertEquals(FakeCallSystem.Reported(id, "Family Hub", "Test call"), system.reported.single())
        assertTrue(calls.answer(id))
        calls.audioActivated(id)
        until { system.ended[id] == CallEnd.Over }
        assertEquals(listOf("This is a test call."), speaker.spoken)
        calls.told()
        assertEquals(CallPhase.Answered, phase(push))
    }

    /** iOS drops it; here its notification shows. */
    @Test
    fun aCallTheSystemRefusesIsShownInstead() = test {
        system.refuseNext = true
        val id = receive(ring())!!
        assertFalse(calls.hasCall)
        assertFalse(calls.answer(id))
        assertEquals(1, instead)
        assertEquals("the hub is not asked about it", 0, asked)
    }

    /** iOS drops it; here its notification shows. */
    @Test
    fun aResetDropsEveryCall() = test {
        val id = receive(ring())!!
        calls.reset()
        assertFalse(calls.hasCall)
        assertFalse(calls.answer(id))
        assertEquals(1, instead)
    }

    // Beyond the iOS cases

    @Test
    fun aCallThatCannotBeReadAloudIsShownInstead() = test {
        speaker.canSpeak = false
        val id = receive(ring())!!
        assertTrue(calls.answer(id))
        until { system.ended[id] == CallEnd.Over }
        assertEquals(1, instead)
    }

    @Test
    fun aCallTheSystemCannotAnswerIsShownInsteadAndTheHubHearsNothing() = test {
        val push = ring()
        val id = receive(push)!!
        calls.cannotAnswer(id)
        assertEquals(CallEnd.Failed, system.ended[id])
        assertEquals(1, instead)
        assertFalse(calls.hasCall)
        assertEquals(CallPhase.Ringing, phase(push))
    }

    @Test
    fun aCallIsAnsweredOnce() = test {
        val id = receive(ring())!!
        assertTrue(calls.answer(id))
        assertFalse(calls.answer(id))
        assertFalse(calls.answer(UUID.randomUUID()))
        assertEquals(1, speaker.prepared)
    }

    @Test
    fun theAnswerIsToldAgainUntilTheHubHearsIt() = test {
        failures += listOf(HubError(HubErrorCode.Offline), HubError(HubErrorCode.Unreachable, 502))
        val push = ring()
        val id = receive(push)!!
        assertTrue(calls.answer(id))
        calls.told()
        assertEquals(CallPhase.Answered, phase(push))
    }

    /** The screen goes after a while, the telling goes on. */
    @Test
    fun aDeclineThatTakesLongDoesNotHoldTheScreen() = test {
        val hold = CompletableDeferred<Unit>().also { gate = it }
        val push = ring()
        val id = receive(push)!!
        withTimeout(2_000) { calls.end(id) }
        assertEquals(CallPhase.Ringing, phase(push))
        hold.complete(Unit)
        calls.told()
        assertEquals(CallPhase.Declined, phase(push))
    }

    /** A hub that does not answer the polls changes nothing: the ring lasts to its expiry. */
    @Test
    fun aCallRingsOnWhileTheHubDoesNotAnswer() = test {
        val id = receive(ring())!!
        hub.update { it.copy(unreachable = true) }
        val polls = asked
        until { asked > polls + 2 }
        assertNull(system.ended[id])
        hub.update { it.copy(unreachable = false) }
        assertTrue(calls.hasCall)
    }

    private companion object {
        const val BUNDLE = "org.example.familyhub"
        val WORDS = CallWords(generic = "Family Hub", testHandle = "Test call", testSpeech = "This is a test call.")
    }
}
