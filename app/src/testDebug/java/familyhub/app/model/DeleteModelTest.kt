package familyhub.app.model

import familyhub.app.R
import familyhub.fakehub.FakeHub
import familyhub.fakehub.Scenario
import familyhub.hubkit.auth.PasskeyError
import familyhub.hubkit.auth.RelyingParty
import familyhub.hubkit.client.HubApi
import familyhub.hubkit.discovery.DiscoveryFetch
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * F12 and F13: the cases of the suite `DeleteModelTests` of `fh:ios/FamilyHubTests/Family/LogAndDeleteTests.swift`
 * (family-hub v1.11.0) on a `FakeHub`.
 */
class DeleteModelTest {
    private var app: FamilyApp? = null

    @After
    fun tearDown() {
        app?.close()
    }

    private fun app(scenario: Scenario = Scenario.Default, stepUpFresh: Boolean = false, others: List<FakeHub> = emptyList()) =
        FamilyApp.make(scenario, stepUpFresh, others).also { app = it }

    private suspend fun model(app: FamilyApp): DeleteModel {
        val family = FamilyModel(app.hub)
        family.load()
        return DeleteModel(app.hub, family)
    }

    /** The hub's answer to the deletion waits until [gate] is open. */
    private class SlowDeletion(private val fake: FakeHub, private val gate: CompletableDeferred<Unit>) : HubApi by fake {
        override suspend fun deleteAccount(confirm: String) {
            fake.deleteAccount(confirm)
            gate.await()
        }
    }

    @Test
    fun theButtonWaitsForTheFamilysName() = runBlocking {
        val delete = model(app())
        assertEquals("Our Family", delete.familyName)
        assertFalse(delete.matches)
        delete.typed = "our family"
        assertFalse("the name is case sensitive, as on the web", delete.matches)
        delete.typed = " Our Family "
        assertTrue(delete.matches)
        assertEquals(listOf("photos", "school"), delete.modules.map { it.id }.sorted())
    }

    @Test
    fun deletingAsksForAStepUpAndTellsTheApp() = runBlocking {
        val app = app()
        val delete = model(app)
        delete.typed = "Our Family"
        var told = false
        delete.onDeleted = { told = true }
        delete.delete()
        assertTrue(told)
        assertEquals(1, app.reasons.size)
        assertTrue(app.reasons.first().contains(app.hub.text(R.string.stepup_action_delete_all)))
        assertNull("the family and its session are gone", app.fake.viewerId())
    }

    @Test
    fun aServiceThatFailsKeepsTheFamilyUntilARetryWorks() = runBlocking {
        val app = app(Scenario.DeleteFails, stepUpFresh = true)
        val delete = model(app)
        delete.typed = "Our Family"
        var told = 0
        delete.onDeleted = { told++ }
        delete.delete()
        assertEquals(0, told)
        assertTrue(delete.isRetry)
        // The failure names the service as the family's list knows it.
        assertTrue(delete.failure is DeleteFailure.Upstream)
        assertEquals("Diary", delete.failure?.name("en"))
        assertEquals("Our Family", app.fake.account().name)
        delete.delete()
        assertEquals(1, told)
        assertFalse(delete.isRetry)
    }

    @Test
    fun aServiceThatIsNotInstalledSaysSo() = runBlocking {
        val app = app(Scenario.DeleteKept, stepUpFresh = true)
        val delete = model(app)
        delete.typed = "Our Family"
        delete.delete()
        assertEquals("not the plain failure", DeleteFailure.NotDeployed("weather"), delete.failure)
        assertTrue(delete.isRetry)
        assertEquals("Our Family", app.fake.account().name)
    }

    @Test
    fun anotherRefusalIsTheAlertsAndNotTheCard() = runBlocking {
        // A member has no right to delete: the hub says 403, the page's alert says it.
        val app = app(Scenario.Member, stepUpFresh = true)
        val delete = model(app)
        delete.typed = "Our Family"
        delete.delete()
        assertNull(delete.failure)
        assertNotNull(delete.error)
        assertFalse(delete.isRetry)
    }

