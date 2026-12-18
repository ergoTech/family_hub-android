package familyhub.app.model

import familyhub.app.R
import familyhub.fakehub.Scenario
import familyhub.hubkit.auth.PasskeyError
import familyhub.hubkit.client.HubErrorCode
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * F2: the cases of the suite `InviteModelTests` of `fh:ios/FamilyHubTests/Family/FamilyModelTests.swift` (family-hub
 * v1.11.0) on a `FakeHub`.
 */
class InviteModelTest {
    private var app: FamilyApp? = null

    @After
    fun tearDown() {
        app?.close()
    }

    private fun app(scenario: Scenario = Scenario.Default, stepUpFresh: Boolean = false) =
        FamilyApp.make(scenario, stepUpFresh).also { app = it }

    @Test
    fun aNameIsRequired() = runBlocking {
        val app = app(stepUpFresh = true)
        val model = InviteModel(app.hub)
        model.name = "   "
        model.create()
        assertNull(model.created)
        assertEquals(InviteError.Required, model.error)
    }

    @Test
    fun makesALinkAfterAStepUp() = runBlocking {
        val app = app()
        val model = InviteModel(app.hub)
        model.name = "  Carlos "
        model.create()
        val link = model.created!!
        assertTrue(link.url.startsWith("https://hub.example.org/join#t="))
        assertEquals("Carlos", model.madeFor)
        assertEquals(1, app.reasons.size)
        assertTrue(app.reasons.first().contains(app.hub.text(R.string.stepup_action_invite)))
        assertTrue(app.fake.account().invites.map { it.name }.contains("Carlos"))
    }

    @Test
    fun aCancelledStepUpSaysNothing() = runBlocking {
        val app = app()
        app.env.verifier.failure = PasskeyError.CANCELLED
        val model = InviteModel(app.hub)
        model.name = "Carlos"
        model.create()
        assertNull(model.created)
        assertNull(model.error)
        assertFalse(model.busy)
    }

    @Test
    fun aRefusalStaysUnderTheName() = runBlocking {
        val app = app(Scenario.Member, stepUpFresh = true)
        val model = InviteModel(app.hub)
        model.name = "Carlos"
        model.create()
        assertNull(model.created)
        assertEquals(InviteError.Refused(HubErrorCode.Forbidden), model.error)
    }

    @Test
    fun theNameStopsAtFortyCharacters() = runBlocking {
        val model = InviteModel(app(stepUpFresh = true).hub)
        model.name = "я".repeat(60)
        assertEquals(40, model.trimmed.length)
    }

    @Test
    fun aCharacterIsWhatAPersonSeesNotAUtf16Unit() = runBlocking {
        val model = InviteModel(app(stepUpFresh = true).hub)
        // 41 letters with a combining accent (two code points each): cut after 40 whole ones, never between a letter and
        // its accent. (Emoji sequences are cut by the device's own break iterator; the JDK of the tests knows fewer.)
        model.name = "e\u0301".repeat(41)
        assertEquals(80, model.trimmed.length)
        assertEquals("e\u0301".repeat(40), model.trimmed)
    }

    @Test
    fun theLinkIsNotInThePrintedModel() = runBlocking {
        val model = InviteModel(app(stepUpFresh = true).hub)
        model.name = "Carlos"
        model.create()
        val token = model.created!!.url.substringAfter("#t=")
        assertFalse(model.created.toString().contains(token))
        assertFalse(model.created!!.url == model.created.toString())
    }
}
