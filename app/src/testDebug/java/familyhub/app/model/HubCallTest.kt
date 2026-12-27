package familyhub.app.model

import familyhub.app.R
import familyhub.fakehub.FakeHub
import familyhub.hubkit.auth.PasskeyError
import familyhub.hubkit.auth.RelyingParty
import familyhub.hubkit.auth.deleteKeys
import familyhub.hubkit.client.HubApi
import familyhub.hubkit.client.HubError
import familyhub.hubkit.client.HubErrorCode
import familyhub.hubkit.client.HubOrigin
import familyhub.hubkit.discovery.DiscoveryFetch
import familyhub.hubkit.models.AccountModule
import familyhub.hubkit.models.Me
import familyhub.hubkit.models.SetupScope
import familyhub.hubkit.models.StepUp
import familyhub.hubkit.models.WebAuthnOptions
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.async
import kotlinx.coroutines.cancel
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.yield
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotSame
import org.junit.Assert.assertNull
import org.junit.Assert.assertSame
import org.junit.Assert.assertTrue
import org.junit.Assert.fail
import org.junit.Test

/**
 * `ActiveHub.call`, the one way the screens call the hub: the cases of `fh:ios/FamilyHubTests/StepUpHelperTests.swift`
 * (family-hub v1.11.0) on `FakeHub`, with the real app authenticator and a key this device registered for the person.
 * The owner's prompt is `FakeUserVerifier`: its titles count the ceremonies.
 *
 * iOS calls `createDeviceLink` and `removeMember`, which the Android `HubApi` does not have yet; the step-up write here
 * is `setModuleEnabled` (owner, step-up), which the hub guards the same way (`RequireStepUp`).
 */
class HubCallTest {
    private val scope = CoroutineScope(Job() + Dispatchers.Unconfined)
    private val fake = FakeHub(stepUpFresh = true)
    private val inner = FakeAppEnvironment(listOf(fake), language = { "en" })
    private val api = CountingApi(fake)

    /** The fake device, whose hub client is [api]: it counts the calls and fails those a test scripts. */
    private val env = object : AppEnvironment by inner {
        override val access: HubAccess = DirectHubAccess { origin -> api.takeIf { origin.string == fake.origin } }
        override val connector: HubConnector = ApiHubConnector(access) { "en" }
    }

    private val prompts: List<String> get() = synchronized(inner.verifier.reasons) { inner.verifier.reasons.toList() }

    @After
    fun tearDown() = scope.cancel()

    /** This device registered a key for [people] (the last one is the viewer), then the app started on the hub. */
    private fun ready(people: List<String> = listOf("per_alice")): Pair<AppModel, ActiveHub> = runBlocking {
        val document = (fake.discovery() as DiscoveryFetch.Document).document
        val authenticator = inner.authenticator(RelyingParty.of(document))
        for (person in people) {
            SignInCoordinator.register(fake, authenticator, fake.issueDeviceLink(person), null, null, reason = "Create")
        }
        synchronized(inner.verifier.reasons) { inner.verifier.reasons.clear() }
        val model = AppModel(env, scope)
        model.start().join()
        val hub = model.active!!
        assertEquals(HubState.Ready, hub.state)
        model to hub
    }

    private fun schoolEnabled(): Boolean = runBlocking { fake.account().modules.first { it.id == "school" }.enabled }

    private suspend fun switchOffSchool(hub: ActiveHub) = hub.call(stepUp = "switch off School") {
        it.setModuleEnabled("school", enabled = false)
    }

    private fun stepUpPrompt(action: String) = inner.text(R.string.stepup_text, action)

    // StepUpHelperTests

    @Test
    fun aStepUpRunsTheCeremonyAndRepeatsOnce() {
        val (_, hub) = ready()
        fake.expireStepUp()

        runBlocking { switchOffSchool(hub) }

        assertTrue("the write went through", !schoolEnabled())
        assertEquals(listOf(stepUpPrompt("switch off School")), prompts)
        assertEquals(2, api.count("setModuleEnabled"))
        assertEquals(1, api.count("stepUpBegin"))
    }

