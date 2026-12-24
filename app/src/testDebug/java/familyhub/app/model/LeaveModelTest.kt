package familyhub.app.model

import familyhub.app.R
import familyhub.fakehub.DemoWords
import familyhub.fakehub.FakeHub
import familyhub.fakehub.Scenario
import familyhub.hubkit.auth.PasskeyError
import familyhub.hubkit.auth.RelyingParty
import familyhub.hubkit.client.HubApi
import familyhub.hubkit.client.HubOrigin
import familyhub.hubkit.discovery.DiscoveryFetch
import familyhub.hubkit.models.Account
import familyhub.hubkit.models.SelfDelete
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.cancel
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * «Delete my account»: the model of its page, and what the app forgets afterwards. The suites `LeaveModelTests` and
 * `LeaveAppTests` of `fh:ios/FamilyHubTests/Family/LeaveTests.swift` (family-hub v1.17.1) on a `FakeHub`.
 */
class LeaveModelTest {
    private val apps = mutableListOf<FamilyApp>()

    @After
    fun tearDown() = apps.forEach { it.close() }

    private fun app(
        scenario: Scenario = Scenario.LeaveMember,
        stepUpFresh: Boolean = false,
        others: List<FakeHub> = emptyList(),
        conditions: FakeHub.Conditions = FakeHub.Conditions(),
        client: (FakeHub) -> HubApi = { it },
    ) = FamilyApp.make(scenario, stepUpFresh, others, conditions = conditions, client = client).also { apps += it }

    /** The hub's answer to the deletion waits until [gate] is open. */
    private class SlowDeletion(private val fake: FakeHub, private val gate: CompletableDeferred<Unit>) : HubApi by fake {
        override suspend fun deleteMe(confirm: String) {
            fake.deleteMe(confirm)
            gate.await()
        }
    }

    private suspend fun relyingParty(app: FamilyApp) = RelyingParty.of((app.fake.discovery() as DiscoveryFetch.Document).document)

    /** Whose keys for the hub this device holds. */
    private suspend fun keyOwners(app: FamilyApp): List<String> {
        val people = listOf("per_alice", "per_sam", "per_bella", "per_riley", "per_dana")
        return app.env.keys.keys(relyingParty(app).id).map { key -> people.single { key.hasUserHandle(it.encodeToByteArray()) } }.sorted()
    }

    private fun model(app: FamilyApp): LeaveModel = runBlocking {
        LeaveModel(app.hub, FamilyModel(app.hub).also { it.load() })
    }

    /** The person types their name and deletes their account, as the page wires it. */
    private suspend fun leave(app: FamilyApp) {
        val leave = model(app)
        leave.typed = leave.name
        leave.onLeft = { app.model.personLeft(app.hub) }
        leave.leave()
    }

    // The page's model

    @Test
    fun thePageFollowsWhatTheHubSaysAboutThePerson() {
        val expected = mapOf(
            Scenario.LeaveMember to SelfDelete.Allowed,
            Scenario.LeaveOwner to SelfDelete.Allowed,
            Scenario.LeaveLastOwner to SelfDelete.LastOwner,
            Scenario.LeaveSuperadmin to SelfDelete.Superadmin,
        )
        for ((scenario, state) in expected) assertEquals(scenario.wire, state, model(app(scenario)).state)
    }

    @Test
    fun aHubThatDoesNotOfferItHasNoState() {
        val leave = model(app(conditions = FakeHub.Conditions(selfDelete = false)))
        assertNull(leave.state)
        assertFalse(leave.isOffered)
    }

    /** The page comes back after the process died, before the account is read: it waits, and does not close. */
    @Test
    fun anAccountThatIsNotReadYetIsNoRefusal() {
        val leave = LeaveModel(app().hub, FamilyModel(app().hub))
        assertNull(leave.state)
        assertTrue(leave.isOffered)
    }

    @Test
    fun theButtonWaitsForThePersonsOwnName() {
        val leave = model(app())
        assertEquals("Bella", leave.name)
        assertFalse(leave.matches)
        leave.typed = "bella"
        assertFalse("the name is case sensitive", leave.matches)
        leave.typed = "Our Family"
        assertFalse("the family's name is not the person's", leave.matches)
        leave.typed = " Bella "
        assertTrue(leave.matches)
    }

