package familyhub.hubkit.client

import familyhub.hubkit.models.TunnelBroken
import familyhub.hubkit.models.TunnelEvent
import familyhub.hubkit.models.TunnelModuleUpdate
import familyhub.hubkit.models.TunnelPhase
import familyhub.hubkit.models.TunnelProblem
import familyhub.hubkit.models.TunnelProfileError
import familyhub.hubkit.models.TunnelRoute
import familyhub.hubkit.models.TunnelScope
import familyhub.hubkit.models.TunnelSetting
import familyhub.hubkit.models.TunnelState
import familyhub.hubkit.models.TunnelStateJson
import familyhub.hubkit.models.TunnelStatus
import familyhub.hubkit.testing.TestHub
import familyhub.hubkit.testing.TestHub.Companion.html
import familyhub.hubkit.testing.TestHub.Companion.json
import familyhub.hubkit.testing.TestHub.Companion.noContent
import kotlinx.coroutines.runBlocking
import mockwebserver3.MockResponse
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.time.Instant

/**
 * The tunnel card's API (`fh:docs/DESIGN.md` §8.12): the state's decoding, the problems of a refused upload and the
 * requests, the cases of `fh:ios/HubKit/Tests/HubKitTests/Models/TunnelTests.swift` (family-hub v1.23.0). The fake hub's
 * rules of the same file are in `FakeHubTunnelTest`.
 */
class HubClientTunnelTest {
    private val hub = TestHub()

    @After
    fun close() = hub.close()

    private fun client() = hub.client(signedIn = true)

    private fun decode(json: String): TunnelState = HubJson.decode(TunnelStateJson, json.encodeToByteArray())

    /** The hub may wait 45 seconds for the workers through the tunnel, then 10 and 10 more. */
    @Test
    fun theProfilesWritesWaitLongerThanTheHubMayTake() = runBlocking {
        val timeouts = mutableMapOf<String, Int>()
        val base = hub.http.newBuilder().addInterceptor { chain ->
            timeouts[chain.request().run { "$method ${url.encodedPath}" }] = chain.readTimeoutMillis()
            chain.proceed(chain.request())
        }.build()
        val store = InMemorySessionStore()
        store.save(StoredSession(hub.origin, "per_a", "ses_a", tokenA, Instant.now().plusSeconds(3600)))
        val client = HubClient(hub.origin, "X-Family-Hub", testIdentity, store, personId = "per_a", http = base)
        listOf(json(200, HUB_JSON), noContent(), noContent(), json(200, HUB_JSON)).forEach(hub::enqueue)
        client.uploadTunnelProfile(TunnelScope.Hub, "[Interface]")
        client.removeTunnel(TunnelScope.Hub)
        client.removeBrokenTunnel("acc_7q2mxk")
        client.tunnel(TunnelScope.Hub)
        assertEquals(
            mapOf(
                "PUT /api/admin/tunnel/profile" to 90_000,
                "DELETE /api/admin/tunnel" to 90_000,
                "DELETE /api/admin/tunnel/families/acc_7q2mxk" to 90_000,
                "GET /api/admin/tunnel" to 60_000,
            ),
            timeouts,
        )
    }

    // Decoding

