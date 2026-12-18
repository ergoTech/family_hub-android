package familyhub.app.model

import familyhub.fakehub.FakeHub
import familyhub.fakehub.Scenario
import familyhub.hubkit.client.HubApi
import familyhub.hubkit.client.HubError
import familyhub.hubkit.models.AdminModule
import familyhub.hubkit.models.ModuleAlert
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Test

/**
 * The Admin tab's badge (failed modules plus active alerts), read with the shell
 * (`refreshBadges` of `fh:ios/FamilyHub/App/ActiveHub.swift`, family-hub v1.11.0): which reads it takes, and what a
 * read that failed leaves.
 */
class AdminBadgeTest {
    private var app: FamilyApp? = null
    private var failModules = false
    private var failAlerts = false
    private var noAlerts = false

    @After
    fun tearDown() {
        app?.close()
    }

    private fun app(scenario: Scenario): FamilyApp = FamilyApp.make(
        scenario,
        client = { fake ->
            object : HubApi by fake {
                override suspend fun adminModules(): List<AdminModule> {
                    if (failModules) throw HubError.unreachable()
                    return fake.adminModules()
                }

                override suspend fun alerts(): List<ModuleAlert> {
                    if (failAlerts) throw HubError.unreachable()
                    return if (noAlerts) emptyList() else fake.alerts()
                }
            }
        },
    ).also { app = it }

    @Test
    fun theSuperadminsBadgeCountsTheFailedModulesAndTheAlerts() = runBlocking {
        val app = app(Scenario.Trouble)
        app.hub.refresh()
        assertEquals("hello failed, and school has an alert", 2, app.hub.badges.admin)
    }

    @Test
    fun aReadThatFailedLeavesTheBadgeAsItWas() = runBlocking {
        val app = app(Scenario.Trouble)
        app.hub.refresh()
        assertEquals(2, app.hub.badges.admin)

        failModules = true
        app.hub.refresh()
        assertEquals("the modules could not be read", 2, app.hub.badges.admin)

        failModules = false
        failAlerts = true
        app.hub.refresh()
        assertEquals("the alerts could not be read", 2, app.hub.badges.admin)

        failAlerts = false
        noAlerts = true
        app.hub.refresh()
        assertEquals("both read again: only the failed module counts", 1, app.hub.badges.admin)
    }

    @Test
    fun aPersonWhoIsNotTheSuperadminHasNoBadge() = runBlocking {
        val app = app(Scenario.Member)
        app.hub.refresh()
        assertEquals(0, app.hub.badges.admin)
    }
}
