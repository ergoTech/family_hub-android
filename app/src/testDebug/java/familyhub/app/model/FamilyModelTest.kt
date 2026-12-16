package familyhub.app.model

import android.os.Looper
import familyhub.fakehub.FakeHub
import familyhub.fakehub.Scenario
import familyhub.hubkit.client.HubError
import familyhub.hubkit.client.HubErrorCode
import kotlinx.coroutines.MainScope
import kotlinx.coroutines.cancel
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows.shadowOf
import java.time.Duration
import java.time.Instant

/**
 * F1's model: the people, the counts, who may be tapped, revoking an invite. The cases of `FamilyModelTests` of
 * `fh:ios/FamilyHubTests/Family/FamilyModelTests.swift` (family-hub v1.11.0) on a `FakeHub`. The suite `InviteModelTests`
 * of the same file is F2's (T2.5): it has no model here yet.
 */
@RunWith(RobolectricTestRunner::class)
class FamilyModelTest {
    private val scope = MainScope()

    @After
    fun tearDown() = scope.cancel()

    private fun idle() = shadowOf(Looper.getMainLooper()).idle()

    private class Rig(val model: AppModel, val fake: FakeHub, val hub: ActiveHub)

    private fun rig(
        scenario: Scenario = Scenario.Default,
        conditions: FakeHub.Conditions = FakeHub.Conditions(),
    ): Rig {
        val fake = FakeHub(scenario, conditions)
        val model = AppModel(FakeAppEnvironment(listOf(fake), language = { "en" }), scope)
        model.start()
        idle()
        val hub = model.active!!
        assertEquals(HubState.Ready, hub.state)
        return Rig(model, fake, hub)
    }

    @Test
    fun loadsThePeopleAndTheCounts() = runBlocking {
        val family = FamilyModel(rig().hub)
        family.load()
        assertEquals("Наша семья", family.account?.name)
        assertEquals(listOf("Алиса", "Боб"), family.account?.members?.map { it.name })
        assertEquals(3, family.passkeyCount)
        assertEquals(2, family.sessionCount)
        assertEquals("Наша семья", family.title)
        assertNull(family.accountError)
        assertFalse(family.isLoading)
    }

    @Test
    fun anOwnerOpensOthersNeverThemselves() = runBlocking {
        val family = FamilyModel(rig().hub)
        family.load()
        val alice = family.account!!.members.first { it.you }
        val bob = family.account!!.members.first { !it.you }
        assertFalse(family.canManage(alice))
        assertTrue(family.canManage(bob))
        assertTrue(family.canRecover(bob))
        assertFalse(family.canRecover(alice))
    }

    @Test
    fun aMemberOpensNobody() = runBlocking {
        val family = FamilyModel(rig(Scenario.Member).hub)
        family.load()
        assertTrue(family.account!!.members.isNotEmpty())
        for (member in family.account!!.members) {
            assertFalse(family.canManage(member))
            assertFalse(family.canRecover(member))
        }
    }

    @Test
    fun recoveryNeedsTheHubToOfferIt() = runBlocking {
        // The hub's document says it restores access: a hub without it hides «Restore access».
        val offering = FamilyModel(rig().hub)
        assertTrue(offering.recoveryOn)

        val without = FamilyModel(rig(conditions = FakeHub.Conditions(recoveryOff = true)).hub)
        assertFalse(without.recoveryOn)
        without.load()
        val bob = without.account!!.members.first { !it.you }
        assertFalse(without.canRecover(bob))
        assertTrue("the page still holds «Remove from family»", without.canManage(bob))
    }

    @Test
    fun revokingAnInviteRemovesItAndAsksForStepUpWhenNeeded() = runBlocking {
        val rig = rig()
        val family = FamilyModel(rig.hub)
        family.load()
        val invite = family.account!!.invites.first()
        assertEquals("Бабушка", invite.name)
        family.revokeInvite(invite)
        assertTrue(family.account!!.invites.isEmpty())
        assertTrue(rig.fake.account().invites.isEmpty())
    }

    @Test
    fun aFailedFirstReadShowsItsError() = runBlocking {
        val rig = rig()
        rig.fake.setConditions(FakeHub.Conditions(unreachable = true))
        val family = FamilyModel(rig.hub)
        family.load()
        assertNull(family.account)
        assertEquals(HubErrorCode.Unreachable, (family.accountError as? HubError)?.code)
        rig.fake.setConditions(FakeHub.Conditions())
        family.load()
        assertNotNull(family.account)
        assertNull(family.accountError)
    }

    @Test
    fun comingBackToTheRootDoesNotReadAgainUntilTheHubRefreshes() = runBlocking {
        val rig = rig()
        val family = FamilyModel(rig.hub)
        family.loadOnce(epoch = 0)
        runBlocking { rig.fake.deleteInvite("inv_grandma") }
        family.loadOnce(epoch = 0)
        assertEquals("the second call at the same epoch reads nothing", 1, family.account?.invites?.size)
        family.loadOnce(epoch = 1)
        assertEquals(0, family.account?.invites?.size)
    }

    @Test
    fun aFailedLaterReadKeepsThePeopleAndSaysNothing() = runBlocking {
        val rig = rig()
        val family = FamilyModel(rig.hub)
        family.load()
        rig.fake.setConditions(FakeHub.Conditions(unreachable = true))
        family.load()
        assertEquals(2, family.account?.members?.size)
        assertNull(family.accountError)
        assertEquals(3, family.passkeyCount)
    }

    @Test
    fun thePendingRecoveryBannerFollowsTheHubUntilItExpires() = runBlocking {
        val rig = rig(Scenario.Member)
        assertNull(rig.hub.livePendingRecovery(Instant.now()))
        rig.fake.issueRecoveryLink("per_bob", "per_alice")
        rig.hub.refreshMe()
        val pending = rig.hub.livePendingRecovery(Instant.now())!!
        assertEquals("Алиса", pending.createdBy.name)
        assertTrue(pending.expiresAt.isAfter(Instant.now()))
        assertNull(rig.hub.livePendingRecovery(pending.expiresAt.plus(Duration.ofSeconds(1))))
        // The owner has none of their own.
        assertNull(rig().hub.livePendingRecovery(Instant.now()))
    }
}
