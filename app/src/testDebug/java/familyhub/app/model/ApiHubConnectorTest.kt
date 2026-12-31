package familyhub.app.model

import familyhub.fakehub.FakeHub
import familyhub.fakehub.Scenario
import familyhub.hubkit.models.AccountModule
import familyhub.hubkit.models.SetupScope
import familyhub.hubkit.tabs.ModuleTab as HubModuleTab
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Assert.fail
import org.junit.Test

/** The connector and the shell's reads over `FakeHub`'s scenarios. */
class ApiHubConnectorTest {
    private fun env(scenario: Scenario, conditions: FakeHub.Conditions = FakeHub.Conditions(), language: String = "en") =
        FakeAppEnvironment(listOf(FakeHub(scenario, conditions)), language = { language })

    private fun connect(env: FakeAppEnvironment): Connection = runBlocking { env.connector.connect(env.savedHubs().single()) }

    private fun shell(env: FakeAppEnvironment): ShellInfo =
        runBlocking { (connect(env) as Connection.SignedIn).session.shell() }

    @Test
    fun defaultIsAliceTheSuperadminWithTheDiaryTab() {
        val info = shell(env(Scenario.Default))

        assertEquals(Person(name = "Alice", superadmin = true), info.person)
        assertEquals(listOf(ModuleTab("school", "Diary", "school")), info.moduleTabs)
        assertEquals(Badges(services = 0, admin = 0), info.badges)
    }

    @Test
    fun theTabsLabelFollowsTheAppsLanguage() {
        assertEquals(listOf(ModuleTab("school", "Щоденник", "school")), shell(env(Scenario.Default, language = "uk")).moduleTabs)
        assertEquals(listOf(ModuleTab("school", "Diary", "school")), shell(env(Scenario.Default, language = "de")).moduleTabs)
    }

    @Test
    fun memberIsBobWhoIsNotTheSuperadmin() {
        val info = shell(env(Scenario.Member))

        assertEquals(Person(name = "Bob", superadmin = false), info.person)
        assertEquals(listOf(ModuleTab("school", "Diary", "school")), info.moduleTabs)
    }

    @Test
    fun freshHasNoModuleTabs() {
        assertEquals(emptyList<ModuleTab>(), shell(env(Scenario.Fresh)).moduleTabs)
    }

    @Test
    fun troubleMarksBothServicesForTheOwner() {
        // The school diary is not configured, the photo album is not healthy.
        assertEquals(2, shell(env(Scenario.Trouble)).badges.services)
    }

    @Test
    fun aSignedOutHubIsNotASavedHub() {
        assertEquals(emptyList<SavedHub>(), env(Scenario.SignedOut).savedHubs())
    }

    @Test
    fun aHubWhoseSessionEndedIsSignedOut() {
        val hub = FakeHub(Scenario.Default)
        val env = FakeAppEnvironment(hub)
        val saved = env.savedHubs().single()
        hub.endSession()

        assertEquals(Connection.SignedOut, runBlocking { env.connector.connect(saved) })
    }

    @Test
    fun savedHubIsNamedByTheViewersFamilyAndTheHubsOrigin() {
        assertEquals(
            listOf(SavedHub("https://hub.example.org", "Our Family", personId = "per_alice", personName = "Alice")),
            env(Scenario.Default).savedHubs(),
        )
    }

    @Test
    fun offlineAndUnreachableAreTheHubNotAnswering() {
        // With the hub's own error, which the connection banner reads.
        assertNotAnswering(connect(env(Scenario.Default, FakeHub.Conditions(offline = true))))
        assertNotAnswering(connect(env(Scenario.Default, FakeHub.Conditions(unreachable = true))))
    }

    @Test
    fun aShellReadOfAHubThatWentAwayThrowsTheProblem() {
        val hub = FakeHub(Scenario.Default)
        val env = FakeAppEnvironment(hub)
        val session = (runBlocking { env.connector.connect(env.savedHubs().single()) } as Connection.SignedIn).session

        hub.update { it.copy(offline = true) }
        try {
            runBlocking { session.shell() }
            fail("the read should have thrown")
        } catch (e: HubCallException) {
            assertEquals(HubProblem.Unreachable, e.problem)
        }
    }

    @Test
    fun aHubTheEnvironmentDoesNotHoldDoesNotAnswer() {
        val env = env(Scenario.Default)

        assertNotAnswering(runBlocking { env.connector.connect(SavedHub("https://other.example.org", "Other")) })
    }