    @Test
    fun leavingAsksForAStepUpTellsTheAppAndTheHubForgetsThePerson() = runBlocking {
        val app = app()
        val leave = model(app)
        leave.typed = " Bella "
        var told = false
        leave.onLeft = { told = true }
        leave.leave()
        assertTrue(told)
        assertEquals(1, app.reasons.size)
        assertTrue(app.reasons.first().contains(app.hub.text(R.string.stepup_action_leave)))
        assertNull("the person and their session are gone", app.fake.viewerId())
        assertNull(leave.error)
        assertFalse(leave.busy)
    }

    @Test
    fun anOwnerLeavesWhileAnotherOwnerRemains() = runBlocking {
        val leave = model(app(Scenario.LeaveOwner, stepUpFresh = true))
        leave.typed = "Sam"
        var told = false
        leave.onLeft = { told = true }
        leave.leave()
        assertTrue(told)
    }

    @Test
    fun aWrongNameNeverCallsTheHub() = runBlocking {
        val app = app()
        val leave = model(app)
        leave.typed = "Alice"
        leave.onLeft = { throw AssertionError("nobody left") }
        leave.leave()
        assertEquals(0, app.reasons.size)
        assertEquals("Our Family", app.fake.account().name)
    }

    @Test
    fun aCancelledStepUpLeavesEverythingAsItWas() = runBlocking {
        val app = app()
        app.env.verifier.failure = PasskeyError.CANCELLED
        val leave = model(app)
        leave.typed = "Bella"
        leave.onLeft = { throw AssertionError("nobody left") }
        leave.leave()
        assertNull(leave.error)
        assertEquals("what was typed stays", "Bella", leave.typed)
        assertEquals(SelfDelete.Allowed, leave.state)
        assertFalse(leave.busy)
        assertTrue("the person is still there", app.fake.account().members.any { it.name == "Bella" })
    }

    @Test
    fun aRefusalThatArrivesInAnswerTurnsThePageBeforeAnyStepUp() = runBlocking {
        val app = app(conditions = FakeHub.Conditions(selfDeleteRefusal = SelfDelete.LastOwner))
        val leave = model(app)
        assertEquals("the account still said allowed", SelfDelete.Allowed, leave.state)
        leave.typed = "Bella"
        leave.onLeft = { throw AssertionError("nobody left") }
        leave.leave()
        assertEquals(SelfDelete.LastOwner, leave.state)
        assertNull("the page explains it, no alert", leave.error)
        assertEquals("a refusal comes before the step-up", 0, app.reasons.size)
        // Nothing more is sent once the page says no.
        app.fake.setConditions(FakeHub.Conditions())
        leave.leave()
        assertTrue(app.fake.account().members.any { it.name == "Bella" })
    }

    @Test
    fun anotherFailureIsTheAlerts() = runBlocking {
        val app = app(stepUpFresh = true)
        val leave = model(app)
        leave.typed = "Bella"
        app.fake.update { it.copy(unreachable = true) }
        leave.leave()
        assertNotNull(leave.error)
        assertEquals(SelfDelete.Allowed, leave.state)
        assertFalse(leave.busy)
    }

    /** The refusal is explained at once: neither the page nor «Back» waits for the account that is read again behind it. */
    @Test
    fun theRefusalDoesNotWaitForTheAccountToBeReadAgain() = runBlocking<Unit> {
        val gate = CompletableDeferred<Unit>()
        var slow = false
        val app = app(
            stepUpFresh = true, conditions = FakeHub.Conditions(selfDeleteRefusal = SelfDelete.LastOwner),
            client = { fake ->
                object : HubApi by fake {
                    override suspend fun account(): Account {
                        if (slow) gate.await()
                        return fake.account()
                    }
                }
            },
        )
        val leave = model(app)
        slow = true
        leave.typed = "Bella"
        withTimeout(5_000) { leave.leave() }
        assertEquals(SelfDelete.LastOwner, leave.state)
        assertFalse(leave.busy)
        gate.complete(Unit)
    }

