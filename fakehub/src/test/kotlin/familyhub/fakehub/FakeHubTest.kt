package familyhub.fakehub

import familyhub.hubkit.client.HubError
import familyhub.hubkit.client.HubErrorCode
import familyhub.hubkit.client.HubOrigin
import familyhub.hubkit.discovery.Discovery
import familyhub.hubkit.discovery.DiscoveryFetch
import familyhub.hubkit.discovery.DiscoveryVerdict
import familyhub.hubkit.models.ModuleAccess
import familyhub.hubkit.models.RecoveryState
import familyhub.hubkit.models.Role
import familyhub.hubkit.models.SessionKind
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Assert.fail
import org.junit.Test
import java.time.Duration
import java.time.Instant

class FakeHubTest {
    private var clock = Instant.parse("2026-12-12T12:00:00Z")

    private fun hub(scenario: Scenario, conditions: FakeHub.Conditions = FakeHub.Conditions()) =
        FakeHub(scenario, conditions, now = { clock })

    private fun failure(block: suspend () -> Unit): HubError = runBlocking {
        try {
            block()
            fail("the call should have thrown")
            error("unreachable")
        } catch (e: HubError) {
            e
        }
    }

    @Test
    fun theWiresOfTheScenariosAreTheWebMocksNamesAndTheAndroidOnes() {
        assertEquals(
            listOf(
                "default", "member", "signed-out", "fresh", "trouble",
                "personal", "personal-member", "personal-off", "personal-off-owner", "personal-hidden",
            ),
            Scenario.entries.map { it.wire },
        )
        Scenario.entries.forEach { assertEquals(it, Scenario.fromWire(it.wire)) }
        assertNull(Scenario.fromWire("pending-recovery"))
    }

    // default

    @Test
    fun defaultIsAliceTheOwnerAndSuperadmin() = runBlocking {
        val me = hub(Scenario.Default).me()

        assertEquals("Алиса", me.person.name)
        assertEquals(Role.Owner, me.person.role)
        assertTrue(me.person.superadmin)
        assertEquals("acc_family", me.account.id)
        assertEquals("Наша семья", me.account.name)
        assertNull(me.stepUpUntil)
        assertNull(me.pendingRecovery)
    }

    @Test
    fun defaultAccountHoldsTheFamilyInvitesAndModulesTheOwnerSees() = runBlocking {
        val account = hub(Scenario.Default).account()

        assertEquals(listOf("Алиса", "Боб"), account.members.map { it.name })
        assertEquals(listOf(true, false), account.members.map { it.you })
        // The owner may recover a member, not themselves.
        assertEquals(RecoveryState.NotAllowed, account.members[0].recovery)
        assertEquals(RecoveryState.Allowed(null), account.members[1].recovery)
        assertEquals(listOf("Бабушка"), account.invites.map { it.name })
        assertEquals(listOf("school", "photos"), account.modules.map { it.id })
        val school = account.modules[0]
        assertTrue(school.enabled && school.configured && school.healthy)
        assertEquals("https://hub.example.org/mcp/school", school.mcpUrl)
        assertEquals(ModuleAccess.All, school.access)
        assertEquals(ModuleAccess.selected(listOf("per_bob")), account.modules[1].access)
        assertTrue(account.leaving.isEmpty())
    }

    @Test
    fun onlyTheSchoolDiaryHasATabAndItIsPinned() = runBlocking {
        val modules = hub(Scenario.Default).account().modules

        val tab = modules[0].tab
        assertEquals("Diary", tab?.label("en"))
        assertEquals("Дневник", tab?.label("ru"))
        assertEquals(true, tab?.pinned)
        assertNull(modules[1].tab)
    }

    @Test
    fun defaultPasskeysAreAlicesWithTheAppsOneNamed() = runBlocking {
        val passkeys = hub(Scenario.Default).passkeys()

        assertEquals(listOf("iPhone", "MacBook Pro", "Family Hub AI"), passkeys.map { it.name })
        assertEquals(listOf(null, null, "Family Hub AI"), passkeys.map { it.app })
    }

    @Test
    fun defaultSessionsListTheCurrentFirst() = runBlocking {
        val sessions = hub(Scenario.Default).sessions()

        assertEquals(listOf("ses_phone22222222222", "ses_laptop2222222222"), sessions.map { it.id })
        assertEquals(listOf(true, false), sessions.map { it.current })
        assertEquals(listOf(SessionKind.App, SessionKind.Browser), sessions.map { it.kind })
        assertEquals(listOf("Family Hub AI on iPhone", "Chrome on Mac"), sessions.map { it.label })
    }

    @Test
    fun aSessionIdleForTwelveHoursIsLeftOutButTheCallersOwnStays() = runBlocking {
        val hub = hub(Scenario.Default)
        clock = clock.plus(Duration.ofHours(13))

        // The laptop was last seen 8 hours before; 13 hours later the call moves only the caller's own mark.
        assertEquals(listOf("ses_phone22222222222"), hub.sessions().map { it.id })
    }

