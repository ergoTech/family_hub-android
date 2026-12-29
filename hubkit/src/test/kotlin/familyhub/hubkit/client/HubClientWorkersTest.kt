package familyhub.hubkit.client

import familyhub.hubkit.models.WorkerState
import familyhub.hubkit.testing.TestHub
import familyhub.hubkit.testing.TestHub.Companion.json
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.time.Instant

/**
 * The sessions admin's routes against a hub on MockWebServer. The answer is that of `theSessionsAdminReadsItsWorkers`
 * (`fh:ios/HubKit/Tests/HubKitTests/Tabs/TabElementsTests.swift`, family-hub v1.23.0).
 */
class HubClientWorkersTest {
    private val hub = TestHub()

    @After
    fun close() = hub.close()

    private fun client() = hub.client(signedIn = true)

    private val answer = """
        {"limit":3,"max":4,"kinds":[],"workers":[
         {"id":"w-0123456789abcdef","worker":"browser","family":"Our family","person":"Alice","color":1,
          "since":"2026-12-22T11:10:00Z","state":"running","hold_until":"2026-12-22T12:00:00Z"},
         {"id":"w-1","worker":"browser","family":"","person":"","color":null,"since":"2026-12-22T11:16:00Z","state":"stopping","hold_until":null},
         {"id":"w-2","worker":"browser","family":"F","person":"P","color":99,"since":"2026-12-22T11:16:00Z","state":"paused"}]}
    """

    private fun assertCall(method: String, path: String, body: String? = null) {
        val r = hub.last
        assertEquals(method, r.method)
        assertEquals(path, r.url.encodedPath)
        assertEquals(if (method == "GET") null else "1", r.headers["X-Family-Hub"])
        assertEquals("Session $tokenA", r.headers["Authorization"])
        if (body != null) assertEquals(HubJson.parse(body), HubJson.parse(r.body!!.utf8()))
    }

    @Test
    fun theSessionsAdminReadsItsWorkers() = runBlocking {
        hub.enqueue(json(200, answer))
        val w = client().adminWorkers("school")
        assertCall("GET", "/api/admin/modules/school/workers")
        assertEquals(3, w.limit)
        assertEquals(4, w.max)
        assertEquals(3, w.workers.size)
        assertEquals(1, w.workers[0].color)
        assertNotNull(w.workers[0].holdUntil)
        assertEquals(Instant.parse("2026-12-22T11:10:00Z"), w.workers[0].since)
        assertEquals(WorkerState.Running, w.workers[0].state)
        assertNull(w.workers[1].color)
        assertNull(w.workers[1].holdUntil)
        assertEquals(WorkerState.Stopping, w.workers[1].state)
        assertNull("an index outside the palette is dropped", w.workers[2].color)
        assertEquals(WorkerState.Other, w.workers[2].state)
        assertEquals("only running sessions count", 1, w.runningCount)
    }

    @Test
    fun anEmptyOrNullListReadsAsNoSessions() = runBlocking {
        hub.enqueue(json(200, """{"limit":2,"max":2,"workers":null}"""))
        assertTrue(client().adminWorkers("school").workers.isEmpty())
    }

    @Test
    fun theLimitAndTheStopAreSentAsTheContractSays() = runBlocking {
        hub.enqueue(json(200, answer))
        assertEquals(3, client().setWorkerLimit("school", 3).limit)
        assertCall("PUT", "/api/admin/modules/school/workers", """{"limit":3}""")

        hub.enqueue(json(202, """{"id":"w-1","state":"stopping"}"""))
        client().stopWorker("a/b", "w-1")
        assertCall("POST", "/api/admin/modules/a%2Fb/workers/w-1/stop")
    }

    @Test
    fun theHubsRefusalsComeThroughAsTheirCodes() {
        for ((status, code, expected) in listOf(
            Triple(404, "not_found", HubErrorCode.NotFound),
            Triple(403, "step_up_required", HubErrorCode.StepUpRequired),
            Triple(400, "invalid", HubErrorCode.Invalid),
        )) {
            hub.enqueue(json(status, """{"error":"$code","message":"no"}"""))
            assertEquals(expected, hubError { client().stopWorker("school", "w-1") }.code)
        }
    }

    @Test
    fun aModuleSaysWhetherItDeclaresWorkers() = runBlocking {
        val module = """{"id":"x","name":"X","version":"1","repo":"r","commit":"c","state":"running",
            "deployed_at":"2026-12-22T11:10:00Z","visibility":{"all":true},"enabled_in":0"""
        hub.enqueue(json(200, """[$module,"workers":true},$module}]"""))
        val read = client().adminModules()
        assertTrue(read[0].workers)
        assertFalse("a hub before v1.18.0 has no such key", read[1].workers)
    }
}