    /** Another owner joined while the page was open: it asks again when the app comes back to it, and not before. */
    @Test
    fun aRefusalIsAskedAgainWhenTheAppComesBack() = runBlocking {
        val app = app(conditions = FakeHub.Conditions(selfDeleteRefusal = SelfDelete.LastOwner))
        val leave = model(app)
        leave.read(epoch = 1)
        leave.typed = "Bella"
        leave.leave()
        assertEquals(SelfDelete.LastOwner, leave.state)
        app.fake.setConditions(FakeHub.Conditions())

        leave.read(epoch = 1)
        assertEquals("the same visit, after a rotation", SelfDelete.LastOwner, leave.state)
        leave.read(epoch = 2)
        assertEquals(SelfDelete.Allowed, leave.state)
    }

    @Test
    fun onlyAnOwnerIsOfferedDeletingTheWholeFamilyInstead() {
        assertTrue(model(app(Scenario.LeaveLastOwner)).offersDeleteAll)
        assertFalse(model(app(Scenario.LeaveSuperadmin)).offersDeleteAll)
        assertFalse(model(app(Scenario.LeaveMember)).offersDeleteAll)
    }

    // The app

    @Test
    fun theAppForgetsTheHubItsKeyAndShowsThePersonsFarewell() = runBlocking {
        val app = app()
        val rpId = RelyingParty.of((app.fake.discovery() as DiscoveryFetch.Document).document).id
        assertTrue("this device has a key for the hub", app.env.keys.keys(rpId).isNotEmpty())
        leave(app)
        assertTrue(app.model.showsFarewell && app.model.farewellIsPerson)
        assertNull(app.model.active)
        assertTrue("the saved hub is gone", app.model.hubs.isEmpty() && app.env.savedHubs().isEmpty())
        assertTrue("the app's key for it is forgotten", app.env.keys.keys(rpId).isEmpty())
        app.model.closeFarewell()
        assertFalse(app.model.showsFarewell)
        assertNotNull("no other hub: the welcome", app.model.onboarding)
    }

    /** A shared tablet: the other person's key may be their only passkey, and their account is alive. */
    @Test
    fun anotherPersonsKeyForTheSameHubStays() = runBlocking {
        val app = app(stepUpFresh = true)
        SignInCoordinator.register(
            app.fake, app.env.authenticator(relyingParty(app)), app.fake.issueDeviceLink("per_sam"), null, null, reason = "Create",
        )
        app.fake.signInAs("per_bella")
        app.fake.grantStepUp()
        assertEquals(listOf("per_bella", "per_sam"), keyOwners(app))

        leave(app)

        assertTrue(app.model.showsFarewell)
        assertEquals(listOf("per_sam"), keyOwners(app))
        assertEquals("the welcome offers them the hub", listOf(app.hub.saved.origin), app.env.knownHubs().map { it.string })
        val signedIn = SignInCoordinator.signIn(app.fake, app.env.authenticator(relyingParty(app)), reason = "Sign in")
        assertEquals("per_sam", signedIn.person.id)
    }

    /** The answer came after another hub was opened: this one is forgotten all the same, the other stays in front. */
    @Test
    fun aHubLeftWhileItAnswersIsForgottenToo() = runBlocking {
        val gate = CompletableDeferred<Unit>()
        val second = FakeHub(Scenario.Member, origin = "https://second.example.org")
        val app = app(stepUpFresh = true, others = listOf(second), client = { if (it === second) it else SlowDeletion(it, gate) })
        val job = launch(start = CoroutineStart.UNDISPATCHED) { leave(app) }
        assertTrue(job.isActive)
        app.model.activate(app.model.hubs.first { it.origin == "https://second.example.org" })

        gate.complete(Unit)
        job.join()

        assertEquals("https://second.example.org", app.model.active?.saved?.origin)
        assertFalse("nobody is told goodbye over another hub", app.model.showsFarewell)
        assertEquals(listOf("https://second.example.org"), app.env.savedHubs().map { it.origin })
        assertEquals(emptyList<String>(), keyOwners(app))
        assertNotNull("the other hub's session is untouched", second.viewerId())
    }

