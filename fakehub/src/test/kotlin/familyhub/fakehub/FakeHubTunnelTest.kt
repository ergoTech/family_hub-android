package familyhub.fakehub

import familyhub.hubkit.client.HubError
import familyhub.hubkit.client.HubErrorCode
import familyhub.hubkit.models.TunnelEvent
import familyhub.hubkit.models.TunnelModuleUpdate
import familyhub.hubkit.models.TunnelPhase
import familyhub.hubkit.models.TunnelProblem
import familyhub.hubkit.models.TunnelRoute
import familyhub.hubkit.models.TunnelScope
import familyhub.hubkit.models.TunnelSetting
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import java.time.Duration
import java.time.Instant

/**
 * The fake hub's tunnels: the cases of `fh:ios/HubKit/Tests/HubKitTests/Models/TunnelTests.swift` (family-hub v1.23.0)
 * from "The fake hub" on. The hub's own rules are `fh:docs/DESIGN.md` §8.12.
 */
class FakeHubTunnelTest {
    private var clock = Instant.ofEpochSecond(1_766_402_400)

    private fun hub(scenario: Scenario = Scenario.Default, stepUpFresh: Boolean = true) =
        FakeHub(scenario, now = { clock }, stepUpFresh = stepUpFresh)

    private fun error(block: suspend () -> Unit): HubError = runBlocking {
        try {
            block()
        } catch (e: HubError) {
            return@runBlocking e
        }
        throw AssertionError("no HubError")
    }

    @Test
    fun aHubThatOffersNoTunnelAnswers404() {
        for (scope in TunnelScope.entries) assertEquals(HubErrorCode.NotFound, error { hub().tunnel(scope) }.code)
    }

    @Test
    fun aMemberIsRefusedTheFamilysTunnel() {
        val hub = hub(Scenario.Member)
        hub.offerTunnel(FakeTunnelSample.Up)
        assertEquals(HubErrorCode.Forbidden, error { hub.tunnel(TunnelScope.Family) }.code)
        hub.offerTunnel(FakeTunnelSample.Hub)
        assertEquals("nor the hub's", HubErrorCode.Forbidden, error { hub.tunnel(TunnelScope.Hub) }.code)
    }

    @Test
    fun anUploadAsksForTheStepUpRefusesABadProfileAndComesUp() = runBlocking {
        val hub = hub(stepUpFresh = false)
        hub.offerTunnel(FakeTunnelSample.Empty)
        val family = TunnelScope.Family
        assertEquals(HubErrorCode.StepUpRequired, error { hub.uploadTunnelProfile(family, FakeHub.GOOD_TUNNEL_CONF) }.code)
        hub.grantStepUp()
        val refused = error { hub.uploadTunnelProfile(family, FakeHub.BAD_TUNNEL_CONF) }
        assertEquals(listOf(3, 6, 11), TunnelProblem.of(refused)?.map { it.line })
        val narrow = error { hub.uploadTunnelProfile(family, FakeHub.GOOD_TUNNEL_CONF.replace("0.0.0.0/0", "10.0.0.0/8")) }
        assertEquals(
            "the warnings are among the problems",
            listOf("conf_dns_ignored" to true, "conf_not_full_tunnel" to false),
            TunnelProblem.of(narrow)?.map { it.code to it.warning },
        )
        val s = hub.uploadTunnelProfile(family, FakeHub.GOOD_TUNNEL_CONF)
        assertEquals(TunnelPhase.Applying, s.phase)
        assertFalse(s.applied)
        assertEquals("vpn.example.net", s.profile?.endpointHost)
        assertEquals(TunnelEvent.Kind.Profile, s.events.first().kind)
        clock = clock.plus(FakeHub.TUNNEL_APPLY).plusMillis(500)
        assertEquals(TunnelPhase.Up, hub.tunnel(family).phase)
    }

