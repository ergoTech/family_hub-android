package familyhub.app.model

import android.os.Looper
import familyhub.app.R
import familyhub.fakehub.FakeHub
import familyhub.fakehub.Scenario
import familyhub.hubkit.auth.PasskeyError
import familyhub.hubkit.auth.RelyingParty
import familyhub.hubkit.client.HubApi
import familyhub.hubkit.client.HubError
import familyhub.hubkit.client.HubErrorCode
import familyhub.hubkit.client.HubOrigin
import familyhub.hubkit.discovery.DiscoveryFetch
import familyhub.hubkit.snapshot.SnapshotStore
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.Deferred
import kotlinx.coroutines.MainScope
import kotlinx.coroutines.async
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
import kotlin.coroutines.EmptyCoroutineContext

/**
 * Several saved hubs: switching, removing, and the late answers of a hub that is no longer the active one
 * (`switchingAndRemovingHubs` of `fh:ios/FamilyHubTests/LinkRoutingTests.swift`, family-hub v1.11.0, and Android's own
 * cases) on two `FakeHub`s: Alice's, whose leftmost tab is a module's, and Bob's demo hub.
 */
@RunWith(RobolectricTestRunner::class)
class HubSwitchTest {
    private val rig = SnapshotRig()
    private val scope = MainScope()
    private val first = FakeHub(Scenario.Default, stepUpFresh = true)
    private val second = FakeHub(Scenario.Member, origin = SECOND)
    private val firstApi = CountingHub(first)
    private val secondApi = CountingHub(second)

    /** Set: the first hub's sign-out waits for it. */
    private var holdLogout: CompletableDeferred<Unit>? = null

    private val env = FakeAppEnvironment(
        hubs = listOf(first, second),
        language = { "en" },
        snapshots = rig.store,
        snapshotContext = EmptyCoroutineContext,
        client = { if (it === first) FirstHub() else secondApi },
    )

    private inner class FirstHub : HubApi by firstApi {
        override suspend fun logout() {
            holdLogout?.await()
            firstApi.logout()
        }
    }

    @After
    fun tearDown() {
        scope.cancel()
        rig.close()
    }

    private fun idle() = shadowOf(Looper.getMainLooper()).idle()

    private fun started(): AppModel = AppModel(env, scope).also {
        it.start()
        idle()
        assertEquals(HubState.Ready, it.active?.state)
    }

    private val AppModel.origins: List<String> get() = hubs.map { it.origin }

    private fun AppModel.saved(origin: String): SavedHub = hubs.first { it.origin == origin }

    private fun snapshotOf(origin: String, person: String): SnapshotStore.Read = rig.store.read(HubOrigin.parse(origin)!!, person)

    /** The call was dropped: its caller never sees the answer, nor the hub's refusal. */
    private fun assertDropped(call: Deferred<Result<*>>) {
        assertTrue("the call still waits", call.isCompleted)
        val outcome = runBlocking { call.await() }
        assertTrue("$outcome", outcome.exceptionOrNull() is ActionDroppedException)
    }

    // Switching

    @Test
    fun switchingOpensTheOtherHubAndTheNextLaunchStartsThere() {
        val model = started()
        assertEquals(listOf(FIRST, SECOND), model.origins)
        val old = model.active!!

        model.activate(model.saved(SECOND))
        idle()

        assertEquals(SECOND, model.active?.saved?.origin)
        assertEquals(HubState.Ready, model.active?.state)
        assertEquals("Bob", model.active?.person?.name)
        assertTrue(old.retired)
        assertEquals("the most recently used first", listOf(SECOND, FIRST), model.origins)
        assertEquals(SECOND, AppModel(env, scope).active?.saved?.origin)
    }

    @Test
    fun switchingOpensTheLeftmostTab() {
        val model = started()
        val leftmost = AppTab.Module("school")
        assertEquals(leftmost, model.tab)
        model.tab = AppTab.Family

        model.activate(model.saved(SECOND))
        idle()
        assertEquals(model.leftmostTab, model.tab)
        model.tab = AppTab.Family

        model.activate(model.saved(FIRST))
        idle()
        assertEquals(leftmost, model.tab)
    }

    @Test
    fun switchingToTheActiveHubChangesNothing() {
        val model = started()
        val hub = model.active
        model.tab = AppTab.Family

        model.activate(model.saved(FIRST))
        idle()

        assertTrue(hub === model.active)
        assertEquals(AppTab.Family, model.tab)
    }

    // The late answers of the hub switched away from

