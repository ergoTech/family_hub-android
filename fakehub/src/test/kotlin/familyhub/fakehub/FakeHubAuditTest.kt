package familyhub.fakehub

import familyhub.hubkit.client.HubError
import familyhub.hubkit.client.HubErrorCode
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Assert.fail
import org.junit.Test

/**
 * The log, the sessions' writes and «Delete everything» on the fake hub (`accountAudit`, `adminAudit`, `deleteSession`,
 * `revokeOtherSessions`, `deleteAccount` of `fh:ios/HubKit/Sources/HubKit/Fakes/FakeHub.swift`, family-hub v1.11.0).
 */
class FakeHubAuditTest {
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
    fun anOwnerReadsTheFamilysOwnLogNewestFirstAndNotTheHubs() = runBlocking {
        val log = FakeHub(Scenario.Default).accountAudit(null, 50)
        assertEquals(
            listOf("a0000000000000000000000a", "a00000000000000000000009", "a00000000000000000000008", "a00000000000000000000004", "a00000000000000000000003"),
            log.map { it.id },
        )
        assertEquals("Алиса", log.first().actorName)
        assertTrue(log.none { it.action == "admin.setup-link" })
    }

    @Test
    fun aMemberReadsOnlyWhatTheyDidOrWhatWasDoneToThem() = runBlocking {
        val log = FakeHub(Scenario.Member).accountAudit(null, 50)
        assertEquals(listOf("oauth.grant.create", "auth.join"), log.map { it.action })
        assertTrue(log.all { it.actorId == "per_bob" })
    }

    @Test
    fun onlyTheSuperadminReadsTheHubsLog() = runBlocking {
        val log = FakeHub(Scenario.Default).adminAudit(null, 50)
        assertTrue(log.isNotEmpty())
        assertTrue(log.none { it.action == "auth.login" })
        assertEquals(HubErrorCode.Forbidden, failure { FakeHub(Scenario.Member).adminAudit(null, 50) }.code)
    }

    @Test
    fun pagesAreCutAfterTheCursorAndNothingIsReadTwice() = runBlocking {
        val hub = FakeHub(Scenario.Default, stepUpFresh = true)
        repeat(60) { hub.createInvite("Guest $it") }
        val first = hub.accountAudit(null, 50)
        assertEquals(50, first.size)
        val second = hub.accountAudit(first.last().id, 50)
        assertEquals(15, second.size)
        val ids = (first + second).map { it.id }
        assertEquals(ids.size, ids.toSet().size)
        assertEquals(ids.sortedDescending(), ids)
        assertTrue(hub.accountAudit(second.last().id, 50).isEmpty())
    }

    @Test
    fun theWritesTheFakeKnowsAreInTheLog() = runBlocking {
        val hub = FakeHub(Scenario.Default, stepUpFresh = true)
        hub.createInvite("Carlos")
        hub.removeMember("per_bob")
        val actions = hub.accountAudit(null, 5).map { it.action }
        assertEquals(listOf("account.member.remove", "account.invite.create"), actions.take(2))
    }

    @Test
    fun anotherSessionEndsWithAStepUpAndTheMissingOneIsNotFound() = runBlocking {
        val hub = FakeHub(Scenario.Default)
        hub.expireStepUp()
        assertEquals(HubErrorCode.StepUpRequired, failure { hub.deleteSession("ses_laptop2222222222") }.code)
        hub.grantStepUp()
        hub.deleteSession("ses_laptop2222222222")
        assertEquals(listOf("ses_phone22222222222"), hub.sessions().map { it.id })
        assertEquals(HubErrorCode.NotFound, failure { hub.deleteSession("ses_laptop2222222222") }.code)
        // Another person's session is not found either.
        assertEquals(HubErrorCode.NotFound, failure { hub.deleteSession("ses_bobphone22222222") }.code)
    }

    @Test
    fun signingOutTheOthersKeepsThisDevice() = runBlocking {
        val hub = FakeHub(Scenario.Default, stepUpFresh = true)
        hub.revokeOtherSessions()
        assertEquals(listOf("ses_phone22222222222"), hub.sessions().map { it.id })
        assertEquals("auth.sessions.revoke", hub.accountAudit(null, 1).single().action)
    }

    @Test
    fun deletingTheFamilyNeedsItsNameAnOwnerAndAStepUp() {
        val hub = FakeHub(Scenario.Default)
        hub.expireStepUp()
        assertEquals(HubErrorCode.StepUpRequired, failure { hub.deleteAccount("Наша семья") }.code)
        hub.grantStepUp()
        assertEquals(HubErrorCode.Invalid, failure { hub.deleteAccount("наша семья") }.code)
        assertEquals("Наша семья", runBlocking { hub.account().name })
        assertEquals(HubErrorCode.Forbidden, failure { FakeHub(Scenario.Member, stepUpFresh = true).deleteAccount("Наша семья") }.code)
    }

    @Test
    fun deletingTheFamilyRemovesItsPeopleAndTheSession() = runBlocking {
        val hub = FakeHub(Scenario.Default, stepUpFresh = true)
        hub.deleteAccount("Наша семья")
        assertNull(hub.viewerId())
        assertEquals(0, hub.passkeyCount("per_bob"))
        assertEquals(HubErrorCode.NoSession, failure { hub.account() }.code)
    }

    @Test
    fun aModuleThatFailsKeepsTheFamilyOnceThenTheRetryWorks() = runBlocking {
        val hub = FakeHub(Scenario.DeleteFails, stepUpFresh = true)
        val failed = failure { hub.deleteAccount("Наша семья") }
        assertEquals(HubErrorCode.Upstream, failed.code)
        assertEquals("school", failed.module)
        assertNull(failed.reason)
        assertEquals("Наша семья", hub.account().name)
        hub.deleteAccount("Наша семья")
        assertNull(hub.viewerId())
    }

    @Test
    fun aModuleThatIsNotInstalledKeepsTheFamilyUntilItsDataIsErased() = runBlocking {
        val hub = FakeHub(Scenario.DeleteKept, stepUpFresh = true)
        repeat(2) {
            val kept = failure { hub.deleteAccount("Наша семья") }
            assertEquals(HubErrorCode.Upstream, kept.code)
            assertEquals("weather" to "not_deployed", kept.module to kept.reason)
        }
        assertFalse(hub.account().modules.any { it.id == "weather" })
    }
}
