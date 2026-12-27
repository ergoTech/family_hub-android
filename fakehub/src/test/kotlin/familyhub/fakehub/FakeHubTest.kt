package familyhub.fakehub

import familyhub.hubkit.client.HubError
import familyhub.hubkit.client.HubErrorCode
import familyhub.hubkit.client.HubOrigin
import familyhub.hubkit.discovery.Discovery
import familyhub.hubkit.discovery.DiscoveryFetch
import familyhub.hubkit.discovery.DiscoveryVerdict
import familyhub.hubkit.models.DeployRequest
import familyhub.hubkit.models.JobState
import familyhub.hubkit.models.ModuleAccess
import familyhub.hubkit.models.ModuleDataChoice
import familyhub.hubkit.models.ModuleVisibility
import familyhub.hubkit.models.PlanRequest
import familyhub.hubkit.models.ReleaseState
import familyhub.hubkit.models.TelegramUpdate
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
    fun theWiresOfTheScenariosAreTheWebMocksNamesTheAdminPlanProblemsAndTheAndroidOnes() {
        assertEquals(
            listOf(
                "default", "member", "signed-out", "fresh", "trouble", "plan-problems", "delete-fails", "delete-kept",
                "personal", "personal-member", "personal-off", "personal-off-owner", "personal-hidden", "demo",
                "leave-member", "leave-owner", "leave-last-owner", "leave-superadmin",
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

        assertEquals("Alice", me.person.name)
        assertEquals(Role.Owner, me.person.role)
        assertTrue(me.person.superadmin)
        assertEquals("acc_family", me.account.id)
        assertEquals("Our Family", me.account.name)
        assertNull(me.stepUpUntil)
        assertNull(me.pendingRecovery)
    }

    @Test
    fun defaultAccountHoldsTheFamilyInvitesAndModulesTheOwnerSees() = runBlocking {
        val account = hub(Scenario.Default).account()

        assertEquals(listOf("Alice", "Bob"), account.members.map { it.name })
        assertEquals(listOf(true, false), account.members.map { it.you })
        // The owner may recover a member, not themselves.
        assertEquals(RecoveryState.NotAllowed, account.members[0].recovery)
        assertEquals(RecoveryState.Allowed(null), account.members[1].recovery)
        assertEquals(listOf("Grandma"), account.invites.map { it.name })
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
        assertEquals("Щоденник", tab?.label("uk"))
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

        assertEquals("Bob", me.person.name)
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

        assertEquals(listOf("Alice"), account.members.map { it.name })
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
        assertTrue(gatekeeper(FakeHub.Conditions(appConnect = true, appAttest = true, androidKeyAttestation = true)).appConnectAvailable)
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
        assertEquals("Alice", hub.me().person.name)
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
        assertEquals(listOf("Grandma"), hub.account().invites.map { it.name })
        hub.deleteInvite("inv_grandma")
        assertTrue(hub.account().invites.isEmpty())
        assertEquals(HubErrorCode.NotFound, failure { hub.deleteInvite("inv_grandma") }.code)
    }

    @Test
    fun aMemberAndAnotherFamilysOwnerCannotRevokeAnInvite() {
        assertEquals(HubErrorCode.Forbidden, failure { hub(Scenario.Member).deleteInvite("inv_grandma") }.code)
        // "Anna"'s invite belongs to another family: it is not found for Alice.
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

    // The superadmin's deployer (the iOS `FakeHubTests` of the same names)

    private fun code(block: suspend () -> Unit): HubErrorCode? = runBlocking {
        try {
            block()
            null
        } catch (e: HubError) {
            e.code
        }
    }

    @Test
    fun aDeployJobMovesStepByStepAndTakesEffect() = runBlocking {
        val hub = FakeHub(Scenario.Default, now = { clock }, stepUpFresh = true)
        val release = hub.release("school", refresh = false)
        assertTrue(release.state == ReleaseState.Update && release.latest?.tag == "v1.5.0" && release.installed.version == "1.4.0")
        assertEquals(ReleaseState.Latest, hub.release("photos", refresh = false).state)
        assertEquals(ReleaseState.NoReleases, hub.release("hello", refresh = false).state)

        val plan = hub.plan(PlanRequest("github.com/example/school-module", "v1.5.0"))
        assertTrue(plan.allowed && plan.tag == "v1.5.0" && plan.manifest.version == "1.5.0")
        assertFalse(hub.plan(PlanRequest("github.com/evil/x", "main")).allowed)

        val job = hub.deploy("school", DeployRequest("github.com/example/school-module", plan.commit, plan.tag))
        assertEquals(JobState.Queued, job.state)
        assertEquals(listOf("fetch", "build", "sandbox", "swap"), job.steps.map { it.name })
        assertEquals(
            HubErrorCode.Conflict,
            code { hub.deploy("school", DeployRequest("github.com/example/school-module", plan.commit)) },
        )
        clock = clock.plusMillis(1500)
        val mid = hub.job(job.id)
        assertTrue(mid.state == JobState.Running && mid.steps[0].state == JobState.Succeeded && mid.steps[1].state == JobState.Running)
        clock = clock.plusSeconds(10)
        val done = hub.job(job.id)
        assertTrue(done.state == JobState.Succeeded && done.finishedAt != null)
        val school = hub.adminModules().first { it.id == "school" }
        assertTrue(school.version == "1.5.0" && school.tag == "v1.5.0")
        assertEquals(ReleaseState.Latest, hub.release("school", refresh = false).state)

        val broken = hub.deploy("broken", DeployRequest("github.com/example/broken-module", "a".repeat(40)))
        clock = clock.plusSeconds(10)
        val failed = hub.job(broken.id)
        assertTrue(failed.state == JobState.Failed && failed.steps[2].state == JobState.Failed && failed.steps[3].state == JobState.Queued)
        assertTrue(failed.logTail.contains("sandbox: the module failed its checks"))
    }

    @Test
    fun removeAndWipeKeptData() = runBlocking {
        val hub = FakeHub(Scenario.Default, now = { clock }, stepUpFresh = true)
        assertEquals(HubErrorCode.NotFound, code { hub.removeModule("weather", ModuleDataChoice.Keep, null) })
        assertEquals(HubErrorCode.Invalid, code { hub.removeModule("weather", ModuleDataChoice.Wipe, "x") })
        val wipe = hub.removeModule("weather", ModuleDataChoice.Wipe, "weather")!!
        clock = clock.plusSeconds(5)
        assertEquals(JobState.Succeeded, hub.job(wipe.id).state)
        assertTrue(hub.keptModules().isEmpty())
        assertNull(hub.removeModule("weather", ModuleDataChoice.Wipe, "weather"))

        hub.removeModule("hello", ModuleDataChoice.Keep, null)
        clock = clock.plusSeconds(5)
        assertEquals(listOf("school", "photos"), hub.adminModules().map { it.id })
    }

    @Test
    fun visibilitySecretsAndTelegram() = runBlocking {
        val hub = FakeHub(Scenario.Default, now = { clock }, stepUpFresh = true)
        val m = hub.setVisibility("hello", ModuleVisibility(all = false, accounts = listOf("acc_family")))
        assertEquals(listOf("acc_family"), m.visibility.accounts)
        assertTrue(hub.account().modules.map { it.id }.contains("hello"))
        hub.setSecrets("school", mapOf("API_TOKEN" to "x"))
        assertEquals(HubErrorCode.Invalid, code { hub.setSecrets("school", mapOf("bad name" to "x")) })

        assertEquals(HubErrorCode.Invalid, code { hub.testTelegram() })
        val tg = hub.updateTelegramSettings(TelegramUpdate(chatId = "@family_alerts", token = "123:abc", watched = listOf("school", "school", "photos")))
        assertTrue(tg.tokenSet && tg.watched == listOf("photos", "school"))
        hub.testTelegram()
        assertEquals(HubErrorCode.Invalid, code { hub.updateTelegramSettings(TelegramUpdate(chatId = "nope nope")) })
        assertEquals(5, hub.allowlist().patterns.size)
    }

    @Test
    fun aPlanCanComeBackWithFatalFindingsOrFail() = runBlocking {
        val hub = hub(Scenario.PlanProblems)
        val fatal = hub.plan(PlanRequest("github.com/example/fatal-module", "main"))
        assertTrue(fatal.allowed && fatal.problems.count { it.fatal } == 2)
        assertFalse("not the allowlist mismatch", fatal.problems.any { it.code == "allowlist" })

        val failure = failure { hub.plan(PlanRequest("github.com/example/unplannable-module", "main")) }
        assertTrue(failure.code == HubErrorCode.Upstream && failure.status == 502)

        // The default hub knows neither repo.
        assertFalse(hub(Scenario.Default).plan(PlanRequest("github.com/example/fatal-module", "main")).allowed)
    }
}