    // member

    @Test
    fun memberIsBobWhoSeesNoInvitesAndNoAccessLists() = runBlocking {
        val hub = hub(Scenario.Member)
        val me = hub.me()
        val account = hub.account()

        assertEquals("Боб", me.person.name)
        assertEquals(Role.Member, me.person.role)
        assertFalse(me.person.superadmin)
        assertTrue(account.invites.isEmpty())
        assertEquals(listOf("school", "photos"), account.modules.map { it.id })
        assertTrue(account.modules.all { it.access == null })
        assertTrue(account.members.all { it.recovery == RecoveryState.NotAllowed })
        assertEquals(listOf("iPhone"), hub.passkeys().map { it.name })
        assertEquals(listOf("ses_bobphone22222222"), hub.sessions().map { it.id })
    }

    // signed-out

    @Test
    fun signedOutAnswersNoSessionToEveryReadButDiscovery() {
        val hub = hub(Scenario.SignedOut)

        val errors = listOf(
            failure { hub.me() },
            failure { hub.account() },
            failure { hub.passkeys() },
            failure { hub.sessions() },
        )
        errors.forEach {
            assertEquals(HubErrorCode.NoSession, it.code)
            assertEquals(401, it.status)
        }
        assertTrue(runBlocking { hub.discovery() } is DiscoveryFetch.Document)
    }

    @Test
    fun endingTheSessionSignsTheHubOut() {
        val hub = hub(Scenario.Default)
        runBlocking { hub.me() }

        hub.endSession()

        assertEquals(HubErrorCode.NoSession, failure { hub.me() }.code)
    }

    // fresh

    @Test
    fun freshIsAliceAloneWithNoModules() = runBlocking {
        val hub = hub(Scenario.Fresh)
        val account = hub.account()

        assertEquals(listOf("Алиса"), account.members.map { it.name })
        assertTrue(account.modules.isEmpty())
        assertTrue(account.invites.isEmpty())
        assertEquals(3, hub.passkeys().size)
    }

    // trouble

    @Test
    fun troubleSchoolRefusesTheSavedLoginAndThePhotoAlbumDoesNotAnswer() = runBlocking {
        val (school, photos) = hub(Scenario.Trouble).account().modules

        assertTrue(school.enabled)
        assertFalse(school.configured)
        assertFalse(school.healthy)
        assertTrue(photos.enabled)
        assertTrue(photos.configured)
        assertFalse(photos.healthy)
    }

    // discovery, step-up

    @Test
    fun discoveryNamesTheOriginTheRpIdAndTheCsrfHeader() = runBlocking {
        val hub = FakeHub(origin = "https://family.example.com:8443", now = { clock })

        val fetch = hub.discovery() as DiscoveryFetch.Document
        val gatekeeper = fetch.document.gatekeeper

        assertEquals("https://family.example.com:8443", gatekeeper.publicUrl)
        assertEquals("family.example.com", gatekeeper.rpId)
        assertEquals("X-Family-Hub", gatekeeper.csrfHeader)
        assertEquals(1, fetch.document.apiLevel)
        assertEquals(1, gatekeeper.nativeLevel)
        assertTrue(gatekeeper.nativeSessions)
        assertTrue(fetch.document.tabPins)
    }

    @Test
    fun discoveryModesGiveEveryVerdict() = runBlocking {
        val origin = HubOrigin.parse("https://hub.example.org")!!
        suspend fun verdict(mode: FakeHub.DiscoveryMode): DiscoveryVerdict =
            Discovery.verdict(hub(Scenario.Default, FakeHub.Conditions(discovery = mode)).discovery(), origin)

        val ok = verdict(FakeHub.DiscoveryMode.Current) as DiscoveryVerdict.Ok
        assertEquals("X-Family-Hub", ok.document.gatekeeper.csrfHeader)
        assertEquals(DiscoveryVerdict.HubTooOld(null), verdict(FakeHub.DiscoveryMode.Missing))
        assertTrue(verdict(FakeHub.DiscoveryMode.ApiLevel(2)) is DiscoveryVerdict.AppTooOld)
        assertTrue((verdict(FakeHub.DiscoveryMode.ApiLevel(0)) as DiscoveryVerdict.HubTooOld).document != null)
        assertTrue(verdict(FakeHub.DiscoveryMode.NativeSessionsOff) is DiscoveryVerdict.NotAllowed)
    }