    @Test
    fun noStepUpNeededMeansNoCeremony() {
        val (_, hub) = ready()

        runBlocking { switchOffSchool(hub) }

        assertTrue(prompts.isEmpty())
        assertEquals(0, api.count("stepUpBegin"))
    }

    /**
     * Both calls get `step_up_required` while the first one's prompt is still open: the second waits for that ceremony
     * instead of starting its own. Two ceremonies would mean two `stepup/begin` and two prompts.
     */
    @Test
    fun concurrentCallsShareOneStepUp() {
        val (_, hub) = ready()
        fake.expireStepUp()
        val hold = CompletableDeferred<Unit>()
        inner.verifier.hold = hold

        runBlocking {
            val first = async { switchOffSchool(hub) }
            val second = async { switchOffSchool(hub) }
            while (api.count("setModuleEnabled") < 2) yield()
            assertEquals("one prompt open for both calls", 1, prompts.size)
            hold.complete(Unit)
            first.await()
            second.await()
        }

        assertEquals(1, prompts.size)
        assertEquals(1, api.count("stepUpBegin"))
        assertEquals(1, api.count("stepUpFinish"))
        assertEquals("each call repeated once", 4, api.count("setModuleEnabled"))
    }

    @Test
    fun aCancelledStepUpDropsTheActionSilently() {
        val (model, hub) = ready()
        fake.expireStepUp()
        inner.verifier.failure = PasskeyError.CANCELLED

        assertDropped { switchOffSchool(hub) }

        assertNull("nothing is shown", model.dialog)
        assertTrue("nothing was written", schoolEnabled())
    }

    @Test
    fun aFailedStepUpSaysSoAndDropsTheAction() {
        assertTheStepUpFailsWith(R.string.stepup_failed) { inner.verifier.failure = PasskeyError.USER_VERIFICATION_FAILED }
    }

    /** The key was removed: the hub lists none this device holds (`noKeyForThisServer`). */
    @Test
    fun aStepUpWithoutAKeySaysSoAndDropsTheAction() {
        assertTheStepUpFailsWith(R.string.ios_login_no_key) {
            inner.keys.deleteKeys(HubOrigin.parse(fake.origin)!!)
        }
    }

    /** Android only: the Keystore dropped the key with the screen lock. */
    @Test
    fun aStepUpWithALostKeySaysSoAndDropsTheAction() {
        assertTheStepUpFailsWith(R.string.android_key_lost) { inner.verifier.failure = PasskeyError.KEY_LOST }
    }

    /** Android only: no screen lock, so the system's prompt cannot run. */
    @Test
    fun aStepUpWithoutAScreenLockSaysSoAndDropsTheAction() {
        assertTheStepUpFailsWith(R.string.android_no_screen_lock) {
            inner.verifier.failure = PasskeyError.NO_SCREEN_LOCK
        }
    }

    /** The device has a screen lock: the words must not send the person to set one. */
    @Test
    fun aStepUpWhosePromptCannotRunIsNotAMissingScreenLock() {
        assertTheStepUpFailsWith(R.string.stepup_failed) {
            inner.verifier.failure = PasskeyError.USER_VERIFICATION_UNAVAILABLE
        }
    }

    private fun assertTheStepUpFailsWith(message: Int, failure: () -> Unit) {
        val (model, hub) = ready()
        fake.expireStepUp()
        failure()

        assertDropped { switchOffSchool(hub) }

        assertEquals(AppDialog.Alert(R.string.error_title, message), model.dialog)
        assertTrue("nothing was written", schoolEnabled())
    }

    @Test
    fun aSecondStepUpRequiredGoesToTheCaller() {
        val (_, hub) = ready()
        api.fail("setModuleEnabled", HubError(HubErrorCode.StepUpRequired, 403, "this needs a fresh passkey"), times = 2)

        val error = hubError { switchOffSchool(hub) }

        assertEquals(HubErrorCode.StepUpRequired, error.code)
        assertEquals(1, prompts.size)
        assertEquals(2, api.count("setModuleEnabled"))
    }

