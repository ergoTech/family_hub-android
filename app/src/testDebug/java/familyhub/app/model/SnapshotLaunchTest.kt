package familyhub.app.model

import familyhub.fakehub.FakeHub
import familyhub.fakehub.Scenario
import familyhub.hubkit.client.HubError
import familyhub.hubkit.client.HubErrorCode
import familyhub.hubkit.client.HubOrigin
import familyhub.hubkit.models.AccountRef
import familyhub.hubkit.models.MePerson
import familyhub.hubkit.models.Role
import familyhub.hubkit.models.SignedIn
import familyhub.hubkit.snapshot.SnapshotStore
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.cancel
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Assert.fail
import org.junit.Test

/**
 * The app shows the last snapshot first (stale-while-revalidate): a launch with a snapshot is ready at once, reads the
 * hub again quietly, and still obeys the hub's discovery and the session; every way out of a hub that exists on Android
 * deletes its snapshot; nothing secret is ever written. The cases of
 * `fh:ios/FamilyHubTests/Snapshot/SnapshotLaunchTests.swift` (family-hub v1.11.0) on `FakeHub`.
 *
 * Android differs where its app does: the shell reads the person and the account (no screen of its own reads yet, so
 * "every screen draws at once" is the tab bar, the person and the badges); a session the hub refuses at launch goes to
 * O7 without the one prompt to sign in again (the launch without a snapshot does the same). Not ported, because the
 * Android app has no such way out yet: `removingTheHubWipesItsSnapshot`, `removingAnotherSavedHubWipesItsSnapshotOnly`
 * (removing a hub, T2.3), `deletingTheFamilyWipesTheSnapshot` (the family's deletion), and
 * `aModuleGoneFromTheAccountLosesItsTabDocument` (no tab documents yet; the account that drops the module reaches the
 * snapshot in [readingAgainAppliesAChangeAndLeavesTheRestAlone]). `snapshotsStayInTheAppsOwnContainerOutOfBackups` is
 * `SnapshotPlaceTest`.
 */
class SnapshotLaunchTest {
    private val rig = SnapshotRig()
    private val fake = FakeHub(Scenario.Default, stepUpFresh = true)

    @After
    fun tearDown() = rig.close()

    /** The app launched again on the hubs it saved. */
    private fun relaunch(conditions: FakeHub.Conditions? = null, saved: List<SavedHub>? = null, api: CountingHub = CountingHub(fake)): Pair<AppModel, FakeEnv> {
        conditions?.let(fake::setConditions)
        val env = rig.env(fake, api, saved)
        return rig.launch(env) to env
    }

    private val alice: SavedHub get() = SavedHub(FakeHub.DEFAULT_ORIGIN, "Our Family", personId = "per_alice", personName = "Alice")

    // The launch

    @Test
    fun aLaunchWithASnapshotAndTheHubOfflineShowsTheContent() {
        val (first, firstHub) = rig.firstLaunch(fake)
        val tabs = firstHub.moduleTabs
        assertTrue("the default scenario has module tabs", !tabs.isNullOrEmpty())
        val firstTab = first.tab

        val (model, env) = relaunch(FakeHub.Conditions(offline = true))
        val hub = model.active!!
        // Ready, with the banner: no connecting screen, no offline screen.
        assertEquals(HubState.Ready, hub.state)
        assertEquals(HubConnection.Problem.DeviceOffline, hub.connection.problem)
        assertEquals(firstHub.person, hub.person)
        assertEquals(tabs, hub.moduleTabs)
        assertEquals(firstHub.badges, hub.badges)
        // The leftmost tab, at once.
        assertEquals(firstTab, model.tab)
        assertEquals(AppTab.Module(tabs!!.first().id), model.tab)
        // Nothing but discovery went out.
        assertEquals(listOf("discovery"), env.api.calls())

        // Reading again while offline keeps what is on screen.
        runBlocking { hub.refresh() }
        assertEquals(HubState.Ready, hub.state)
        assertEquals(tabs, hub.moduleTabs)
    }

