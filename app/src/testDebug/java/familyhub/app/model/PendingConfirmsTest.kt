package familyhub.app.model

import familyhub.fakehub.FakeHub
import familyhub.hubkit.client.ClientIdentity
import familyhub.hubkit.client.HubApi
import familyhub.hubkit.client.HubClient
import familyhub.hubkit.client.HubError
import familyhub.hubkit.client.InMemorySessionStore
import familyhub.hubkit.client.StoredSession
import familyhub.hubkit.confirm.PendingConfirm
import familyhub.hubkit.discovery.DiscoveryDocument
import familyhub.hubkit.discovery.DiscoveryFetch
import familyhub.hubkit.testing.TestHub
import familyhub.hubkit.testing.TestHub.Companion.json
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.cancel
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import mockwebserver3.MockResponse
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test
import java.time.Duration
import java.time.Instant

/**
 * The list behind the banner (`PendingConfirm`'s reads of `ConfirmCenter.refreshPending`,
 * `fh:ios/FamilyHub/Confirm/ConfirmCenter.swift`, family-hub v1.11.0): when the hub is asked, what it keeps and drops,
 * and what a hub that has no such route means.
 */
class PendingConfirmsTest {
    private val scope = CoroutineScope(Job() + Dispatchers.Unconfined)
    private val testHub = TestHub()

    @After
    fun tearDown() {
        scope.cancel()
        testHub.close()
    }

    /** [fake] as the app's client: counts the reads of the list, and fails the next ones when told to. */
    private class CountingApi(private val fake: FakeHub) : HubApi by fake {
        var reads = 0
        var failure: HubError? = null

        /** Where the list is read from instead of the fake hub, when set. */
        var real: HubApi? = null

        override suspend fun pendingConfirms(): List<PendingConfirm> {
            reads += 1
            failure?.let { throw it }
            return (real ?: fake).pendingConfirms()
        }
    }

    private fun document(fake: FakeHub): DiscoveryDocument = runBlocking { (fake.discovery() as DiscoveryFetch.Document).document }

    private fun started(fake: FakeHub, api: HubApi): ActiveHub = runBlocking {
        val model = AppModel(ScriptedEnvironment(ScriptedHub(api = api, document = document(fake))), scope)
        model.start().join()
        model.active!!.also { assertEquals(HubState.Ready, it.state) }
    }

    private fun hubWithConfirmations(): Pair<FakeHub, CountingApi> {
        val fake = FakeHub(conditions = FakeHub.Conditions(confirm = true))
        return fake to CountingApi(fake)
    }

    @Test
    fun theOpenOnesComeNewestFirst() {
        val (fake, api) = hubWithConfirmations()
        fake.addConfirm("cf_1", "First")
        fake.addConfirm("cf_2", "Second")
        val hub = started(fake, api)

        runBlocking { hub.confirms.refresh() }

        assertEquals(listOf("cf_2", "cf_1"), hub.confirms.items.map { it.id })
        assertEquals("School diary · school: Second", hub.confirms.items.first().let { "${it.moduleLabel}: ${it.title}" })
    }

    @Test
    fun aHubThatDoesNotSayConfirmIsNotAsked() {
        val fake = FakeHub(conditions = FakeHub.Conditions(confirm = false))
        fake.addConfirm("cf_1", "First")
        val api = CountingApi(fake)
        val hub = started(fake, api)

        runBlocking { hub.confirms.refresh() }

        assertEquals(0, api.reads)
        assertEquals(emptyList<PendingConfirm>(), hub.confirms.items)
    }

    @Test
    fun aListThatIsNoLongerThereClearsTheBanner() {
        val (fake, api) = hubWithConfirmations()
        fake.addConfirm("cf_1", "First")
        val hub = started(fake, api)
        runBlocking { hub.confirms.refresh() }
        assertEquals(1, hub.confirms.items.size)

        // The hub answers an empty list (the person answered elsewhere, or the owner took the service from them).
        fake.update { it.copy(confirm = false) }
        runBlocking { hub.confirms.refresh() }

        assertEquals(emptyList<PendingConfirm>(), hub.confirms.items)
    }

