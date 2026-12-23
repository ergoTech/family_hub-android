package familyhub.fakehub

import familyhub.hubkit.client.HubError
import familyhub.hubkit.client.HubErrorCode
import familyhub.hubkit.icons.PeoplePalette
import familyhub.hubkit.models.RecoveryState
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Assert.fail
import org.junit.Test

/**
 * The family's writes on the fake hub (`createInvite`, `removeMember`, the recovery routes, `connections`,
 * `revokeConnection` and the recovery notice of `fh:ios/HubKit/Sources/HubKit/Fakes/FakeHub.swift`, family-hub v1.11.0):
 * the rules the hub's routes have, as far as the app meets them.
 */
class FakeHubFamilyTest {
    private fun owner() = FakeHub(Scenario.Default, stepUpFresh = true)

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
    fun theFamilysColoursGoByTheOrderOfJoining() = runBlocking {
        val account = owner().account()
        val byJoining = account.members.sortedBy { it.joinedAt }.map { account.peopleColors?.get(it.id) }
        assertEquals(PeoplePalette.familyOrder.take(account.members.size), byJoining)
    }

    @Test
    fun anInviteIsOpenUntilRevokedAndItsLinkIsAnswerOnce() = runBlocking {
        val hub = owner()
        val link = hub.createInvite("  Carlos ")
        assertTrue(link.url.startsWith("https://hub.example.org/join#t="))
        assertEquals(listOf("Бабушка", "Carlos"), hub.account().invites.map { it.name })
        hub.deleteInvite(link.id)
        assertEquals(listOf("Бабушка"), hub.account().invites.map { it.name })
        assertEquals(HubErrorCode.Invalid, failure { hub.createInvite("   ") }.code)
    }

    @Test
    fun anInviteNeedsAFreshStepUpAndAnOwner() {
        val hub = FakeHub(Scenario.Default)
        hub.expireStepUp()
        assertEquals(HubErrorCode.StepUpRequired, failure { hub.createInvite("Carlos") }.code)
        val member = FakeHub(Scenario.Member, stepUpFresh = true)
        assertEquals(HubErrorCode.Forbidden, failure { member.createInvite("Carlos") }.code)
    }

    @Test
    fun removingAPersonTakesTheirKeysSessionsAndConnections() = runBlocking {
        val hub = owner()
        hub.removeMember("per_bob")
        assertEquals(listOf("Алиса"), hub.account().members.map { it.name })
        assertEquals(0, hub.passkeyCount("per_bob"))
        assertTrue(hub.connections().none { it.person.id == "per_bob" })
        assertEquals(HubErrorCode.NotFound, failure { hub.removeMember("per_bob") }.code)
        assertEquals(HubErrorCode.Invalid, failure { hub.removeMember("per_alice") }.code)
    }

    @Test
    fun aNewRecoveryLinkReplacesTheOldAndTheChainIsKept() = runBlocking {
        val hub = owner()
        val first = hub.createMemberRecovery("per_bob")
        val second = hub.createMemberRecovery("per_bob")
        assertNotEquals(first.id, second.id)
        val live = (hub.account().members.first { it.id == "per_bob" }.recovery as RecoveryState.Allowed).link
        assertEquals(second.id, live?.id)
        assertEquals(HubErrorCode.RecoveryRefused, failure { hub.createMemberRecovery("per_alice") }.code)
        assertEquals(HubErrorCode.NotFound, failure { hub.createMemberRecovery("per_nobody") }.code)
        hub.deleteMemberRecovery("per_bob")
        assertEquals(HubErrorCode.NotFound, failure { hub.deleteMemberRecovery("per_bob") }.code)
    }

    @Test
    fun onlyTheSuperadminTakesTheOwnersRoute() = runBlocking {
        val hub = owner()
        val link = hub.createOwnerRecovery("per_marek")
        assertEquals(link.id, hub.liveRecoveryLink("per_marek")?.id)
        hub.deleteOwnerRecovery("per_marek")
        assertNull(hub.liveRecoveryLink("per_marek"))
        val member = FakeHub(Scenario.Member, stepUpFresh = true)
        assertEquals(HubErrorCode.Forbidden, failure { member.createOwnerRecovery("per_marek") }.code)
    }

    @Test
    fun anOwnerSeesTheFamiliesConnectionsAndAMemberTheirOwn() = runBlocking {
        assertEquals(3, owner().connections().size)
        val bob = FakeHub(Scenario.Member).connections()
        assertEquals(listOf("per_bob"), bob.map { it.person.id }.distinct())
        assertEquals("Боб", bob.first().person.name)
        assertEquals("school", bob.first().resource.id)
    }

    @Test
    fun aMemberEndsOnlyTheirOwnConnection() = runBlocking {
        val hub = FakeHub(Scenario.Member)
        assertEquals(HubErrorCode.Forbidden, failure { hub.revokeConnection("grt_alice_school") }.code)
        hub.revokeConnection("grt_bob_school")
        assertTrue(hub.connections().isEmpty())
        assertEquals(HubErrorCode.NotFound, failure { hub.revokeConnection("grt_bob_school") }.code)
    }

    @Test
    fun endingAConnectionAsksForAStepUpOnlyWhenTheHubIsToldTo() {
        val hub = FakeHub(Scenario.Member, FakeHub.Conditions(revokeNeedsStepUp = true))
        hub.expireStepUp()
        assertEquals(HubErrorCode.StepUpRequired, failure { hub.revokeConnection("grt_bob_school") }.code)
    }

    @Test
    fun theNoticeIsLeftForThePersonAndGoesWhenAcknowledged() = runBlocking {
        val hub = FakeHub(Scenario.Member)
        assertNull(hub.me().recoveryNotice)
        hub.leaveRecoveryNotice("per_bob", "per_alice")
        val notice = hub.me().recoveryNotice
        assertNotNull(notice)
        assertEquals("Алиса", notice?.by?.name)
        hub.acknowledgeRecoveryNotice()
        assertNull(hub.me().recoveryNotice)
        assertFalse(hub.connections().isEmpty())
    }
}