    @Test
    fun withoutASnapshotTheLaunchConnectsAsBefore() {
        val (model, _) = relaunch(FakeHub.Conditions(offline = true))
        assertEquals(HubState.Problem(HubProblem.Unreachable), model.active!!.state)
    }

    // Reading again

    @Test
    fun readingAgainAppliesAChangeAndLeavesTheRestAlone() {
        rig.firstLaunch(fake)
        val before = rig.found("per_alice")!!
        assertTrue(before.account!!.modules.first { it.id == "school" }.enabled)
        runBlocking { fake.setModuleEnabled("school", enabled = false) }

        // The launch shows the snapshot until the account is read again.
        val api = CountingHub(fake).apply { holdAccount = CompletableDeferred() }
        val env = rig.env(fake, api)
        val model = AppModel(env, rig.scope)
        val started = model.start()
        val hub = model.active!!
        assertEquals(HubState.Ready, hub.state)
        assertTrue(hub.moduleTabs!!.any { it.id == "school" })

        api.holdAccount!!.complete(Unit)
        runBlocking {
            started.join()
            model.snapshotSettled()
        }
        assertFalse(hub.moduleTabs!!.any { it.id == "school" })
        // The person, the same; the tab that went is replaced by the leftmost one.
        assertEquals("Alice", hub.person?.name)
        assertEquals(model.leftmostTab, model.tab)

        // The change reaches the snapshot.
        val kept = rig.found("per_alice")!!
        assertFalse(kept.account!!.modules.first { it.id == "school" }.enabled)
        assertEquals(before.me, kept.me)
    }

    @Test
    fun aHubThatNowBlocksDiscoveryIsBlocked() {
        rig.firstLaunch(fake)
        val (model, _) = relaunch(FakeHub.Conditions(discovery = FakeHub.DiscoveryMode.NativeSessionsOff))
        assertEquals(HubState.Problem(HubProblem.Blocked), model.active!!.state)
    }

    @Test
    fun aStepUpNeverTrustsTheSnapshotsDiscovery() {
        rig.firstLaunch(fake)
        // Launched offline: the tabs show the snapshot, discovery not read again yet.
        val (model, env) = relaunch(FakeHub.Conditions(offline = true))
        val hub = model.active!!
        assertEquals(HubState.Ready, hub.state)

        // The hub is back, and no longer lets apps in; a write that needs a step-up reads discovery first.
        fake.setConditions(FakeHub.Conditions(discovery = FakeHub.DiscoveryMode.NativeSessionsOff))
        fake.expireStepUp()
        try {
            runBlocking { hub.call(stepUp = "switch off School") { it.setModuleEnabled("school", enabled = false) } }
            fail("the write should have been dropped")
        } catch (_: ActionDroppedException) {
        }
        assertEquals(HubState.Problem(HubProblem.Blocked), hub.state)
        assertEquals(0, env.api.count("setModuleEnabled"))
        assertTrue(env.inner.verifier.reasons.isEmpty())
    }

    @Test
    fun anExpiredSessionGoesToSignInAndTheSnapshotGoes() {
        rig.firstLaunch(fake)
        // The device still holds a session, and the hub refuses it.
        val api = CountingHub(fake).apply { meFailure = HubError(HubErrorCode.NoSession, 401, "no session") }
        val (model, _) = relaunch(api = api)
        val hub = model.active!!
        assertEquals(HubState.SignedOut(expired = true), hub.state)
        assertNull(hub.snapshot)
        assertTrue(rig.store.files().isEmpty())
    }

    @Test
    fun noSessionOnTheDeviceGoesToSignIn() {
        rig.firstLaunch(fake)
        // The record stays; only the session is gone.
        fake.forgetSession()
        val (model, _) = relaunch(saved = listOf(alice))
        val hub = model.active!!
        assertEquals(HubState.SignedOut(expired = false), hub.state)
        assertNull(hub.person)
    }