    /** Sam signed in on the same hub before Bella's answer came: the record, the session and the hub are theirs. */
    @Test
    fun aPersonWhoSignedInMeanwhileKeepsTheHub() = runBlocking {
        val gate = CompletableDeferred<Unit>()
        val app = app(stepUpFresh = true, client = { SlowDeletion(it, gate) })
        val job = launch(start = CoroutineStart.UNDISPATCHED) { leave(app) }
        assertTrue(job.isActive)
        // As a link does before it replaces the person: this device's session of Bella ends first.
        app.model.signOut(app.hub.saved)
        val signedIn = SignInCoordinator.register(
            app.fake, app.env.authenticator(relyingParty(app)), app.fake.issueDeviceLink("per_sam"), null, null, reason = "Create",
        )
        app.model.remember(HubOrigin.parse(app.hub.saved.origin)!!, signedIn)

        gate.complete(Unit)
        job.join()

        assertEquals(listOf("per_sam"), app.env.savedHubs().map { it.personId })
        assertEquals("their session is open", "per_sam", app.fake.viewerId())
        assertEquals("only the leaver's key is gone", listOf("per_sam"), keyOwners(app))
        assertFalse(app.model.showsFarewell)
    }

    /** The person looked at another hub and came back before the answer: the hub is as gone as on its own page. */
    @Test
    fun thePersonWhoCameBackToTheHubIsToldGoodbye() = runBlocking {
        val gate = CompletableDeferred<Unit>()
        val second = FakeHub(Scenario.Member, origin = "https://second.example.org")
        val app = app(stepUpFresh = true, others = listOf(second), client = { if (it === second) it else SlowDeletion(it, gate) })
        val job = launch(start = CoroutineStart.UNDISPATCHED) { leave(app) }
        val first = app.hub.saved
        app.model.activate(app.model.hubs.first { it.origin == "https://second.example.org" })
        app.model.activate(first)
        assertTrue(job.isActive && app.model.active !== app.hub)

        gate.complete(Unit)
        job.join()

        assertTrue(app.model.showsFarewell && app.model.farewellIsPerson)
        assertNull(app.model.active)
        assertEquals(listOf("https://second.example.org"), app.env.savedHubs().map { it.origin })
    }

    @Test
    fun theSnapshotGoesWithThePersonAndWithTheFamily() = runBlocking {
        for ((scenario, person) in listOf(Scenario.LeaveMember to "per_bella", Scenario.LeaveOwner to "per_sam")) {
            val rig = SnapshotRig()
            val model = rig.launch(rig.env(FakeHub(scenario, stepUpFresh = true)))
            assertNotNull("on disk after the launch", rig.found(person))
            if (person == "per_bella") model.personLeft(model.active!!) else model.accountDeleted(model.active!!, emptyList())
            assertNull(scenario.wire, rig.found(person))
            assertTrue(model.showsFarewell)
            rig.close()
        }
    }

    // The demo

    /** The demo shows the whole flow, though Alice is its superadmin, and ends without a farewell. */
    @Test
    fun leavingInTheDemoEndsTheDemo() = runBlocking {
        val scope = CoroutineScope(Job() + Dispatchers.Unconfined)
        val outside = AppModel(FakeAppEnvironment(emptyList(), language = { "en" }), scope)
        outside.enterDemo(DemoWords())
        val demo = outside.demo!!
        val hub = demo.active!!
        val leave = LeaveModel(hub, FamilyModel(hub).also { it.load() })
        assertEquals(SelfDelete.Allowed, leave.state)
        leave.typed = leave.name
        leave.onLeft = { demo.personLeft(hub) }
        leave.leave()
        assertNull("the demo is over", outside.demo)
        assertFalse(outside.showsFarewell || demo.showsFarewell)
        assertNotNull("the welcome", outside.onboarding)
        scope.cancel()
    }

    @Test
    fun otherSavedHubsAreUntouchedAndTheNextOneOpens() = runBlocking {
        val second = FakeHub(Scenario.Member, origin = "https://second.example.org")
        val app = app(stepUpFresh = true, others = listOf(second))
        leave(app)
        assertTrue(app.model.showsFarewell)
        assertEquals("only this hub was forgotten", listOf("https://second.example.org"), app.model.hubs.map { it.origin })
        assertNotNull("the other hub's session is untouched", second.viewerId())
        app.model.closeFarewell()
        assertEquals("https://second.example.org", app.model.active?.saved?.origin)
    }

    @Test
    fun theFamilysFarewellIsNotThePersons() = runBlocking {
        val app = app(Scenario.Default)
        app.model.accountDeleted(app.hub, emptyList())
        assertTrue(app.model.showsFarewell)
        assertFalse(app.model.farewellIsPerson)
    }
}