    @Test
    fun aLateAnswerOfTheOldHubIsDropped() {
        val model = started()
        val old = model.active!!
        val hold = CompletableDeferred<Unit>()
        firstApi.holdAccount = hold
        val call = scope.async { runCatching { old.call { it.account() } } }
        // The shell's own read is on its way too.
        val refresh = scope.async { old.refresh() }
        idle()

        model.activate(model.saved(SECOND))
        idle()
        val tabs = model.active!!.moduleTabs
        val tab = model.tab
        rig.store.deleteAll(HubOrigin.parse(FIRST)!!)

        hold.complete(Unit)
        idle()

        assertTrue(refresh.isCompleted)
        assertDropped(call)
        assertEquals("Bob", model.active?.person?.name)
        assertEquals(tabs, model.active?.moduleTabs)
        assertEquals(tab, model.tab)
        assertEquals("nothing of it reaches the disk", SnapshotStore.Read.None, snapshotOf(FIRST, "per_alice"))
    }

    /** The old hub's answer comes while the new one still connects: the leftmost tab waits for the new hub's own. */
    @Test
    fun aLateAnswerOfTheOldHubDoesNotSpendTheLeftmostTabRule() {
        val model = started()
        val old = model.active!!
        val hold = CompletableDeferred<Unit>()
        firstApi.holdAccount = hold
        scope.async { old.refresh() }
        secondApi.holdDiscovery = CompletableDeferred()
        idle()

        model.activate(model.saved(SECOND))
        idle()
        hold.complete(Unit)
        idle()
        assertEquals(HubState.Connecting, model.active?.state)
        secondApi.holdDiscovery!!.complete(Unit)
        idle()

        assertEquals(HubState.Ready, model.active?.state)
        assertEquals(AppTab.Module("school"), model.tab)
    }

    @Test
    fun aLateConnectOfTheOldHubDoesNotTouchTheNewOne() {
        rig.store.deleteAll(HubOrigin.parse(FIRST)!!)
        val hold = CompletableDeferred<Unit>()
        firstApi.holdDiscovery = hold
        val model = AppModel(env, scope)
        model.start()
        idle()
        val old = model.active!!
        assertEquals(HubState.Connecting, old.state)

        model.activate(model.saved(SECOND))
        idle()
        // Back again: another instance of the first hub is ready, and its snapshot is on disk.
        firstApi.holdDiscovery = null
        model.activate(model.saved(FIRST))
        idle()
        assertEquals(HubState.Ready, model.active?.state)
        assertTrue(snapshotOf(FIRST, "per_alice") is SnapshotStore.Read.Found)

        // The old instance's answer comes last, and says nobody is signed in.
        firstApi.meFailure = HubError(HubErrorCode.NoSession, 401, "no session")
        hold.complete(Unit)
        idle()

        assertEquals(HubState.Connecting, old.state)
        assertEquals(HubState.Ready, model.active?.state)
        assertTrue("its snapshot stays", snapshotOf(FIRST, "per_alice") is SnapshotStore.Read.Found)
    }

    /** Signing out of a hub ends the calls on their way with `401`: no prompt for it over the next hub's screens. */
    @Test
    fun aLateRefusalOfTheOldHubAsksThePersonNothing() {
        registerAKey()
        val model = started()
        val old = model.active!!
        val hold = CompletableDeferred<Unit>()
        firstApi.holdAccount = hold
        val call = scope.async { runCatching { old.call { it.account() } } }
        idle()

        model.activate(model.saved(SECOND))
        idle()
        first.endSession()
        hold.complete(Unit)
        idle()

        assertDropped(call)
        assertEquals(emptyList<String>(), env.verifier.reasons)
    }

    /** The sign-in again of the old hub fails after the switch: a newer session there is not its to end. */
    @Test
    fun aLateSignInOfTheOldHubEndsNoSession() {
        registerAKey()
        val model = started()
        val old = model.active!!
        first.endSession()
        val hold = CompletableDeferred<Unit>()
        env.verifier.hold = hold
        val call = scope.async { runCatching { old.call { it.account() } } }
        idle()
        assertEquals("the prompt is open", 1, env.verifier.reasons.size)

        model.activate(model.saved(SECOND))
        first.signInAs("per_alice")
        env.verifier.failure = PasskeyError.CANCELLED
        hold.complete(Unit)
        idle()

        assertDropped(call)
        assertEquals("per_alice", first.viewerId())
    }

    // Removing

    @Test
    fun removingTheActiveHubSwitchesToTheNextAndTheLastOneLeavesTheOnboarding() {
        val model = started()
        val alice = rig.found("per_alice")
        assertNotNull(alice)

        model.remove(model.saved(FIRST))
        idle()

        assertEquals(SECOND, model.active?.saved?.origin)
        assertEquals(HubState.Ready, model.active?.state)
        assertEquals(listOf(SECOND), model.origins)
        assertEquals(listOf(SECOND), env.savedHubs().map { it.origin })
        assertNull("signed out there", first.viewerId())
        assertEquals(SnapshotStore.Read.None, snapshotOf(FIRST, "per_alice"))
        assertTrue("the other hub's stays", snapshotOf(SECOND, "per_bob") is SnapshotStore.Read.Found)

        model.remove(model.saved(SECOND))
        idle()

        assertTrue(model.hubs.isEmpty())
        assertNull(model.active)
        assertTrue(model.onboarding === model.rootOnboarding)
        assertNull(second.viewerId())
        assertTrue(rig.store.files().isEmpty())
        assertNull("both hubs ended the session: nothing to say", model.dialog)
    }