    @Test
    fun aConfirmationPastItsExpiryIsDroppedAtOnce() {
        val (fake, api) = hubWithConfirmations()
        // The hub still lists it for its grace of 15 s: the phone's answer may be on its way.
        fake.addConfirm("cf_gone", "Past", expiresIn = Duration.ofSeconds(-5))
        fake.addConfirm("cf_open", "Open", expiresIn = Duration.ofMinutes(1))
        val hub = started(fake, api)

        runBlocking { hub.confirms.refresh() }

        assertEquals(listOf("cf_open"), hub.confirms.items.map { it.id })
    }

    @Test
    fun aConfirmationWhoseExpiryCannotBeReadStays() {
        // Like Swift's `?? .distantFuture`: a time the app cannot read is no reason to hide a request.
        val (fake, _) = hubWithConfirmations()
        val api = object : HubApi by fake {
            override suspend fun pendingConfirms() = listOf(
                PendingConfirm("cf_1", "vault", "Vault", "Share", code = "1", requires = "any", createdAt = "", expiresAt = "soon"),
            )
        }
        val hub = started(fake, api)

        runBlocking { hub.confirms.refresh() }

        assertEquals(listOf("cf_1"), hub.confirms.items.map { it.id })
    }

    @Test
    fun aFailedReadKeepsWhatIsShownAndSaysNothing() {
        val (fake, api) = hubWithConfirmations()
        fake.addConfirm("cf_1", "First")
        val hub = started(fake, api)
        runBlocking { hub.confirms.refresh() }

        api.failure = HubError.badAnswer(200, "not the expected shape")
        runBlocking { hub.confirms.refresh() }

        assertEquals(listOf("cf_1"), hub.confirms.items.map { it.id })
        assertNull(hub.connection.problem)
    }

    @Test
    fun aHubThatDoesNotAnswerKeepsWhatIsShownAndRaisesTheConnectionBannerOnly() {
        val (fake, api) = hubWithConfirmations()
        fake.addConfirm("cf_1", "First")
        val hub = started(fake, api)
        runBlocking { hub.confirms.refresh() }

        api.failure = HubError.unreachable()
        runBlocking { hub.confirms.refresh() }

        assertEquals(listOf("cf_1"), hub.confirms.items.map { it.id })
        assertEquals(HubConnection.Problem.HubUnreachable, hub.connection.problem)
    }

    /** The criterion: an older hub's `404` is "none", through the real client, and it is not a problem of the hub. */
    @Test
    fun anOlderHubsNotFoundMeansNoneAndNoProblem() {
        val (fake, api) = hubWithConfirmations()
        fake.addConfirm("cf_1", "First")
        val hub = started(fake, api)
        runBlocking { hub.confirms.refresh() }
        assertEquals(1, hub.confirms.items.size)

        val store = InMemorySessionStore()
        store.save(StoredSession(testHub.origin, "per_a", "ses_a", "A".repeat(42) + "a", Instant.now().plusSeconds(3600)))
        // The hub's document says confirm, as the app has read it, and the route answers 404 to the real client.
        api.real = HubClient(
            testHub.origin, "X-Family-Hub", ClientIdentity(version = "1.0.0", model = "Pixel 9", systemVersion = "16"),
            store, personId = "per_a", http = testHub.http,
        )
        for (answer in listOf(
            // Go's mux: plain text, no JSON.
            MockResponse.Builder().code(404).setHeader("Content-Type", "text/plain; charset=utf-8").body("404 page not found\n").build(),
            json(404, """{"error":"not_found","message":"not found"}"""),
        )) {
            testHub.enqueue(answer)
            runBlocking { hub.confirms.refresh() }

            assertEquals("/api/me/confirms", testHub.last.url.encodedPath)
            assertEquals(emptyList<PendingConfirm>(), hub.confirms.items)
            assertNull("an older hub is not a hub that does not answer", hub.connection.problem)
        }
    }

    @Test
    fun twoReadsAtOnceAreOne() {
        val (fake, _) = hubWithConfirmations()
        fake.addConfirm("cf_1", "First")
        val gate = CompletableDeferred<Unit>()
        var reads = 0
        val api = object : HubApi by fake {
            override suspend fun pendingConfirms(): List<PendingConfirm> {
                reads += 1
                gate.await()
                return fake.pendingConfirms()
            }
        }
        val hub = started(fake, api)

        val first = scope.launch { hub.confirms.refresh() }
        runBlocking { hub.confirms.refresh() }
        gate.complete(Unit)
        runBlocking { first.join() }

        assertEquals(1, reads)
        assertEquals(1, hub.confirms.items.size)
        assertEquals("cf_1", hub.confirms.items.single().id)
    }
}