    @Test
    fun theHubsStateDecodesWithTheRowsOwnHomeNetwork() {
        val s = decode(HUB_JSON)
        assertEquals(TunnelScope.Hub, s.scope)
        assertTrue(s.available)
        assertEquals(TunnelPhase.Up, s.phase)
        assertEquals("10.66.0.2", s.profile?.shortAddress)
        assertEquals("vpn.example.net:51820", s.profile?.endpoint)
        assertEquals(true, s.profile?.presharedKey)
        assertEquals("conf_ipv6_dropped", s.profile?.warnings?.first()?.code)
        assertEquals(listOf(false, true), s.modules.map { it.lan })
        assertEquals(TunnelSetting(true, TunnelSetting.Source.Module), s.modules[0].effectiveKillSwitch)
        assertEquals(TunnelSetting(true, TunnelSetting.Source.Module), s.modules[0].defaultKillSwitch)
        assertEquals(TunnelRoute.State.Tunnel, s.modules[0].route?.state)
        assertNull(s.modules[1].route)
        assertFalse(s.modules[0].hasOwnSettings)
        assertTrue(s.modules[1].hasOwnSettings)
        assertEquals("198.51.100.24", s.check?.exitIp)
        assertEquals("PL", s.check?.country)
        assertEquals(1, s.routeCounts.tunnel)
        assertEquals(
            listOf(TunnelEvent.Kind.Restored, TunnelEvent.Kind.DownBlocked, TunnelEvent.Kind.Profile, null),
            s.events.map { it.kind },
        )
        assertEquals(listOf(TunnelBroken("acc_7q2mxk", TunnelProfileError.Unreadable)), s.broken)
        assertTrue(s.modules[0].sessions.isEmpty())
    }

    @Test
    fun aFamilysSessionsDecodeWithGonePeopleAndUnknownStates() {
        val s = decode(FAMILY_JSON)
        assertEquals(TunnelPhase.Empty, s.phase)
        assertTrue(s.killSwitch && s.events.isEmpty() && s.broken.isEmpty())
        val m = s.modules[0]
        assertEquals(false, m.killSwitch)
        assertTrue(m.hasOwnSettings)
        assertEquals(TunnelSetting.Source.Override, m.effectiveKillSwitch.source)
        assertEquals(TunnelSetting(true, TunnelSetting.Source.Module), m.defaultKillSwitch)
        assertEquals(listOf("Alice", "", "Odd"), s.sessions.map { it.name })
        assertEquals(TunnelRoute.State.Direct, s.sessions[0].route?.state)
        assertNull(s.sessions[1].route)
        assertNull("a gone person has no colour", s.sessions[1].color)
        assertNull("a colour outside the palette is dropped", s.sessions[2].color)
        assertEquals("an unknown route state reads as pending", TunnelRoute.State.Pending, s.sessions[2].route?.state)
        assertFalse(s.holds)
    }

    @Test
    fun phasesFollowTheProfileTheErrorAndTheStatus() {
        val s = decode(HUB_JSON)
        fun with(state: TunnelStatus.State) = s.copy(status = s.status?.copy(state = state)).phase
        assertEquals(TunnelPhase.Down, with(TunnelStatus.State.Down))
        assertEquals(TunnelPhase.Error, with(TunnelStatus.State.Error))
        assertEquals(TunnelPhase.Applying, with(TunnelStatus.State.Applying))
        val silent = s.copy(status = null)
        assertEquals(TunnelPhase.Applying, silent.phase)
        val refused = silent.copy(profileError = TunnelProfileError.Refused)
        assertEquals(TunnelPhase.ProfileError, refused.phase)
        assertEquals(TunnelPhase.Unavailable, refused.copy(available = false).phase)
        assertEquals(TunnelProfileError.TooMany, TunnelProfileError.fromWire("too_many"))
        assertEquals(TunnelProfileError.Other("later"), TunnelProfileError.fromWire("later"))
    }

    /** A value of the wrong type reads as its default, as in the iPhone app; `applied` left out is applied. */
    @Test
    fun aNewerHubsShapesReadAsTheirDefaults() {
        val s = decode(
            """{"scope":"orbit","available":"yes","applied":null,"kill_switch":1,"modules":null,"broken":null,
               "status":{"state":"warp"},"profile":{"address":"10.66.0.2","endpoint_host":"h.example.net","endpoint_port":"x"}}""",
        )
        assertEquals(TunnelScope.Family, s.scope)
        assertFalse(s.available)
        assertTrue(s.applied)
        assertFalse(s.killSwitch)
        assertEquals(TunnelStatus.State.Applying, s.status?.state)
        assertEquals("10.66.0.2", s.profile?.shortAddress)
        assertEquals("h.example.net", s.profile?.endpoint)
    }

