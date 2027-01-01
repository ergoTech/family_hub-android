package familyhub.hubkit.client

import familyhub.hubkit.confirm.DeviceKeysWire
import familyhub.hubkit.models.DeviceKeysInfo
import familyhub.hubkit.models.DeviceRegistration
import familyhub.hubkit.models.NotifyModule
import familyhub.hubkit.models.PushDevice
import familyhub.hubkit.push.NotifyKind
import familyhub.hubkit.push.PushDeviceEntry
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
import java.time.Instant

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
    fun theSettingsAreReadWithTheirSwitchesAndTheDevices() = runBlocking {
        hub.enqueue(
            json(
                200,
                """{"push":true,"modules":[
                    {"id":"school","name":"School","kinds":["alert","call"],"alert":false,"call":true},
                    {"id":"bank","name":"Bank","kinds":["alert","confirm"],"alert":true,"confirm":false}
                   ],"devices":[
                    {"id":"d1","platform":"ios","name":"iPhone","ring":true,"alerts":true,
                     "keys":{"sign":"B3DF 6SAX B3X2 OPHT","agree":"H3CZ ZIXI XBQF BK27","set_at":"2026-12-10T09:00:00.000Z"}},
                    {"id":"d2","platform":"toaster","name":"Toaster"}
                   ]}""",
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
        assertEquals(
            listOf(
                PushDevice("d1", "ios", "iPhone", DeviceKeysInfo("B3DF 6SAX B3X2 OPHT", "H3CZ ZIXI XBQF BK27"), alerts = true),
                PushDevice("d2", "toaster", "Toaster"),
            ),
            settings.devices,
        )
    }

    /** `fh:docs/PUSH.md`, "Devices": «Ring this device» and the answer with the device as the hub has it now. */
    @Test
    fun ringIsPatchedAndTheDeviceIsReadBack() = runBlocking {
        hub.enqueue(
            json(
                200,
                """{"device":{"id":"d1","platform":"android","name":"Android phone","ring":false,"alerts":true,
                    "last_used_at":"2026-12-10T09:30:00.000Z"}}""",
            ),
        )
        val device = client().setDeviceRing("d1", false)
        assertEquals("PATCH", hub.last.method)
        assertEquals("/api/me/devices/d1", hub.last.url.encodedPath)
        assertEquals("""{"ring":false}""", hub.last.body!!.utf8())
        assertFalse(device.ring)
        assertEquals(Instant.parse("2026-12-10T09:30:00Z"), device.lastUsedAt)
    }

    @Test
    fun aDeviceTestPostsItsKind() = runBlocking {
        hub.enqueue(json(202, """{"id":"ntf_1"}"""))
        assertEquals("ntf_1", client().testDevice("d1", NotifyKind.CALL))
        assertEquals("POST", hub.last.method)
        assertEquals("/api/me/devices/d1/test", hub.last.url.encodedPath)
        assertEquals("""{"kind":"call"}""", hub.last.body!!.utf8())
    }

    /** `fh:docs/PUSH.md`, "Android": the body the hub takes from an Android phone, key for key. */
    @Test
    fun anAndroidPhoneRegistersWithItsKeysAndNoneOfApplesTokens() = runBlocking {
        val entry = PushDeviceEntry("dAlice-Android-0001", HubOrigin.parse("https://hub.example.org")!!, ByteArray(32) { 1 })
        hub.enqueue(json(201, """{"device":{"id":"dAlice-Android-0001","platform":"android","name":"Android phone"},"secret":"sec"}"""))
        val answer = client().registerDevice(
            entry.deviceId,
            DeviceRegistration(entry, "org.example.app", DeviceKeysWire("s", "a", "p"), confirmFeatures = emptyList(), lang = "uk"),
        )
        assertEquals("sec", answer.secret)
        assertEquals("the secret is never printed", "DeviceRegistered(dAlice-Android-0001, secret: <redacted>)", answer.toString())
        assertEquals("PUT", hub.last.method)
        assertEquals("/api/me/devices/dAlice-Android-0001", hub.last.url.encodedPath)
        assertEquals(
            """{"bundle":"org.example.app","confirm_features":[],"env":"production","keys":{"agree":"a","proof":"p","sign":"s"},""" +
                """"lang":"uk","name":"Android phone","platform":"android",""" +
                """"seal_key":"AQEBAQEBAQEBAQEBAQEBAQEBAQEBAQEBAQEBAQEBAQE="}""",
            hub.last.body!!.utf8(),
        )
    }

    @Test
    fun aRegistrationLeavesOutWhatItDoesNotSay() = runBlocking {
        hub.enqueue(json(200, """{"device":{"id":"dAlice-Android-0001","platform":"android","name":"Android phone"}}"""))
        val answer = client().registerDevice("dAlice-Android-0001", DeviceRegistration("org.example.app", ByteArray(32), lang = "not a tag"))
        assertNull(answer.secret)
        val body = hub.last.body!!.utf8()
        for (key in listOf("keys", "confirm_features", "lang", "voip_token", "alert_token", "fcm_token")) {
            assertFalse(key, body.contains("\"$key\""))
        }
        assertEquals("pt-BR", DeviceRegistration.languageTag("pt-BR"))
        assertNull(DeviceRegistration.languageTag("x"))
    }

    /** `fh:docs/PUSH.md`, "Android": an FCM token goes as it came; one the hub would refuse stays here. */
    @Test
    fun anAndroidPhoneRegistersWithItsPushToken() = runBlocking {
        val token = "fQ1:APA91b-" + "Ab_9".repeat(35)
        hub.enqueue(json(201, """{"device":{"id":"dAlice-Android-0001","platform":"android","name":"Android phone","alerts":true},"secret":"sec"}"""))
        val answer = client().registerDevice("dAlice-Android-0001", DeviceRegistration("org.example.app", ByteArray(32), fcmToken = token))
        assertTrue(answer.device.alerts)
        assertTrue(hub.last.body!!.utf8().contains(""""fcm_token":"$token""""))

        for (refused in listOf("", "short", "a".repeat(1025), "with a space and more")) {
            assertNull(refused, DeviceRegistration.pushToken(refused))
        }
        assertEquals("a".repeat(1024), DeviceRegistration.pushToken("a".repeat(1024)))
    }

    @Test
    fun theHubsRefusalsOfADeviceHaveTheirCodes() {
        val codes = mapOf(
            "device_taken" to HubErrorCode.DeviceTaken, "too_many_devices" to HubErrorCode.TooManyDevices,
            "push_off" to HubErrorCode.PushOff,
        )
        for ((wire, code) in codes) {
            hub.enqueue(json(409, """{"error":"$wire","message":"no"}"""))
            assertEquals(code, hubError { client().registerDevice("dAlice-Android-0001", DeviceRegistration("b.b", ByteArray(32))) }.code)
        }
    }

    @Test
    fun aDeviceIsDeletedByItsId() = runBlocking {
        hub.enqueue(noContent())
        client().deleteDevice("dAlice-Android-0001")
        assertEquals("DELETE", hub.last.method)
        assertEquals("/api/me/devices/dAlice-Android-0001", hub.last.url.encodedPath)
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
