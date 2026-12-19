package familyhub.app.model

import familyhub.app.R
import familyhub.fakehub.FakeHub
import familyhub.fakehub.Scenario
import familyhub.hubkit.auth.PasskeyError
import familyhub.hubkit.client.HubError
import familyhub.hubkit.client.HubErrorCode
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Assert.fail
import org.junit.Test

/** F8's model (`SessionsModel` of `fh:ios/FamilyHub/UI/Family/SessionsView.swift`, family-hub v1.11.0) on a `FakeHub`. */
class SessionsModelTest {
    private var app: FamilyApp? = null

    @After
    fun tearDown() {
        app?.close()
    }

    private fun app(scenario: Scenario = Scenario.Default, stepUpFresh: Boolean = false) =
        FamilyApp.make(scenario, stepUpFresh).also { app = it }

    @Test
    fun thisDeviceIsFirstThenTheOthers() = runBlocking {
        val model = SessionsModel(app().hub)
        assertNull(model.sessions)
        model.load()
        val sessions = model.sessions!!
        assertTrue(sessions.first().current)
        assertTrue(sessions.drop(1).none { it.current })
        assertTrue(model.hasOthers)
        assertNull(model.loadError)
    }

    @Test
    fun aMemberWithOnlyThisDeviceHasNoOthers() = runBlocking {
        val app = app(Scenario.Member)
        val model = SessionsModel(app.hub)
        model.load()
        assertEquals(1, model.sessions!!.count { it.current })
        assertEquals(model.sessions!!.size > 1, model.hasOthers)
    }

    @Test
    fun aFailedFirstReadShowsItsErrorAndALaterReadClearsIt() = runBlocking {
        val app = app()
        app.fake.update { it.copy(unreachable = true) }
        val model = SessionsModel(app.hub)
        model.load()
        assertNull(model.sessions)
        assertNotNull(model.loadError)
        app.fake.update { it.copy(unreachable = false) }
        model.load()
        assertNotNull(model.sessions)
        assertNull(model.loadError)
    }

    @Test
    fun aFailedReadLeavesWhatIsShown() = runBlocking {
        val app = app()
        val model = SessionsModel(app.hub)
        model.load()
        val shown = model.sessions
        app.fake.update { it.copy(unreachable = true) }
        model.load()
        assertEquals(shown, model.sessions)
        assertNull(model.loadError)
    }

    @Test
    fun signingOutAnotherSessionAsksForAStepUpAndDropsItFromTheList() = runBlocking {
        val app = app()
        val model = SessionsModel(app.hub)
        model.load()
        val other = model.sessions!!.first { !it.current }
        model.signOut(other)
        assertEquals(1, app.reasons.size)
        assertTrue(app.reasons.first().contains(app.hub.text(R.string.stepup_action_session_revoke)))
        assertTrue(model.sessions!!.none { it.id == other.id })
        assertTrue(app.fake.sessions().none { it.id == other.id })
    }

    @Test
    fun aCancelledStepUpKeepsTheSession() = runBlocking {
        val app = app()
        app.env.verifier.failure = PasskeyError.CANCELLED
        val model = SessionsModel(app.hub)
        model.load()
        val other = model.sessions!!.first { !it.current }
        try {
            model.signOut(other)
            fail("the action was dropped")
        } catch (_: ActionDroppedException) {
            // Nothing to say.
        }
        assertTrue(model.sessions!!.any { it.id == other.id })
    }

    @Test
    fun aSessionThatEndedMeanwhileReadsTheListAgain() = runBlocking {
        val app = app(stepUpFresh = true)
        val model = SessionsModel(app.hub)
        model.load()
        val other = model.sessions!!.first { !it.current }
        // Another device ended it first.
        app.fake.deleteSession(other.id)
        try {
            model.signOut(other)
            fail("the hub says it is gone")
        } catch (e: HubError) {
            assertEquals(HubErrorCode.NotFound, e.code)
        }
        assertTrue("the list was read again", model.sessions!!.none { it.id == other.id })
    }

    @Test
    fun signingOutTheOthersKeepsThisDeviceAndReadsTheListAgain() = runBlocking {
        val app = app()
        val model = SessionsModel(app.hub)
        model.load()
        model.signOutOthers()
        assertTrue(app.reasons.first().contains(app.hub.text(R.string.stepup_action_sessions_revoke)))
        assertEquals(1, model.sessions!!.size)
        assertTrue(model.sessions!!.single().current)
        assertFalse(model.hasOthers)
    }
}