    // Wiping

    @Test
    fun signingOutWipesTheSnapshot() {
        val (model, hub) = rig.firstLaunch(fake)
        runBlocking {
            model.signOut(model.env.savedHubs().single())
            model.snapshotSettled()
        }
        assertNull(hub.snapshot)
        assertTrue(rig.store.files().isEmpty())
        // A read that lands after signing out writes nothing.
        hub.keep { it.withDocument(null) }
        runBlocking { model.snapshotSettled() }
        assertTrue(rig.store.files().isEmpty())
    }

    @Test
    fun aSignOutCutShortWithTheAppStillWipesAndForgets() {
        val (model, _) = rig.firstLaunch(fake)
        val env = model.env as FakeEnv
        val saved = env.savedHubs().single()
        assertFalse(rig.store.files().isEmpty())
        env.api.holdDiscovery = CompletableDeferred()
        val signingOut = rig.scope.launch { model.signOut(saved) }

        // The app's scope ends while the logout waits for the hub (the person left, the view model is cleared).
        rig.scope.cancel()
        runBlocking { signingOut.join() }

        assertTrue(rig.store.files().isEmpty())
        assertFalse(runBlocking { env.hasSession(saved) })
    }

    @Test
    fun anotherPersonSigningInWipesTheFormerOnesSnapshot() {
        val (model, _) = rig.firstLaunch(fake)
        val bob = SignedIn(MePerson("per_bob", "Bob", Role.Member, superadmin = false), AccountRef("acc_rivera", "Rivera"))
        runBlocking {
            model.remember(rig.origin, bob)
            model.snapshotSettled()
        }
        assertEquals(SnapshotStore.Read.None, rig.store.read(rig.origin, "per_alice"))
    }

    // A damaged snapshot

    @Test
    fun aDamagedSnapshotIsIgnored() {
        rig.firstLaunch(fake)
        val file = rig.store.file(rig.origin, "per_alice")
        file.writeText("{\"schema\":1,\"snapshot\":{\"origin\":\"https://hub.example.org\"")

        // Offline: without a usable snapshot the launch is the usual offline screen, not the tabs.
        val (offline, _) = relaunch(FakeHub.Conditions(offline = true))
        assertEquals(HubState.Problem(HubProblem.Unreachable), offline.active!!.state)
        assertFalse(file.exists())

        // Online again: the usual connect, and a fresh snapshot.
        val (online, _) = relaunch(FakeHub.Conditions())
        assertEquals(HubState.Ready, online.active!!.state)
        assertEquals("per_alice", rig.found("per_alice")?.me?.person?.id)
    }

    // Nothing secret

    @Test
    fun nothingSecretLandsOnDisk() {
        // Secrets the hub knows of: an invite's, a device link's and a recovery link's tokens.
        val secrets = listOf(
            fake.issueMemberInvite("acc_family", "Carlos"),
            fake.issueDeviceLink("per_alice"),
            fake.issueRecoveryLink("per_bob", "per_alice"),
        )
        rig.firstLaunch(fake)
        val text = rig.plaintext("per_alice")
        assertTrue(text.contains("per_alice"))
        for (secret in secrets) assertFalse("a token is in the snapshot", text.contains(secret))
        assertFalse(text.contains("recovery_notice"))
        assertFalse(text.contains("\"token\""))
    }

    @Test
    fun theSnapshotHoldsWhatTheShellRead() {
        val (_, hub) = rig.firstLaunch(fake)
        val kept = rig.found("per_alice")!!
        assertEquals(HubOrigin.parse(FakeHub.DEFAULT_ORIGIN), kept.origin)
        assertNotNull(kept.document)
        assertEquals(hub.snapshot?.me?.person, kept.me?.person)
        assertEquals(hub.snapshot?.account?.modules?.map { it.id }, kept.account?.modules?.map { it.id })
    }
}