    /** A row is named by its tab's title in the person's language, else English, else the manifest's name. */
    @Test
    fun aRowIsNamedByItsTabTitle() {
        val s = decode(HUB_JSON)
        assertEquals("Портал", s.modules[0].displayName("ru"))
        assertEquals("Portal BR", s.modules[0].displayName("pt-BR"))
        assertEquals("else English", "Portal", s.modules[0].displayName("de"))
        assertTrue(s.modules[1].title.isEmpty())
        assertEquals("no tab: the manifest's name", "School", s.modules[1].displayName("ru"))
    }

    /**
     * Every row lists the sessions its tick would end: an off row the workers the tunnel would take. Only the rows that
     * are on run through the tunnel (a removal or the kill switch ends theirs alone).
     */
    @Test
    fun anOffRowsSessionsEndOnlyByItsTick() {
        val s = decode(HUB_JSON)
        val off = s.modules[1]
        assertFalse(off.on)
        assertEquals(listOf("Alice", "Marek"), off.sessions.map { it.name })
        assertTrue(off.sessions.all { it.route == null })
        assertTrue("the sessions through the tunnel: the on rows' only", s.sessions.isEmpty())
        assertTrue("a tick on moves them", TunnelModuleUpdate(on = true, killSwitch = null, lan = true).endsSessions(off))
        assertFalse("an off row's kill switch moves nothing", TunnelModuleUpdate(on = false, killSwitch = true, lan = true).endsSessions(off))
        assertFalse("nor its home network", TunnelModuleUpdate(on = false, killSwitch = null, lan = false).endsSessions(off))
        assertTrue(off.endedByGeneralKillSwitch(true).isEmpty())
    }

    @Test
    fun whatAChangeOpensAndWhatItEnds() {
        val row = decode(FAMILY_JSON).modules[0]
        fun update(on: Boolean, killSwitch: Boolean?, lan: Boolean) = TunnelModuleUpdate(on, killSwitch, lan)
        assertTrue(update(true, false, true).opensHome(row))
        assertFalse("a switched-off module reaches nothing", update(false, false, true).opensHome(row))
        assertFalse("the home network keeps the exit address: no session ends", update(true, false, true).endsSessions(row))
        assertTrue(update(true, null, false).endsSessions(row))
        assertTrue(update(false, false, false).endsSessions(row))
        assertFalse("already open", update(true, false, true).opensHome(row.copy(lan = true)))
    }

    @Test
    fun aRefusedUploadCarriesItsProblems() {
        hub.enqueue(
            json(
                400,
                """{"error": "invalid_profile", "message": "refused", "problems": [
                    {"code": "conf_bad_address", "line": 3, "message": "x", "warning": false},
                    {"code": "conf_missing_section", "message": "y"},
                    {"code": "conf_dns_ignored", "line": 4, "message": "z", "warning": true}]}""",
            ),
        )
        val error = hubError { client().uploadTunnelProfile(TunnelScope.Family, CONF) }
        val problems = TunnelProblem.of(error)
        assertEquals(listOf("conf_bad_address", "conf_missing_section", "conf_dns_ignored"), problems?.map { it.code })
        assertEquals(listOf(3, 0, 4), problems?.map { it.line })
        assertEquals("a warning is told apart", listOf(false, false, true), problems?.map { it.warning })
        assertNull(TunnelProblem.of(HubError(HubErrorCode.Invalid)))
        assertNull(TunnelProblem.of(IllegalStateException()))
    }

    // Requests

    private fun expectSigned(method: String, path: String, body: String? = null) {
        val request = hub.last
        assertEquals(method, request.method)
        assertEquals(path, request.url.encodedPath)
        assertNotNull(request.headers["Authorization"])
        assertEquals("1".takeIf { method != "GET" }, request.headers["X-Family-Hub"])
        if (body != null) assertEquals(body, request.body!!.utf8())
    }

