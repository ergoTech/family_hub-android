package familyhub.hubkit.client

import familyhub.hubkit.models.NotifyModule
import familyhub.hubkit.push.NotifyKind
import familyhub.hubkit.testing.TestHub
import familyhub.hubkit.testing.TestHub.Companion.json
import familyhub.hubkit.testing.TestHub.Companion.noContent
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * The calls of `GET /api/me/notify` and `PUT /api/me/notify/{module}` against a hub on MockWebServer: the requests of
 * `HubClient.swift` (`notifySettings`, `setNotify`) and the answer's rules of `NotifyModule` and `NotifySettings` in
 * `fh:ios/HubKit/Sources/HubKit/Push/PushModels.swift` (family-hub v1.11.0), with the route of
 * `fh:internal/notify/switches.go`.
 */
class HubClientNotifyTest {
    private val hub = TestHub()

    @After
    fun close() = hub.close()

    private fun client() = hub.client(signedIn = true)

    @Test
    fun theSettingsAreReadWithTheirSwitchesAndTheDevicesAreLeftOut() = runBlocking {
        hub.enqueue(
            json(
                200,
                """{"push":true,"modules":[
                    {"id":"school","name":"School","kinds":["alert","call"],"alert":false,"call":true},
                    {"id":"bank","name":"Bank","kinds":["alert","confirm"],"alert":true,"confirm":false}
                   ],"devices":[{"id":"d1","not":"read"}]}""",
            ),
        )
        val settings = client().notifySettings()
        assertEquals("GET", hub.last.method)
        assertEquals("/api/me/notify", hub.last.url.encodedPath)
        assertEquals("Session $tokenA", hub.last.headers["Authorization"])
        assertTrue(settings.push)
        assertEquals(
            listOf(
                NotifyModule("school", "School", listOf(NotifyKind.ALERT, NotifyKind.CALL), alert = false, call = true),
                NotifyModule("bank", "Bank", listOf(NotifyKind.ALERT, NotifyKind.CONFIRM), alert = true, confirm = false),
            ),
            settings.modules,
        )
    }

    @Test
    fun aSwitchNeverSetIsOnAndAnUnknownKindOrAMissingListIsLeftOut() = runBlocking {
        hub.enqueue(json(200, """{"push":true,"modules":[{"id":"school","kinds":["alert","hologram"]}]}"""))
        val module = client().notifySettings().modules.single()
        assertEquals("a module without a name is named by its id", "school", module.name)
        assertEquals(listOf(NotifyKind.ALERT), module.kinds)
        assertTrue(module.alert && module.call && module.confirm)

        // Go sends null for an empty list, and a hub without pushes may leave `push` out.
        hub.enqueue(json(200, """{"modules":null,"devices":null}"""))
        val empty = client().notifySettings()
        assertFalse(empty.push)
        assertTrue(empty.modules.isEmpty())
    }

    @Test
    fun aModuleWithoutAnIdOrOfAnotherTypeIsABadAnswer() {
        for (body in listOf("""{"modules":[{"kinds":["alert"]}]}""", """{"modules":[{"id":"a","alert":"yes"}]}""", """[]""")) {
            hub.enqueue(json(200, body))
            val e = hubError { client().notifySettings() }
            assertEquals(body, HubErrorCode.BadAnswer, e.code)
        }
    }

    @Test
    fun aSwitchWriteSendsOnlyTheKindThatChanges() = runBlocking {
        hub.enqueue(noContent())
        client().setNotify("school", NotifyKind.CALL, on = false)
        val r = hub.last
        assertEquals("PUT", r.method)
        assertEquals("/api/me/notify/school", r.url.encodedPath)
        assertEquals("""{"call":false}""", r.body!!.utf8())
        assertEquals("1", r.headers["X-Family-Hub"])
        assertEquals("Session $tokenA", r.headers["Authorization"])
        assertNull(r.headers["Origin"])

        hub.enqueue(noContent())
        client().setNotify("a/b", NotifyKind.CONFIRM, on = true)
        assertEquals("/api/me/notify/a%2Fb", hub.last.url.encodedPath)
        assertEquals("""{"confirm":true}""", hub.last.body!!.utf8())

        hub.enqueue(noContent())
        client().setNotify("school", NotifyKind.ALERT, on = true)
        assertEquals("""{"alert":true}""", hub.last.body!!.utf8())
    }

    @Test
    fun theHubsRefusalsOfASwitchComeThroughAsTheirCodes() {
        for ((status, code, expected) in listOf(
            Triple(400, "invalid", HubErrorCode.Invalid),
            Triple(404, "not_found", HubErrorCode.NotFound),
            Triple(429, "rate_limited", HubErrorCode.RateLimited),
        )) {
            hub.enqueue(json(status, """{"error":"$code","message":"no"}"""))
            val e = hubError { client().setNotify("school", NotifyKind.ALERT, on = false) }
            assertEquals(code, expected, e.code)
            assertEquals(status, e.status)
        }
    }
}