    /** `fh:internal/tunnels/profile.go`: past `MaxProfileBytes` the whole profile is one unreadable one. */
    @Test
    fun aProfilePastTheLimitIsRefusedWhole() {
        val hub = hub()
        hub.offerTunnel(FakeTunnelSample.Empty)
        val large = FakeHub.GOOD_TUNNEL_CONF + "\n#" + "x".repeat(8192)
        val problems = TunnelProblem.of(error { hub.uploadTunnelProfile(TunnelScope.Family, large) })!!
        assertEquals(listOf(TunnelProblem.PARSE to 0), problems.map { it.code to it.line })
    }

    @Test
    fun theKillSwitchFollowsItsPrecedenceAndEndsMovedSessions() = runBlocking {
        val hub = hub()
        hub.offerTunnel(FakeTunnelSample.Up)
        var s = hub.tunnel(TunnelScope.Family)
        assertEquals(TunnelSetting(true, TunnelSetting.Source.Module), s.modules[0].effectiveKillSwitch)
        assertEquals(2, s.sessions.size)
        s = hub.setTunnelKillSwitch(TunnelScope.Family, on = true)
        assertEquals("the module's own default wins over the general switch: nothing moved", 2, s.sessions.size)
        s = hub.setTunnelModule(TunnelScope.Family, "browser", TunnelModuleUpdate(on = true, killSwitch = false, lan = false))
        assertEquals(TunnelSetting(false, TunnelSetting.Source.Override), s.modules[0].effectiveKillSwitch)
        assertEquals(TunnelSetting(true, TunnelSetting.Source.Module), s.modules[0].defaultKillSwitch)
        assertTrue("a kill-switch change ends the module's sessions", s.sessions.isEmpty())
        assertEquals("module browser on=true kill_switch=false lan=false", hub.tunnelWrites().last())
    }

    @Test
    fun openingTheHomeNetworkAsksForTheStepUpAndEndsNoSession() = runBlocking {
        val hub = hub(stepUpFresh = false)
        hub.offerTunnel(FakeTunnelSample.Up)
        val open = TunnelModuleUpdate(on = true, killSwitch = null, lan = true)
        assertEquals(HubErrorCode.StepUpRequired, error { hub.setTunnelModule(TunnelScope.Family, "browser", open) }.code)
        hub.grantStepUp()
        var s = hub.setTunnelModule(TunnelScope.Family, "browser", open)
        assertTrue(s.modules[0].lan)
        assertEquals(2, s.sessions.size)
        hub.expireStepUp()
        s = hub.setTunnelModule(TunnelScope.Family, "browser", open.copy(lan = false))
        assertFalse("closing it never asks", s.modules[0].lan)
    }

    @Test
    fun theCheckIsRateLimitedAndNeedsAnAppliedProfile() = runBlocking {
        val hub = hub()
        val family = TunnelScope.Family
        hub.offerTunnel(FakeTunnelSample.Empty)
        assertEquals(HubErrorCode.Other("no_profile"), error { hub.checkTunnel(family) }.code)
        hub.offerTunnel(FakeTunnelSample.Connecting)
        assertEquals(HubErrorCode.Other("not_applied"), error { hub.checkTunnel(family) }.code)
        hub.offerTunnel(FakeTunnelSample.Up)
        repeat(6) { assertTrue(hub.checkTunnel(family).ok) }
        assertEquals(HubErrorCode.RateLimited, error { hub.checkTunnel(family) }.code)
        clock = clock.plus(Duration.ofMinutes(1))
        assertTrue("a minute later it answers again", hub.checkTunnel(family).ok)
    }

    @Test
    fun removingAndTheHubsBrokenTunnels() = runBlocking {
        val hub = hub()
        hub.offerTunnel(FakeTunnelSample.Up)
        hub.removeTunnel(TunnelScope.Family)
        val s = hub.tunnel(TunnelScope.Family)
        assertEquals(TunnelPhase.Empty, s.phase)
        assertTrue(s.sessions.isEmpty() && s.events.isEmpty())
        assertEquals(1, s.modules.size)
        hub.offerTunnel(FakeTunnelSample.Hub)
        val h = hub.tunnel(TunnelScope.Hub)
        assertEquals(6, h.modules.size)
        assertEquals(1, h.broken.size)
        assertEquals(1, h.routeCounts.error)
        assertEquals(1, h.routeCounts.pending)
        assertTrue(h.modules.first { it.id == "vault" }.lan)
        hub.removeBrokenTunnel("acc_7q2mxk")
        assertTrue(hub.tunnel(TunnelScope.Hub).broken.isEmpty())
        assertEquals(HubErrorCode.NotFound, error { hub.removeBrokenTunnel("acc_7q2mxk") }.code)
    }