    @Test
    fun everyVerdictButOkBlocksTheHub() {
        val modes = listOf(
            FakeHub.DiscoveryMode.Missing,
            FakeHub.DiscoveryMode.ApiLevel(0),
            FakeHub.DiscoveryMode.ApiLevel(2),
            FakeHub.DiscoveryMode.NativeSessionsOff,
        )
        for (mode in modes) {
            assertEquals(
                mode.toString(),
                Connection.Failed(HubProblem.Blocked),
                connect(env(Scenario.Default, FakeHub.Conditions(discovery = mode))),
            )
        }
    }

    @Test
    fun aHubThatAsksForAppAttestIsStillUsable() {
        val conditions = FakeHub.Conditions(appConnect = true, appAttest = true)

        assertTrue(connect(env(Scenario.Default, conditions)) is Connection.SignedIn)
    }

    @Test
    fun aHubAnsweringForAnotherOriginIsBlocked() {
        val hub = FakeHub(Scenario.Default, origin = "https://other.example.org")
        val connector = ApiHubConnector(DirectHubAccess { hub }, language = { "en" })

        assertEquals(
            Connection.Failed(HubProblem.Blocked),
            runBlocking { connector.connect(SavedHub("https://hub.example.org", "Our family")) },
        )
    }

    @Test
    fun aSavedOriginThatIsNotAnOriginIsUnreachable() {
        val connector = ApiHubConnector(DirectHubAccess { FakeHub(Scenario.Default) }, language = { "en" })

        assertEquals(
            Connection.Failed(HubProblem.Unreachable),
            runBlocking { connector.connect(SavedHub("not a url", "Our family")) },
        )
    }

    // The rules the shell's reads use.

    private fun module(
        id: String,
        enabled: Boolean = true,
        configured: Boolean = true,
        healthy: Boolean = true,
        scope: SetupScope = SetupScope.Account,
        tab: HubModuleTab? = null,
        name: String = id,
    ) = AccountModule(id, name, "", enabled, configured, healthy, mcpUrl = "", setupScope = scope, tab = tab)

    @Test
    fun withPinsOnlyThePinnedTabsAreInTheBar() {
        val modules = listOf(
            module("a", tab = HubModuleTab(mapOf("en" to "A"), "list", pinned = true)),
            module("b", tab = HubModuleTab(mapOf("en" to "B"), "list", pinned = false)),
            module("c", tab = HubModuleTab(mapOf("en" to "C"), "list", pinned = null)),
        )

        assertEquals(listOf("a"), moduleTabs(modules, "en", pins = true).map { it.id })
        assertEquals(listOf("a", "b", "c"), moduleTabs(modules, "en", pins = false).map { it.id })
    }

    @Test
    fun aModuleThatIsOffOrHasNoTabHasNoTab() {
        val tab = HubModuleTab(mapOf("en" to "A"), "list", pinned = true)
        val modules = listOf(module("off", enabled = false, tab = tab), module("none"), module("on", tab = tab))

        assertEquals(listOf("on"), moduleTabs(modules, "en", pins = true).map { it.id })
    }

    @Test
    fun aTabWithoutATitleIsLabelledWithTheModulesName() {
        val modules = listOf(module("a", name = "Album", tab = HubModuleTab(emptyMap(), "list", pinned = true)))

        assertEquals("Album", moduleTabs(modules, "en", pins = true).single().label)
    }

    @Test
    fun theServicesBadgeFollowsTheWebsRule() {
        val personal = SetupScope.Person
        // A personal service marks only when down.
        assertEquals(0, servicesBadge(listOf(module("p", configured = false, scope = personal)), owner = true))
        assertEquals(1, servicesBadge(listOf(module("p", healthy = false, scope = personal)), owner = false))
        // The owner is told of a service that is not configured; a member is not.
        assertEquals(1, servicesBadge(listOf(module("s", configured = false)), owner = true))
        assertEquals(0, servicesBadge(listOf(module("s", configured = false)), owner = false))
        // Configured and not healthy marks for everyone.
        assertEquals(1, servicesBadge(listOf(module("s", healthy = false)), owner = false))
        // A service that is off never marks.
        assertEquals(0, servicesBadge(listOf(module("s", enabled = false, healthy = false)), owner = true))
        assertTrue(servicesBadge(emptyList(), owner = true) == 0)
        // Nothing to set up (`has_setup: false`): configured, whatever the hub's flag says; down still marks.
        assertEquals(0, servicesBadge(listOf(module("s", configured = false).copy(hasSetup = false)), owner = true))
        assertEquals(1, servicesBadge(listOf(module("s", configured = false, healthy = false).copy(hasSetup = false)), owner = false))
        // A hub that does not say keeps the rule.
        assertEquals(1, servicesBadge(listOf(module("s", configured = false).copy(hasSetup = null)), owner = true))
    }
}