    @Test
    fun anEndedSessionSignsInAgainWithOnePromptAndRepeats() {
        val (_, hub) = ready()
        fake.endSession()

        val me: Me = runBlocking { hub.call { it.me() } }

        assertEquals("Alice", me.person.name)
        assertEquals(listOf(inner.text(R.string.ios_reason_signin, fake.origin)), prompts)
        assertEquals(HubState.Ready, hub.state)
    }

    /** The person signs out, or the session ends by itself (below): no page of it outlives it. */
    @Test
    fun whatThePagesHeldGoesWithTheSession() {
        val (_, hub) = ready()
        hub.kept("page") { Any() }

        runBlocking { hub.signOut().join() }

        assertEquals(HubState.SignedOut(expired = false), hub.state)
        assertNull(hub.keptOrNull("page"))
    }

    @Test
    fun aCancelledSignInShowsTheSignInScreen() {
        val (model, hub) = ready()
        hub.kept("page") { Any() }
        fake.endSession()
        inner.verifier.failure = PasskeyError.CANCELLED

        assertDropped { hub.call { it.account() } }

        assertEquals(HubState.SignedOut(expired = true), hub.state)
        assertNull("what its pages held is gone", hub.keptOrNull("page"))
        assertSame("the hub stays the active one", hub, model.active)
    }

    @Test
    fun otherErrorsGoToTheCaller() {
        val (_, hub) = ready()

        val error = hubError { hub.call(stepUp = "switch on Nobody") { it.setModuleEnabled("mod_nobody", enabled = true) } }

        assertEquals(HubErrorCode.NotFound, error.code)
        assertEquals(404, error.status)
        assertTrue(prompts.isEmpty())
    }

    @Test
    fun badgesFollowTheWebsRule() {
        fun module(id: String, enabled: Boolean = true, configured: Boolean, healthy: Boolean, personal: Boolean = false) =
            AccountModule(
                id = id, name = id, description = "", enabled = enabled, configured = configured, healthy = healthy,
                mcpUrl = "https://hub.example.org/$id/mcp", setupScope = if (personal) SetupScope.Person else SetupScope.Account,
            )
        val modules = listOf(
            module("ok", configured = true, healthy = true),
            module("unconfigured", configured = false, healthy = true),
            module("down", configured = true, healthy = false),
            module("off", enabled = false, configured = false, healthy = false),
            module("personal-down", configured = false, healthy = false, personal = true),
            module("personal-ok", configured = false, healthy = true, personal = true),
        )

        assertEquals(3, servicesBadge(modules, owner = true))
        assertEquals(2, servicesBadge(modules, owner = false))
    }

    // An answer belongs to this hub and this session (`ActiveHub.call`'s epoch on iOS)

    /** The answer lands after the session here ended (another link signed the hub out): nobody gets it. */
    @Test
    fun anAnswerThatLandsAfterTheSessionEndedIsDropped() {
        val (_, hub) = ready()
        val answer = CompletableDeferred<Unit>()

        runBlocking {
            val call = async { runCatching { hub.call { answer.await(); it.me() } } }
            yield()
            hub.signedOut()
            answer.complete(Unit)
            assertTrue(call.await().exceptionOrNull() is ActionDroppedException)
        }
    }

    /**
     * Another person's key was chosen, so the hub became theirs: a screen that still holds the old hub sends nothing
     * through it (its client carries the new person's session now) and hears nothing.
     */
    @Test
    fun aHubThatWasReplacedAnswersNobody() {
        val (model, hub) = ready(listOf("per_bob", "per_alice"))
        fake.endSession()
        runBlocking {
            val call = async { runCatching { hub.call { it.me() } } }
            awaitChoice(model).choose(1)
            call.await()
        }
        assertNotSame(hub, model.active)

        assertDropped { switchOffSchool(hub) }

        assertEquals("nothing was sent", 0, api.count("setModuleEnabled"))
        assertTrue(schoolEnabled())
    }

