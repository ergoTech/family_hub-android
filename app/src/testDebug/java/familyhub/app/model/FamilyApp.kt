package familyhub.app.model

import familyhub.fakehub.FakeHub
import familyhub.fakehub.Scenario
import familyhub.hubkit.auth.RelyingParty
import familyhub.hubkit.client.HubApi
import familyhub.hubkit.discovery.DiscoveryFetch
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.cancel
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import java.time.Instant

/**
 * An app on one fake hub, with the Family tab's seams visible (`FamilyApp` of
 * `fh:ios/FamilyHubTests/Family/FamilyTestSupport.swift`, family-hub v1.11.0): the real app authenticator with a key this
 * device registered for the viewer, and the owner's prompt as [FakeUserVerifier], whose titles are the step-ups asked.
 * Runs where it is called (an unconfined scope), so a model test needs no looper.
 */
class FamilyApp private constructor(
    val fake: FakeHub,
    val env: FakeAppEnvironment,
    val model: AppModel,
    val hub: ActiveHub,
    private val scope: CoroutineScope,
) {
    /** The titles of the prompts shown, in order: one per step-up. */
    val reasons: List<String> get() = synchronized(env.verifier.reasons) { env.verifier.reasons.toList() }

    fun close() = scope.cancel()

    companion object {
        /**
         * The app started on a hub of [scenario] with its viewer signed in. A fresh step-up ([stepUpFresh]) means no
         * ceremony; otherwise the first write that needs one asks for it. [others] are more saved hubs of the device,
         * after the first.
         */
        fun make(
            scenario: Scenario = Scenario.Default,
            stepUpFresh: Boolean = false,
            others: List<FakeHub> = emptyList(),
            /** The hub's clock, for a test that moves it by hand. */
            now: () -> Instant = Instant::now,
            /** What the hub does about pins, discovery and so on. */
            conditions: FakeHub.Conditions = FakeHub.Conditions(),
            /** The hub's client: the fake hub itself, unless a test wraps it. */
            client: (FakeHub) -> HubApi = { it },
            /** The app's language, read each time: a test changes it under the running app. */
            language: () -> String = { "en" },
            /** What a tapped notification is checked with. */
            taps: PushTaps? = null,
        ): FamilyApp = runBlocking {
            val scope = CoroutineScope(Job() + Dispatchers.Unconfined)
            val fake = FakeHub(scenario, conditions, now = now, stepUpFresh = false)
            val env = FakeAppEnvironment(listOf(fake) + others, language = language, client = client, taps = taps)
            val viewer = fake.viewerId() ?: error("a scenario with a viewer")
            val document = (fake.discovery() as DiscoveryFetch.Document).document
            val authenticator = env.authenticator(RelyingParty.of(document))
            // This device's key for the viewer: the step-up signs with it. The registration signs the viewer in (and
            // grants a step-up for its window), which the next lines settle.
            familyhub.app.model.SignInCoordinator.register(fake, authenticator, fake.issueDeviceLink(viewer), null, null, reason = "Create")
            if (stepUpFresh) fake.grantStepUp() else fake.expireStepUp()
            synchronized(env.verifier.reasons) { env.verifier.reasons.clear() }
            val model = AppModel(env, scope)
            model.start().join()
            val hub = model.active!!
            assertEquals(HubState.Ready, hub.state)
            FamilyApp(fake, env, model, hub, scope)
        }
    }
}
