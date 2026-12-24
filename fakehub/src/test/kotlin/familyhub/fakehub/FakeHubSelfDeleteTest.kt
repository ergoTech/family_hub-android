package familyhub.fakehub

import familyhub.hubkit.client.HubError
import familyhub.hubkit.client.HubErrorCode
import familyhub.hubkit.models.SelfDelete
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * «Delete my account» on FakeHub, by the gatekeeper's rules (`gk:docs/NATIVE.md`, "Deleting your own account"): who may,
 * the order of the checks, and what goes with the person. The FakeHub cases of `SelfDeleteTests`
 * (`fh:ios/HubKit/Tests/HubKitTests/Models/SelfDeleteTests.swift`, family-hub v1.17.1).
 */
class FakeHubSelfDeleteTest {
    private fun code(block: suspend () -> Unit): HubErrorCode? = runBlocking {
        try {
            block()
            null
        } catch (e: HubError) {
            e.code
        }
    }

    @Test
    fun theAccountSaysWhoMay() = runBlocking {
        val expected = mapOf(
            Scenario.LeaveMember to SelfDelete.Allowed,
            Scenario.LeaveOwner to SelfDelete.Allowed,
            Scenario.LeaveLastOwner to SelfDelete.LastOwner,
            Scenario.LeaveSuperadmin to SelfDelete.Superadmin,
            Scenario.Default to SelfDelete.Superadmin,
            Scenario.Member to SelfDelete.Allowed,
            // The demo shows the whole flow, though Alice is its superadmin.
            Scenario.Demo to SelfDelete.Allowed,
        )
        for ((scenario, word) in expected) assertEquals(scenario.wire, word, FakeHub(scenario).account().selfDelete)
    }

    @Test
    fun anOlderHubDoesNotOfferItAndHasNoRoute() = runBlocking {
        val older = FakeHub(Scenario.LeaveMember, FakeHub.Conditions(selfDelete = false), stepUpFresh = true)
        assertNull(older.account().selfDelete)
        assertEquals(HubErrorCode.NotFound, code { older.deleteMe("Bella") })
    }

    @Test
    fun aMemberLeavesAfterAStepUpAndIsGoneWithTheirThings() = runBlocking {
        val hub = FakeHub(Scenario.LeaveMember)
        assertEquals(HubErrorCode.StepUpRequired, code { hub.deleteMe("Bella") })
        hub.grantStepUp()
        assertEquals("only their own name", HubErrorCode.Invalid, code { hub.deleteMe("Alice") })
        assertEquals(HubErrorCode.Invalid, code { hub.deleteMe("Our Family") })
        assertEquals("the hub compares as is, the app trims", HubErrorCode.Invalid, code { hub.deleteMe(" Bella ") })
        hub.deleteMe("Bella")
        assertNull(hub.viewerId())
        assertEquals(HubErrorCode.NoSession, code { hub.account() })
    }

    @Test
    fun theFamilyStaysAndItsLogSaysWhoLeft() = runBlocking {
        val hub = FakeHub(Scenario.LeaveOwner, stepUpFresh = true)
        hub.deleteMe("Sam")
        hub.signInAs("per_alice")
        val account = hub.account()
        assertEquals("Our Family", account.name)
        assertTrue(account.members.none { it.name == "Sam" })
        assertTrue("their connections went with them", hub.connections().none { it.person.id == "per_sam" })
        val entry = hub.accountAudit(before = null, limit = 1).single()
        assertEquals("account.member.leave", entry.action)
        assertEquals("per_sam", entry.target)
        assertEquals("the name stays, though the person is gone", "Sam", entry.actorName)
        assertEquals(mapOf("role" to "owner"), entry.detail)
    }

    @Test
    fun theRefusalsComeBeforeTheStepUpAndDeleteNothing() = runBlocking {
        assertEquals(HubErrorCode.LastOwner, code { FakeHub(Scenario.LeaveLastOwner).deleteMe("Morgan") })
        assertEquals(HubErrorCode.Superadmin, code { FakeHub(Scenario.LeaveSuperadmin).deleteMe("Alice") })
        val race = FakeHub(Scenario.LeaveMember, FakeHub.Conditions(selfDeleteRefusal = SelfDelete.LastOwner))
        assertEquals("the account still said allowed", SelfDelete.Allowed, race.account().selfDelete)
        assertEquals(HubErrorCode.LastOwner, code { race.deleteMe("Bella") })
        assertTrue(race.account().members.any { it.name == "Bella" })
    }
}