    // The account chooser (`Ceremonies.swift`, `AppKeyCeremony.assert`)

    @Test
    fun keysOfSeveralPeopleAskWhoSignsInAgain() {
        val (model, hub) = ready(listOf("per_bob", "per_alice"))
        fake.endSession()

        val me = runBlocking {
            val call = async { hub.call { it.me() } }
            val choice = awaitChoice(model)
            assertEquals(R.string.ios_login_choose, choice.title)
            assertEquals(listOf("Alice", "Bob"), choice.options)
            assertTrue("the person picks before the prompt", prompts.isEmpty())
            choice.choose(0)
            call.await()
        }

        assertEquals("per_alice", me.person.id)
        assertEquals(1, prompts.size)
        assertNull(model.dialog)
    }

    @Test
    fun choosingAnotherPersonGivesThemTheHubAndDropsTheAction() {
        val (model, hub) = ready(listOf("per_bob", "per_alice"))
        fake.endSession()

        runBlocking {
            val call = async { runCatching { hub.call { it.me() } } }
            awaitChoice(model).choose(1)
            assertTrue(call.await().exceptionOrNull() is ActionDroppedException)
        }

        val now = model.active!!
        assertNotSame(hub, now)
        assertEquals("per_bob", now.saved.personId)
        assertEquals("per_bob", fake.viewerId())
    }

    @Test
    fun aCancelledChoiceIsACancelledSignIn() {
        val (model, hub) = ready(listOf("per_bob", "per_alice"))
        fake.endSession()

        runBlocking {
            val call = async { runCatching { hub.call { it.me() } } }
            model.dismiss(awaitChoice(model))
            assertTrue(call.await().exceptionOrNull() is ActionDroppedException)
        }

        assertTrue("nobody was asked to confirm", prompts.isEmpty())
        assertEquals(HubState.SignedOut(expired = true), hub.state)
        assertNull(model.dialog)
    }

    private suspend fun awaitChoice(model: AppModel): AppDialog.Choice {
        while (model.dialog !is AppDialog.Choice) yield()
        return model.dialog as AppDialog.Choice
    }

    private fun assertDropped(block: suspend () -> Unit) {
        try {
            runBlocking { block() }
            fail("the action was not dropped")
        } catch (_: ActionDroppedException) {
        }
    }

    private fun hubError(block: suspend () -> Unit): HubError {
        try {
            runBlocking { block() }
        } catch (e: HubError) {
            return e
        }
        throw AssertionError("no HubError")
    }
}

/**
 * [fake] as the app's client: counts the calls by name, and fails the next calls of a name as a test scripts
 * (`ScriptedHub` of the iOS tests).
 */
private class CountingApi(private val fake: FakeHub) : HubApi by fake {
    private val counts = mutableMapOf<String, Int>()
    private val failures = mutableMapOf<String, Pair<HubError, Int>>()

    fun count(name: String): Int = synchronized(this) { counts[name] ?: 0 }

    /** The next [times] calls of [name] throw [error] without reaching the hub. */
    fun fail(name: String, error: HubError, times: Int) = synchronized(this) { failures[name] = error to times }

    private fun record(name: String) = synchronized(this) {
        counts[name] = (counts[name] ?: 0) + 1
        val (error, left) = failures[name] ?: return@synchronized
        if (left > 0) {
            failures[name] = error to left - 1
            throw error
        }
    }

    override suspend fun setModuleEnabled(id: String, enabled: Boolean) {
        record("setModuleEnabled")
        fake.setModuleEnabled(id, enabled)
    }

    override suspend fun stepUpBegin(): WebAuthnOptions {
        record("stepUpBegin")
        return fake.stepUpBegin()
    }

    override suspend fun stepUpFinish(credential: ByteArray): StepUp {
        record("stepUpFinish")
        return fake.stepUpFinish(credential)
    }
}