    @Test
    fun aCancelledStepUpChangesNothing() = runBlocking {
        val app = app()
        app.env.verifier.failure = PasskeyError.CANCELLED
        val delete = model(app)
        delete.typed = "Our Family"
        var told = false
        delete.onDeleted = { told = true }
        delete.delete()
        assertTrue(!told && delete.failure == null && delete.error == null)
        assertFalse(delete.busy)
    }

    @Test
    fun aWrongNameNeverCallsTheHub() = runBlocking {
        val app = app(stepUpFresh = true)
        val delete = model(app)
        delete.typed = "Another"
        delete.delete()
        assertEquals(0, app.reasons.size)
        assertEquals("Our Family", app.fake.account().name)
    }

    @Test
    fun theFarewellForgetsTheHubItsKeyAndShowsOnceUntilClosed() = runBlocking {
        val app = app()
        val origin = app.hub.saved.origin
        val document = (app.fake.discovery() as DiscoveryFetch.Document).document
        assertTrue("this device has a key for the hub", app.env.keys.keys(RelyingParty.of(document).id).isNotEmpty())
        val delete = model(app)
        delete.typed = "Our Family"
        delete.onDeleted = { app.model.accountDeleted(app.hub, it) }
        delete.delete()
        assertTrue(app.model.showsFarewell)
        assertNull(app.model.active)
        assertTrue(app.model.hubs.isEmpty())
        assertTrue(app.env.savedHubs().none { it.origin == origin })
        assertTrue("the app's own key for the hub is forgotten", app.env.keys.keys(RelyingParty.of(document).id).isEmpty())
        val before = app.model.rootOnboarding
        app.model.closeFarewell()
        assertFalse(app.model.showsFarewell)
        assertTrue("no other hub: the welcome, from scratch", app.model.onboarding != null && app.model.onboarding !== before)
    }

    @Test
    fun closingTheFarewellGoesToTheNextSavedHub() = runBlocking {
        val second = FakeHub(Scenario.Member, origin = "https://second.example.org")
        val app = app(stepUpFresh = true, others = listOf(second))
        assertEquals(2, app.model.hubs.size)
        val delete = model(app)
        delete.typed = "Our Family"
        delete.onDeleted = { app.model.accountDeleted(app.hub, it) }
        delete.delete()
        assertTrue(app.model.showsFarewell)
        app.model.closeFarewell()
        assertFalse(app.model.showsFarewell)
        assertEquals("https://second.example.org", app.model.active?.saved?.origin)
        assertEquals(listOf("https://second.example.org"), app.model.hubs.map { it.origin })
    }

    @Test
    fun closingTheFarewellTwiceDoesNotChangeTheHubOnScreen() = runBlocking {
        val second = FakeHub(Scenario.Member, origin = "https://second.example.org")
        val app = app(stepUpFresh = true, others = listOf(second))
        val delete = model(app)
        delete.typed = "Our Family"
        delete.onDeleted = { app.model.accountDeleted(app.hub, it) }
        delete.delete()
        app.model.closeFarewell()
        val active = app.model.active
        app.model.closeFarewell()
        assertEquals(active, app.model.active)
    }

