package familyhub.app.model

import familyhub.hubkit.client.HubError
import familyhub.hubkit.client.HubErrorCode
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.delay
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.util.concurrent.atomic.AtomicInteger
import kotlin.time.Duration
import kotlin.time.Duration.Companion.milliseconds
import kotlin.time.Duration.Companion.seconds

/**
 * `HubConnection`, `RetrySchedule` and `NetworkMonitor`: the cases of `HubConnectionTests` of
 * `fh:ios/FamilyHubTests/Connection/HubConnectionTests.swift` (family-hub v1.11.0). The retries run on real, very short
 * delays, as on iOS; the tests wait for the state they expect ([eventually]).
 */
class HubConnectionTest {
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)

    @After
    fun tearDown() = scope.cancel()

    /** Counts probes and answers from a script; true once the script is over. */
    private class Probe(answers: List<Boolean>) {
        private val script = answers.toMutableList()
        private val runs = AtomicInteger()
        val count: Int get() = runs.get()

        @Synchronized
        fun run(): Boolean {
            runs.incrementAndGet()
            return if (script.isEmpty()) true else script.removeAt(0)
        }
    }

    private fun connection(probe: Probe) =
        HubConnection(scope, delays = listOf(5.milliseconds, 5.milliseconds), steady = 5.milliseconds).also {
            it.probe = { probe.run() }
        }

    private fun eventually(condition: () -> Boolean): Boolean = runBlocking {
        repeat(200) {
            if (condition()) return@runBlocking true
            delay(10)
        }
        condition()
    }

    @Test
    fun theScheduleIsTwoFiveTenThenThirty() {
        val seconds = (0 until 6).map { RetrySchedule.delay(it) }

        assertEquals(listOf(2.seconds, 5.seconds, 10.seconds, 30.seconds, 30.seconds, 30.seconds), seconds)
    }

    @Test
    fun aHubThatDoesNotAnswerIsRetriedUntilItDoes() {
        val probe = Probe(listOf(false, false, true))
        val connection = connection(probe)
        var recoveries = 0
        connection.onRecovery = { recoveries += 1 }

        connection.failed(HubError.unreachable())

        assertEquals(HubConnection.Problem.HubUnreachable, connection.problem)
        assertTrue(eventually { connection.problem == null })
        assertEquals(3, probe.count)
        assertEquals(1, connection.recoveries)
        assertEquals(1, recoveries)
    }

    @Test
    fun noNetworkIsTheDeviceNotTheHub() {
        val connection = connection(Probe(emptyList()))

        connection.failed(HubError.offline())

        assertEquals(HubConnection.Problem.DeviceOffline, connection.problem)
    }

    @Test
    fun otherErrorsAreNotAConnectionProblem() {
        val connection = connection(Probe(emptyList()))

        connection.failed(HubError(HubErrorCode.Internal, status = 500))
        connection.failed(HubError(HubErrorCode.Forbidden, status = 403))

        assertNull(connection.problem)
    }

    @Test
    fun withoutNetworkNothingIsProbedUntilTheNetworkReturns() {
        val probe = Probe(emptyList())
        val connection = connection(probe)

        connection.networkChanged(online = false)

        assertEquals(HubConnection.Problem.DeviceOffline, connection.problem)
        runBlocking { delay(60) }
        assertEquals(0, probe.count)
        connection.networkChanged(online = true)
        assertTrue(eventually { connection.problem == null })
        assertEquals("at once, not after a delay", 1, probe.count)
    }

    @Test
    fun anAnswerFromAnyCallEndsTheProblem() {
        val connection = connection(Probe(List(8) { false }))

        connection.failed(HubError.unreachable())
        connection.succeeded()

        assertNull(connection.problem)
        assertEquals(1, connection.recoveries)
    }

    @Test
    fun aRetryAtOnceDoesNotWaitForTheSchedule() {
        val probe = Probe(emptyList())
        val connection = HubConnection(scope, delays = listOf(60.seconds), steady = 60.seconds)
        connection.probe = { probe.run() }

        connection.failed(HubError.unreachable())
        connection.retryNow()

        assertTrue(eventually { connection.problem == null })
        assertEquals(1, probe.count)
    }

    @Test
    fun theNetworkMonitorFlagFollowsWhatItIsTold() {
        val network = NetworkMonitor()

        assertTrue(network.isOnline)
        network.set(online = false)
        assertFalse(network.isOnline)
    }

    // What the port adds to the iOS cases.

    @Test
    fun aStoppedConnectionRetriesNoMore() {
        val probe = Probe(List(1000) { false })
        val connection = connection(probe)
        connection.failed(HubError.unreachable())
        assertTrue(eventually { probe.count > 0 })

        connection.stop()
        val seen = probe.count
        runBlocking { delay(60) }

        // A probe that was running when the loop stopped may still end; no new one starts.
        assertTrue(probe.count <= seen + 1)
        assertFalse(connection.isRetrying)
    }

    /** The shell says how the network is each time it appears: only a change of it is a reason to ask at once. */
    @Test
    fun theSameNetworkAgainLeavesTheRetriesToTheSchedule() {
        val probe = Probe(emptyList())
        val connection = HubConnection(scope, delays = listOf(60.seconds), steady = 60.seconds)
        connection.probe = { probe.run() }
        connection.failed(HubError.unreachable())

        connection.networkChanged(online = true)
        runBlocking { delay(60) }

        assertEquals(0, probe.count)
        assertEquals(HubConnection.Problem.HubUnreachable, connection.problem)
    }

    @Test
    fun aStoppedConnectionIgnoresLateReports() {
        val probe = Probe(List(1000) { false })
        val connection = connection(probe)

        connection.stop()
        connection.failed(HubError.unreachable())
        connection.retryNow()
        connection.networkChanged(online = false)
        runBlocking { delay(60) }

        assertEquals(0, probe.count)
        assertNull(connection.problem)
    }

    @Test
    fun aProbeThatThrowsIsNoAnswer() {
        val connection = HubConnection(scope, delays = listOf(Duration.ZERO), steady = 5.milliseconds)
        val runs = AtomicInteger()
        connection.probe = {
            if (runs.incrementAndGet() < 3) error("the probe broke") else true
        }

        connection.failed(HubError.unreachable())

        assertTrue(eventually { connection.problem == null })
        assertEquals(3, runs.get())
    }

    @Test
    fun theMonitorStopsOnce() {
        var stops = 0
        val network = NetworkMonitor(onStop = { stops += 1 })

        network.stop()
        network.stop()

        assertEquals(1, stops)
    }
}