    @Test
    fun theRoutesGoUnderTheScopesPrefix() = runBlocking {
        for (scope in TunnelScope.entries) {
            hub.answer { json(200, HUB_JSON) }
            val client = client()
            val p = if (scope == TunnelScope.Family) "/api/account/tunnel" else "/api/admin/tunnel"
            client.tunnel(scope)
            expectSigned("GET", p)
            client.uploadTunnelProfile(scope, "[Interface]\n")
            expectSigned("PUT", "$p/profile", """{"conf":"[Interface]\n"}""")
            client.setTunnelKillSwitch(scope, on = true)
            // No general lan, ever.
            expectSigned("PUT", "$p/settings", """{"kill_switch":true}""")
            client.setTunnelModule(scope, "browser", TunnelModuleUpdate(on = true, killSwitch = null, lan = false))
            // The row is sent whole, its default as an explicit null.
            expectSigned("PUT", "$p/modules/browser", """{"kill_switch":null,"lan":false,"on":true}""")
            client.setTunnelModule(scope, "browser", TunnelModuleUpdate(on = false, killSwitch = false, lan = true))
            expectSigned("PUT", "$p/modules/browser", """{"kill_switch":false,"lan":true,"on":false}""")
        }
    }

    @Test
    fun theCheckRemovalsAndBrokenTunnels() = runBlocking {
        hub.answer { request ->
            if (request.method == "DELETE") {
                noContent()
            } else {
                json(200, """{"ok": true, "exit_ip": "203.0.113.7", "country": "PL", "colo": "WAW", "error": "", "at": "2026-12-22T11:15:02.000Z"}""")
            }
        }
        val client = client()
        val check = client.checkTunnel(TunnelScope.Family)
        assertTrue(check.ok)
        assertEquals("203.0.113.7", check.exitIp)
        assertNotNull(check.at)
        expectSigned("POST", "/api/account/tunnel/check")
        client.removeTunnel(TunnelScope.Family)
        expectSigned("DELETE", "/api/account/tunnel")
        client.removeBrokenTunnel("acc_7q2mxk")
        expectSigned("DELETE", "/api/admin/tunnel/families/acc_7q2mxk")
    }

    /**
     * A hub from before tunnels has no route: its Go mux answers a plain-text 404. That is "no tunnels", never a hub that
     * is down: the app would show its connection banner for that.
     */
    @Test
    fun anOlderHubHasNoTunnels() {
        for (answer in listOf(MockResponse.Builder().code(404).body("404 page not found\n").build(), json(404, """{"error":"not_found","message":"no"}"""))) {
            hub.enqueue(answer)
            val error = hubError { client().tunnel(TunnelScope.Family) }
            assertEquals(HubErrorCode.NotFound, error.code)
            assertFalse(error.isConnectivity)
        }
        hub.enqueue(html(502))
        assertTrue("a proxy's page is still a hub that is down", hubError { client().tunnel(TunnelScope.Family) }.isConnectivity)
    }

    /** What an error says of itself, which a log may print, never quotes the profile that was sent. */
    @Test
    fun noErrorOfAnUploadQuotesTheProfile() {
        val answers = listOf(
            json(400, """{"error": "invalid_profile", "message": "refused", "problems": []}"""),
            json(403, """{"error": "step_up_required", "message": "this needs a fresh passkey"}"""),
            json(200, """{"modules": 7}"""),
            html(502),
        )
        for (answer in answers) {
            hub.enqueue(answer)
            val error = hubError { client().uploadTunnelProfile(TunnelScope.Family, CONF) }
            assertFalse(SECRET in error.stackTraceToString())
        }
    }