    /** One hub, two families, one tablet: only the keys of the deleted family's people are forgotten. */
    @Test
    fun aKeyOfAPersonOfAnotherFamilyStays() = runBlocking {
        val app = app(Scenario.LeaveOwner, stepUpFresh = true)
        val relyingParty = RelyingParty.of((app.fake.discovery() as DiscoveryFetch.Document).document)
        for (person in listOf("per_bella", "per_morgan")) {
            SignInCoordinator.register(
                app.fake, app.env.authenticator(relyingParty), app.fake.issueDeviceLink(person), null, null, reason = "Create",
            )
        }
        app.fake.signInAs("per_sam")
        app.fake.grantStepUp()
        fun has(person: String) = app.env.keys.keys(relyingParty.id).any { it.hasUserHandle(person.encodeToByteArray()) }
        assertTrue(has("per_sam") && has("per_bella") && has("per_morgan"))

        val delete = model(app)
        delete.typed = "Our Family"
        delete.onDeleted = { app.model.accountDeleted(app.hub, it) }
        delete.delete()

        assertTrue(app.model.showsFarewell)
        assertFalse("the owner's and the member's are gone", has("per_sam") || has("per_bella"))
        assertTrue("the neighbour's stays", has("per_morgan"))
        assertEquals("the welcome offers them the hub", listOf(app.hub.saved.origin), app.env.knownHubs().map { it.string })
    }

    /** The page was made again while the hub worked, and its family is not read yet: the people are still known. */
    @Test
    fun thePeopleAreThoseOfTheMomentOfTheDeletion() = runBlocking {
        val gate = CompletableDeferred<Unit>()
        val app = FamilyApp.make(Scenario.LeaveOwner, stepUpFresh = true, client = { SlowDeletion(it, gate) })
            .also { this@DeleteModelTest.app = it }
        val delete = model(app)
        delete.typed = "Our Family"
        val people = delete.family.account!!.members.map { it.id }
        var gone: List<String>? = null
        delete.onDeleted = { gone = it }
        val job = launch(start = CoroutineStart.UNDISPATCHED) { delete.delete() }
        delete.family = FamilyModel(app.hub)

        gate.complete(Unit)
        job.join()

        assertTrue(people.size > 1)
        assertEquals(people, gone)
    }

    /** The name was typed before the slow read of the family came: the people of that read count too. */
    @Test
    fun aFamilyThatIsReadWhileTheHubWorksCounts() = runBlocking {
        val gate = CompletableDeferred<Unit>()
        val app = FamilyApp.make(Scenario.LeaveOwner, stepUpFresh = true, client = { SlowDeletion(it, gate) })
            .also { this@DeleteModelTest.app = it }
        val read = FamilyModel(app.hub).also { it.load() }
        val delete = DeleteModel(app.hub, FamilyModel(app.hub))
        delete.typed = "Our Family"
        var gone: List<String>? = null
        delete.onDeleted = { gone = it }
        val job = launch(start = CoroutineStart.UNDISPATCHED) { delete.delete() }
        delete.family = read

        gate.complete(Unit)
        job.join()

        assertEquals(read.account!!.members.map { it.id }, gone)
    }

    /** The answer came after another hub was opened: this one is forgotten all the same, the other stays in front. */
    @Test
    fun aHubWhoseFamilyWentWhileItAnsweredIsForgottenToo() = runBlocking {
        val gate = CompletableDeferred<Unit>()
        val second = FakeHub(Scenario.Member, origin = "https://second.example.org")
        val app = FamilyApp.make(
            Scenario.LeaveOwner, stepUpFresh = true, others = listOf(second),
            client = { fake -> if (fake === second) fake else SlowDeletion(fake, gate) },
        ).also { this@DeleteModelTest.app = it }
        val delete = model(app)
        delete.typed = "Our Family"
        delete.onDeleted = { app.model.accountDeleted(app.hub, it) }
        val job = launch(start = CoroutineStart.UNDISPATCHED) { delete.delete() }
        assertTrue(job.isActive && delete.busy)
        app.model.activate(app.model.hubs.first { it.origin == "https://second.example.org" })

        gate.complete(Unit)
        job.join()

        assertEquals("https://second.example.org", app.model.active?.saved?.origin)
        assertFalse("nobody is told goodbye over another hub", app.model.showsFarewell)
        assertEquals(listOf("https://second.example.org"), app.env.savedHubs().map { it.origin })
        assertNotNull("the other hub's session is untouched", second.viewerId())
    }
}