    /** `DESIGN.md` §8.12: an upload, a removal and a broken tunnel's removal need the step-up; a check and a tick do not. */
    @Test
    fun theWritesThatAskForTheStepUp() {
        val hub = hub(stepUpFresh = false)
        hub.offerTunnel(FakeTunnelSample.Up)
        hub.offerTunnel(FakeTunnelSample.Hub)
        for (scope in TunnelScope.entries) {
            assertEquals(HubErrorCode.StepUpRequired, error { hub.uploadTunnelProfile(scope, FakeHub.GOOD_TUNNEL_CONF) }.code)
            assertEquals(HubErrorCode.StepUpRequired, error { hub.removeTunnel(scope) }.code)
        }
        assertEquals(HubErrorCode.StepUpRequired, error { hub.removeBrokenTunnel("acc_7q2mxk") }.code)
        assertTrue(hub.tunnelWrites().isEmpty())
        runBlocking {
            hub.checkTunnel(TunnelScope.Family)
            hub.setTunnelKillSwitch(TunnelScope.Hub, on = false)
            hub.setTunnelModule(TunnelScope.Hub, "notes", TunnelModuleUpdate(on = true, killSwitch = null, lan = false))
        }
        assertEquals(3, hub.tunnelWrites().size)
    }

    @Test
    fun everySampleHasItsPhase() = runBlocking {
        for (sample in FakeTunnelSample.entries) {
            val hub = hub()
            hub.offerTunnel(sample)
            val s = hub.tunnel(sample.scope)
            val expected = when (sample) {
                FakeTunnelSample.Empty, FakeTunnelSample.HubEmpty -> TunnelPhase.Empty
                FakeTunnelSample.Connecting -> TunnelPhase.Applying
                FakeTunnelSample.Up, FakeTunnelSample.Hub -> TunnelPhase.Up
                FakeTunnelSample.DownBlocked, FakeTunnelSample.DownDirect, FakeTunnelSample.HubDown -> TunnelPhase.Down
                FakeTunnelSample.Error -> TunnelPhase.Error
                FakeTunnelSample.Unavailable -> TunnelPhase.Unavailable
                FakeTunnelSample.ProfileError -> TunnelPhase.ProfileError
            }
            assertEquals(sample.wire, expected, s.phase)
            when (sample) {
                FakeTunnelSample.DownBlocked -> assertTrue(s.holds)
                FakeTunnelSample.DownDirect -> assertTrue(!s.holds && s.modules[0].hasOwnSettings)
                FakeTunnelSample.HubDown -> assertEquals(2 to 1, s.routeCounts.blocked to s.routeCounts.direct)
                else -> Unit
            }
        }
    }

    /** Android's own: the iPhone app's demo has no tunnels. */
    @Test
    fun theDemoHasBothTunnelsUp() = runBlocking {
        val hub = hub(Scenario.Demo)
        val family = hub.tunnel(TunnelScope.Family)
        assertEquals(TunnelPhase.Up, family.phase)
        assertEquals(listOf("Alice", "Sam"), family.sessions.map { it.name })
        assertEquals("the people's colours of the family", hub.account().peopleColors!!.let { listOf(it["per_alice"], it["per_sam"]) }, family.sessions.map { it.color })
        val hubs = hub.tunnel(TunnelScope.Hub)
        assertEquals(TunnelPhase.Up, hubs.phase)
        assertTrue(hubs.modules.filter { it.on }.all { it.route?.state == TunnelRoute.State.Tunnel })
        val installed = hub.adminModules().map { it.id }.toSet()
        assertTrue(installed.containsAll((family.modules + hubs.modules).map { it.id }))
    }
}