    @Test
    fun aHubThatDidNotEndTheSessionIsRemovedAndSaysSo() {
        val model = started()
        first.setConditions(FakeHub.Conditions(offline = true))

        model.remove(model.saved(FIRST))
        idle()

        assertEquals(listOf(SECOND), env.savedHubs().map { it.origin })
        assertEquals(SnapshotStore.Read.None, snapshotOf(FIRST, "per_alice"))
        assertFailedSignOut(model)
    }

    /** A hub with no session here has none to end: removing it says nothing, even when it does not answer. */
    @Test
    fun aHubWithoutASessionIsRemovedQuietly() {
        val model = started()
        second.forgetSession()
        second.setConditions(FakeHub.Conditions(offline = true))

        model.remove(model.saved(SECOND))
        idle()

        assertEquals(listOf(FIRST), env.savedHubs().map { it.origin })
        assertNull(model.dialog)
    }

    @Test
    fun removingAnotherHubLeavesTheActiveOneAlone() {
        val model = started()
        model.activate(model.saved(SECOND))
        idle()
        val hub = model.active
        model.tab = AppTab.Family

        model.remove(model.saved(FIRST))
        idle()

        assertTrue(hub === model.active)
        assertEquals(AppTab.Family, model.tab)
        assertEquals(listOf(SECOND), model.origins)
        assertNull(first.viewerId())
        assertEquals(SnapshotStore.Read.None, snapshotOf(FIRST, "per_alice"))
    }

    @Test
    fun aHubThatDoesNotAnswerLeavesTheScreenAtOnceAndTheDeviceSoon() {
        val model = started()
        holdLogout = CompletableDeferred()

        val removal = model.remove(model.saved(FIRST))
        idle()

        // Gone from the screen; its record waits for the session to be forgotten.
        assertEquals(SECOND, model.active?.saved?.origin)
        assertEquals(listOf(SECOND), model.origins)
        assertTrue(removal.isActive)
        assertEquals(2, env.savedHubs().size)
        assertNotNull(first.viewerId())

        shadowOf(Looper.getMainLooper()).idleFor(Duration.ofSeconds(11))

        assertFalse(removal.isActive)
        assertNull(first.viewerId())
        assertEquals(listOf(SECOND), env.savedHubs().map { it.origin })
        assertEquals(SnapshotStore.Read.None, snapshotOf(FIRST, "per_alice"))
        assertFailedSignOut(model)
    }

    private fun assertFailedSignOut(model: AppModel) {
        val alert = model.dialog as AppDialog.Alert
        assertEquals(R.string.android_hub_remove_failed_title, alert.title)
        assertEquals(R.string.android_hub_remove_failed_text, alert.message)
    }

    @Test
    fun signingInAgainWaitsForTheRemoval() {
        registerAKey()
        val model = started()
        val hold = CompletableDeferred<Unit>()
        holdLogout = hold
        model.remove(model.saved(FIRST))
        idle()

        model.addHub()
        val flow = model.signInFlow(HubOrigin.parse(FIRST)!!)
        idle()
        flow.signIn("Sign in")
        idle()
        assertEquals("no prompt yet", emptyList<String>(), env.verifier.reasons)

        hold.complete(Unit)
        idle()

        assertEquals(FIRST, model.active?.saved?.origin)
        assertEquals(HubState.Ready, model.active?.state)
        assertEquals(listOf(FIRST, SECOND), model.origins)
        assertEquals("the new session stays", "per_alice", first.viewerId())
    }

    // «Another hub»

    @Test
    fun aHubWithoutASessionOffersTheOthers() {
        val model = started()
        first.forgetSession()
        assertFalse(runBlocking { model.hasSession(model.saved(FIRST)) })

        model.chooseOtherHub()
        idle()
        val choice = model.dialog as AppDialog.Choice
        assertEquals(listOf("${model.saved(SECOND).name} · demo.example.net"), choice.options)
        choice.choose(0)
        idle()

        assertEquals(SECOND, model.active?.saved?.origin)
        assertNull(model.dialog)
    }

    /** This device holds Alice's key for the first hub, and she is signed in there. */
    private fun registerAKey() = runBlocking {
        val document = (first.discovery() as DiscoveryFetch.Document).document
        val authenticator = env.authenticator(RelyingParty.of(document))
        SignInCoordinator.register(first, authenticator, first.issueDeviceLink("per_alice"), null, null, reason = "Create")
        env.verifier.reasons.clear()
    }

    private companion object {
        const val FIRST = FakeHub.DEFAULT_ORIGIN
        const val SECOND = "https://demo.example.net"
    }
}