    @Test
    fun discoverySaysAppConnectAndAppAttestWhenSwitchedOn() = runBlocking {
        suspend fun gatekeeper(conditions: FakeHub.Conditions) =
            (hub(Scenario.Default, conditions).discovery() as DiscoveryFetch.Document).document.gatekeeper

        val plain = gatekeeper(FakeHub.Conditions())
        assertFalse(plain.appConnect || plain.appAttest || plain.appConnectAvailable)
        assertTrue(gatekeeper(FakeHub.Conditions(appConnect = true)).appConnectAvailable)
        val attested = gatekeeper(FakeHub.Conditions(appConnect = true, appAttest = true))
        assertTrue(attested.appConnect && attested.appAttest)
        assertFalse(attested.appConnectAvailable)
    }

    @Test
    fun aFreshStepUpShowsInMeForFiveMinutes() = runBlocking {
        val hub = FakeHub(now = { clock }, stepUpFresh = true)

        assertEquals(clock.plus(Duration.ofMinutes(5)), hub.me().stepUpUntil)

        clock = clock.plus(Duration.ofMinutes(6))
        assertNull(hub.me().stepUpUntil)

        hub.grantStepUp()
        assertEquals(clock.plus(Duration.ofMinutes(5)), hub.me().stepUpUntil)

        hub.expireStepUp()
        assertNull(hub.me().stepUpUntil)
    }

    // conditions

    @Test
    fun offlineMakesEveryCallThrowOffline() {
        val hub = hub(Scenario.Default, FakeHub.Conditions(offline = true))

        val errors = listOf(
            failure { hub.discovery() },
            failure { hub.me() },
            failure { hub.account() },
            failure { hub.passkeys() },
            failure { hub.sessions() },
        )
        errors.forEach {
            assertEquals(HubErrorCode.Offline, it.code)
            assertTrue(it.isConnectivity)
        }
    }

    @Test
    fun unreachableMakesEveryCallThrowA502WithNoJson() {
        val hub = hub(Scenario.Default, FakeHub.Conditions(unreachable = true))

        val errors = listOf(failure { hub.discovery() }, failure { hub.me() }, failure { hub.account() })
        errors.forEach {
            assertEquals(HubErrorCode.Unreachable, it.code)
            assertEquals(502, it.status)
        }
    }

    @Test
    fun offlineBeatsUnreachable() {
        val hub = hub(Scenario.Default, FakeHub.Conditions(offline = true, unreachable = true))

        assertEquals(HubErrorCode.Offline, failure { hub.me() }.code)
    }

    @Test
    fun conditionsChangeWhileTheHubRuns() = runBlocking {
        val hub = hub(Scenario.Default)
        hub.me()

        hub.update { it.copy(offline = true) }
        assertEquals(HubErrorCode.Offline, failure { hub.me() }.code)

        hub.setConditions(FakeHub.Conditions())
        assertEquals("Алиса", hub.me().person.name)
    }

    // latency

    @Test
    fun latencyDelaysEveryAnswer() = runBlocking {
        val hub = FakeHub(latency = Duration.ofMillis(60), now = { clock })

        val started = System.nanoTime()
        hub.me()
        val tookMs = (System.nanoTime() - started) / 1_000_000

        assertTrue("took $tookMs ms", tookMs >= 55)
    }

    @Test
    fun latencyComesBeforeTheConditionsSoOfflineIsSlowToo() {
        val hub = FakeHub(conditions = FakeHub.Conditions(offline = true), latency = Duration.ofMillis(60), now = { clock })

        val started = System.nanoTime()
        failure { hub.me() }
        val tookMs = (System.nanoTime() - started) / 1_000_000

        assertTrue("took $tookMs ms", tookMs >= 55)
    }

    // invites

    @Test
    fun anOwnerRevokesAnInviteAndItIsGone() = runBlocking {
        val hub = hub(Scenario.Default)
        assertEquals(listOf("Бабушка"), hub.account().invites.map { it.name })
        hub.deleteInvite("inv_grandma")
        assertTrue(hub.account().invites.isEmpty())
        assertEquals(HubErrorCode.NotFound, failure { hub.deleteInvite("inv_grandma") }.code)
    }

    @Test
    fun aMemberAndAnotherFamilysOwnerCannotRevokeAnInvite() {
        assertEquals(HubErrorCode.Forbidden, failure { hub(Scenario.Member).deleteInvite("inv_grandma") }.code)
        // «Анна»'s invite belongs to another family: it is not found for Alice.
        assertEquals(HubErrorCode.NotFound, failure { hub(Scenario.Default).deleteInvite("inv_anna") }.code)
    }

    @Test
    fun aHubWithRecoveryOffSaysSoInDiscovery() = runBlocking {
        suspend fun recovery(hub: FakeHub): Boolean {
            val fetch = hub.discovery() as DiscoveryFetch.Document
            return fetch.document.gatekeeper.recovery
        }
        assertTrue(recovery(hub(Scenario.Default)))
        assertFalse(recovery(hub(Scenario.Default, FakeHub.Conditions(recoveryOff = true))))
    }
}
