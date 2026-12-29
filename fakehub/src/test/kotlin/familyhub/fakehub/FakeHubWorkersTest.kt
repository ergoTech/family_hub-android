package familyhub.fakehub

import familyhub.hubkit.client.HubError
import familyhub.hubkit.client.HubErrorCode
import familyhub.hubkit.models.WorkerState
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Assert.fail
import org.junit.Test
import java.time.Instant

/**
 * The fake hub's sessions admin: `theFakeHubsWorkersAskForTheStepUp`
 * (`fh:ios/HubKit/Tests/HubKitTests/Tabs/TabElementsTests.swift`, family-hub v1.23.0) and the hub's own rules
 * (`fh:docs/DESIGN.md`, "A module's sessions").
 */
class FakeHubWorkersTest {
    private val clock = Instant.parse("2026-12-12T12:00:00Z")

    private fun hub(scenario: Scenario = Scenario.Default, stepUpFresh: Boolean = true) =
        FakeHub(scenario, now = { clock }, stepUpFresh = stepUpFresh)

    private fun code(block: suspend () -> Unit): HubErrorCode = runBlocking {
        try {
            block()
            fail("the call should have thrown")
            error("unreachable")
        } catch (e: HubError) {
            e.code
        }
    }

    private suspend fun FakeHub.declaring() = adminModules().filter { it.workers }.map { it.id }

    @Test
    fun theFakeHubsWorkersAskForTheStepUp() = runBlocking {
        val hub = hub(stepUpFresh = false)
        assertEquals(HubErrorCode.NotFound, code { hub.adminWorkers("school") })
        assertTrue(hub.declaring().isEmpty())
        hub.offerWorkers(running = true)
        assertEquals(listOf("school"), hub.declaring())
        val w = hub.adminWorkers("school")
        assertEquals(3, w.workers.size)
        assertEquals(2, w.runningCount)
        assertEquals(HubErrorCode.StepUpRequired, code { hub.stopWorker("school", w.workers[0].id) })
        assertEquals(HubErrorCode.StepUpRequired, code { hub.setWorkerLimit("school", 2) })
        assertTrue(hub.stoppedWorkers().isEmpty())
    }

    @Test
    fun aStoppedSessionIsOnItsWayOut() = runBlocking {
        val hub = hub()
        hub.offerWorkers(running = true)
        val id = hub.adminWorkers("school").workers[0].id
        hub.stopWorker("school", id)
        assertEquals(listOf(id), hub.stoppedWorkers())
        assertEquals(WorkerState.Stopping, hub.adminWorkers("school").workers[0].state)

        hub.dropWorker(id)
        assertEquals(HubErrorCode.NotFound, code { hub.stopWorker("school", id) })
        assertEquals(2, hub.adminWorkers("school").workers.size)
    }

    @Test
    fun aLimitBelowTheRunningSessionsKeepsThemRunning() = runBlocking {
        val hub = hub()
        hub.offerWorkers(running = true)
        val after = hub.setWorkerLimit("school", 1)
        assertEquals(1, after.limit)
        assertEquals(2, after.runningCount)
        assertEquals(HubErrorCode.Invalid, code { hub.setWorkerLimit("school", 0) })
        assertEquals(HubErrorCode.Invalid, code { hub.setWorkerLimit("school", 5) })
        assertEquals(1, hub.adminWorkers("school").limit)
    }

    @Test
    fun onlyTheSuperadminReadsTheSessions() {
        val hub = hub(Scenario.Member)
        hub.offerWorkers(running = true)
        assertEquals(HubErrorCode.Forbidden, code { hub.adminWorkers("school") })
    }

    @Test
    fun theDemosBrowserHasSessions() = runBlocking {
        val hub = hub(Scenario.Demo)
        assertEquals(listOf("browser"), hub.declaring())
        val w = hub.adminWorkers("browser")
        assertEquals(2, w.runningCount)
        assertFalse(w.workers.any { it.family.isEmpty() })
        // The demo never asks for a step-up.
        hub.stopWorker("browser", w.workers[0].id)
    }
}
