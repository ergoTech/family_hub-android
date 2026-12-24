package familyhub.app.model

import familyhub.fakehub.Scenario
import familyhub.hubkit.auth.PasskeyError
import familyhub.hubkit.client.HubErrorCode
import familyhub.hubkit.models.PersonRef
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * F3 and F4: «Restore access». The cases of `fh:ios/FamilyHubTests/Family/RecoveryModelTests.swift` (family-hub v1.11.0)
 * on a `FakeHub`.
 */
class RecoveryModelTest {
    private var app: FamilyApp? = null

    @After
    fun tearDown() {
        app?.close()
    }

    private fun app(scenario: Scenario = Scenario.Default, stepUpFresh: Boolean = false) =
        FamilyApp.make(scenario, stepUpFresh).also { app = it }

    private val bob = PersonRef("per_bob", "Bob")

    private fun linkOf(model: RecoveryModel) = (model.phase as? RecoveryModel.Phase.Link)?.link

    @Test
    fun makesTheLinkAfterAStepUpWithThePersonsNameInTheReason() = runBlocking {
        val app = app()
        val model = RecoveryModel(app.hub, bob)
        model.create()
        val link = linkOf(model)!!
        assertEquals("Bob", link.person.name)
        assertTrue(link.url.contains("/join#t="))
        assertTrue(app.reasons.first().contains("Bob"))
        val live = (app.fake.account().members.first { it.id == "per_bob" }.recovery as familyhub.hubkit.models.RecoveryState.Allowed).link
        assertEquals("the family's list now shows the live link", link.id, live?.id)
    }

    @Test
    fun aNewLinkReplacesTheOldOne() = runBlocking {
        val app = app(stepUpFresh = true)
        val first = RecoveryModel(app.hub, bob)
        first.create()
        val second = RecoveryModel(app.hub, bob)
        second.create()
        val a = linkOf(first)!!
        val b = linkOf(second)!!
        assertNotEquals(a.id, b.id)
        val live = (app.fake.account().members.first { it.id == "per_bob" }.recovery as familyhub.hubkit.models.RecoveryState.Allowed).link
        assertEquals(b.id, live?.id)
    }

    @Test
    fun oneselfIsRefusedAndNeverRetried() = runBlocking {
        val app = app(stepUpFresh = true)
        val model = RecoveryModel(app.hub, PersonRef("per_alice", "Alice"))
        model.create()
        assertEquals(HubErrorCode.RecoveryRefused, model.error?.code)
        assertTrue(model.refused)
        assertFalse(model.finished)
        assertTrue("a refused person got a link", model.phase is RecoveryModel.Phase.Explain)
    }

    @Test
    fun aPersonWhoLeftClosesTheSheet() = runBlocking {
        val app = app(stepUpFresh = true)
        val model = RecoveryModel(app.hub, PersonRef("per_nobody", "Nobody"))
        model.create()
        assertTrue(model.finished)
        assertEquals(RecoveryModel.Outcome.Gone, model.outcome)
    }

    @Test
    fun revokingWithdrawsTheLinkAndAGoneOneCountsAsDone() = runBlocking {
        val app = app(stepUpFresh = true)
        val model = RecoveryModel(app.hub, bob)
        model.create()
        model.revoke()
        assertTrue(model.finished)
        assertEquals(RecoveryModel.Outcome.Revoked, model.outcome)
        val live = (app.fake.account().members.first { it.id == "per_bob" }.recovery as familyhub.hubkit.models.RecoveryState.Allowed).link
        assertNull(live)
        val again = RecoveryModel(app.hub, bob)
        again.revoke()
        assertTrue("404 counts as done, as on the web", again.finished)
        assertEquals(RecoveryModel.Outcome.Revoked, again.outcome)
    }

    @Test
    fun aCancelledStepUpLeavesTheSheetAsItWas() = runBlocking {
        val app = app()
        app.env.verifier.failure = PasskeyError.CANCELLED
        val model = RecoveryModel(app.hub, bob)
        model.create()
        assertNull(model.error)
        assertFalse(model.busy)
        assertTrue("cancelled but a link was made", model.phase is RecoveryModel.Phase.Explain)
    }

    @Test
    fun theSuperadminRecoversAnOwnerOfAnotherFamilyOnTheHubRoute() = runBlocking {
        val app = app(stepUpFresh = true)
        val model = RecoveryModel(app.hub, PersonRef("per_marek", "Marek"), RecoveryModel.Route.Hub)
        model.create()
        val link = linkOf(model) ?: error("no link: ${model.error}")
        assertEquals("per_marek", link.person.id)
        assertEquals(link.id, app.fake.liveRecoveryLink("per_marek")?.id)
        model.revoke()
        assertEquals(RecoveryModel.Outcome.Revoked, model.outcome)
        assertNull(app.fake.liveRecoveryLink("per_marek"))
    }

    @Test
    fun aMemberCannotMakeOne() = runBlocking {
        val app = app(Scenario.Member, stepUpFresh = true)
        val model = RecoveryModel(app.hub, PersonRef("per_alice", "Alice"))
        model.create()
        assertEquals(HubErrorCode.Forbidden, model.error?.code)
    }

    @Test
    fun theLinkIsNotInThePrintedModelOrItsLink() = runBlocking {
        val app = app(stepUpFresh = true)
        val model = RecoveryModel(app.hub, bob)
        model.create()
        val link = linkOf(model)!!
        val token = link.url.substringAfter("#t=")
        assertTrue(token.length >= 40)
        assertFalse(link.toString().contains(token))
        assertFalse(model.phase.toString().contains(token))
    }
}