    private companion object {
        const val SECRET = "c2VjcmV0c2VjcmV0c2VjcmV0c2VjcmV0c2VjcmV0c2U="
        const val CONF = "[Interface]\nPrivateKey = $SECRET\n"

        /** DESIGN.md §8.12's sample: `lan` per row, only the kill switch in `effective` and `defaults`. */
        const val HUB_JSON = """
            {
              "scope": "hub", "available": true, "reason": "",
              "profile": {"type": "wireguard", "address": "10.66.0.2/32", "endpoint_host": "vpn.example.net", "endpoint_port": 51820,
                "peer_fingerprint": "xTIBA5rb", "preshared_key": true, "keepalive": 25, "mtu": 0,
                "warnings": [{"code": "conf_ipv6_dropped", "line": 3, "message": "the IPv6 address is left out", "warning": true}],
                "uploaded_at": "2026-12-21T20:00:00.000Z"},
              "kill_switch": false,
              "modules": [
                {"id": "portal", "name": "Portal", "title": {"en": "Portal", "ru": "Портал", "pt-BR": "Portal BR"},
                 "eligible": true, "on": true, "kill_switch": null, "lan": false,
                 "effective": {"kill_switch": {"value": true, "source": "module"}},
                 "defaults": {"kill_switch": {"value": true, "source": "module"}},
                 "route": {"state": "tunnel", "since": "2026-12-21T20:10:00.000Z", "error": "", "error_code": ""},
                 "sessions": []},
                {"id": "school", "name": "School", "eligible": true, "on": false, "kill_switch": null, "lan": true,
                 "effective": {"kill_switch": {"value": false, "source": "tunnel"}},
                 "defaults": {"kill_switch": {"value": false, "source": "tunnel"}},
                 "route": null,
                 "sessions": [{"person": "per_a", "name": "Alice", "color": 1, "route": null},
                              {"person": "per_m", "name": "Marek", "color": 0, "route": null}]}
              ],
              "check": {"ok": true, "exit_ip": "198.51.100.24", "country": "PL", "colo": "WAW", "error": "", "at": "2026-12-21T20:15:02.000Z"},
              "route_counts": {"tunnel": 1, "pending": 0, "blocked": 0, "direct": 0, "error": 0},
              "status": {"state": "up", "latest_handshake": "2026-12-21T20:15:02.000Z", "down_since": null, "rx_bytes": 123456,
                "tx_bytes": 65432, "error": "", "error_code": ""},
              "status_at": "2026-12-21T20:15:20.000Z",
              "applied": true,
              "incident": null,
              "events": [{"kind": "restored", "at": "2026-12-21T20:31:00.000Z"}, {"kind": "down_blocked", "at": "2026-12-21T20:12:00.000Z"},
                {"kind": "profile", "at": "2026-12-21T20:00:00.000Z"}, {"kind": "a_newer_kind", "at": "2026-12-21T19:00:00.000Z"}],
              "updated_at": "2026-12-21T20:10:00.000Z",
              "updated_by": "per_x",
              "broken": [{"account": "acc_7q2mxk", "error": "unreadable"}]
            }"""

        const val FAMILY_JSON = """
            {"scope": "family", "available": true, "reason": "", "profile": null, "kill_switch": true,
             "modules": [{"id": "browser", "name": "Browser", "title": {"en": "Browser", "ru": "Браузер"}, "eligible": true, "on": true, "kill_switch": false, "lan": false,
               "effective": {"kill_switch": {"value": false, "source": "override"}},
               "defaults": {"kill_switch": {"value": true, "source": "module"}}, "route": null,
               "sessions": [{"person": "per_alice", "name": "Alice", "color": 1,
                             "route": {"state": "direct", "since": "2026-12-22T11:12:00.000Z", "error": "", "error_code": ""}},
                            {"person": "per_gone", "name": "", "color": null, "route": null},
                            {"person": "per_odd", "name": "Odd", "color": 99, "route": {"state": "teleported"}}]}],
             "check": null, "route_counts": {"tunnel": 0, "pending": 2, "blocked": 0, "direct": 1, "error": 0},
             "status": null, "applied": true, "incident": null, "events": null}"""
    }
}
