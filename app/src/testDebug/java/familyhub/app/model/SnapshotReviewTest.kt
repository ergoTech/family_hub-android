package familyhub.app.model

import familyhub.fakehub.FakeHub
import familyhub.fakehub.Scenario
import familyhub.hubkit.client.HubError
import familyhub.hubkit.client.HubErrorCode
import familyhub.hubkit.client.HubOrigin
import familyhub.hubkit.snapshot.HubSnapshot
import familyhub.hubkit.snapshot.SnapshotStore
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.async
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Assert.fail
import org.junit.Assume.assumeTrue
import org.junit.Test
import java.nio.file.Files
import java.nio.file.attribute.PosixFilePermissions
import java.time.Instant
import kotlin.coroutines.EmptyCoroutineContext

/**
 * The SR3 review's findings in the app: no session traffic before discovery's verdict (M1), ceremonies on a fresh
 * document only (L1), retired hubs write nothing (L2), leftovers deleted (L3), expiry (L5), and a file that can't be
 * read never overwritten (H3). The cases of `fh:ios/FamilyHubTests/Snapshot/SnapshotReviewTests.swift` (family-hub
 * v1.11.0) on `FakeHub`.
 *
 * `addingAPasskeyNeverUsesTheSnapshotsDiscovery` is not ported: the Android app cannot add a passkey yet; the step-up's
 * case is `SnapshotLaunchTest.aStepUpNeverTrustsTheSnapshotsDiscovery`.
 */
class SnapshotReviewTest {
    private val rig = SnapshotRig()
    private val fake = FakeHub(Scenario.Default, stepUpFresh = true)

    @After
    fun tearDown() = rig.close()

    private fun relaunch(conditions: FakeHub.Conditions? = null, api: CountingHub = CountingHub(fake)): Pair<AppModel, FakeEnv> {
        conditions?.let(fake::setConditions)
        val env = rig.env(fake, api)
        return rig.launch(env) to env
    }

    // M1

    @Test
    fun noSessionTrafficReachesAHubWhoseDiscoveryNowRefusesTheApp() {
        rig.firstLaunch(fake)
        val (model, env) = relaunch(FakeHub.Conditions(discovery = FakeHub.DiscoveryMode.NativeSessionsOff))
        val hub = model.active!!
        assertEquals(HubState.Problem(HubProblem.Blocked), hub.state)
        // The shell still reads, and a screen still calls: nothing goes out.
        runBlocking { hub.refresh() }
        try {
            runBlocking { hub.call { it.account() } }
            fail("the call should have been dropped")
        } catch (_: ActionDroppedException) {
        }
        assertEquals(0, env.api.count("me"))
        assertEquals(0, env.api.count("account"))
    }

    /** Android: the order itself, while discovery has not answered yet. */
    @Test
    fun noCallLeavesBeforeDiscoverysVerdict() {
        rig.firstLaunch(fake)
        val api = CountingHub(fake).apply { holdDiscovery = CompletableDeferred() }
        val model = AppModel(rig.env(fake, api), rig.scope)
        val started = model.start()
        val hub = model.active!!
        // Ready from the snapshot; a screen's call waits.
        assertEquals(HubState.Ready, hub.state)
        val call = rig.scope.async { runCatching { hub.call { it.account() } } }
        assertEquals(listOf("discovery"), api.calls())

        api.holdDiscovery!!.complete(Unit)
        runBlocking {
            started.join()
            assertTrue(call.await().isSuccess)
        }
        assertEquals("discovery", api.calls().first())
        assertEquals(1, api.count("discovery"))
        assertTrue(api.count("me") >= 1 && api.count("account") >= 1)
    }

    @Test
    fun offlineTheCallsWaitForDiscoveryAndSendNothing() {
        rig.firstLaunch(fake)
        val (model, env) = relaunch(FakeHub.Conditions(offline = true))
        val hub = model.active!!
        assertEquals(HubState.Ready, hub.state)
        try {
            runBlocking { hub.call { it.account() } }
            fail("the call should have failed")
        } catch (e: HubError) {
            assertTrue(e.isConnectivity)
        }
        // The snapshot stays on screen.
        assertEquals(HubState.Ready, hub.state)
        assertNotNull(hub.moduleTabs)
        assertEquals(0, env.api.count("account"))

        // The hub is back: the first call reads discovery, then goes (and the shell reads again, the hub answering).
        fake.setConditions(FakeHub.Conditions())
        val before = env.api.calls().size
        runBlocking { hub.call { it.account() } }
        val after = env.api.calls().drop(before)
        // One discovery and one person for the verdict; the account is the call's and the shell's.
        assertEquals(listOf("discovery", "me", "account", "account"), after)
    }

    /**
     * A screen's call that verifies the hub while nothing was wrong brings no recovery: the shell's next read asks for
     * the person itself, not for the one the call's verdict read earlier.
     */
    @Test
    fun theShellsNextReadAsksForThePersonAgain() {
        rig.firstLaunch(fake)
        // The launch's read again fails, though the hub answers: the snapshot stays, with no banner.
        val api = CountingHub(fake).apply { meFailure = HubError(HubErrorCode.Internal, 500, "internal") }
        val (model, _) = relaunch(api = api)
        val hub = model.active!!
        assertEquals(HubState.Ready, hub.state)
        assertNull(hub.connection.problem)

        api.meFailure = null
        runBlocking { hub.call { it.account() } }
        val before = api.calls().size
        runBlocking { hub.refresh() }

        assertEquals(listOf("me", "account"), api.calls().drop(before))
    }

    // L1

    @Test
    fun theSignInScreenOfAHubLaunchedFromTheSnapshotReadsDiscovery() {
        rig.firstLaunch(fake)
        val (model, env) = relaunch(FakeHub.Conditions(offline = true))
        val hub = model.active!!
        runBlocking { model.signOut(hub.saved) }
        assertEquals(HubState.SignedOut(expired = false), hub.state)

        val flow = model.signInFlow(hub)
        assertEquals(SignInFlow.Phase.Checking, flow.phase)
        fake.setConditions(FakeHub.Conditions())
        val before = env.api.count("discovery")
        flow.start()
        assertEquals(SignInFlow.Phase.Ready, flow.phase)
        assertEquals(before + 1, env.api.count("discovery"))
    }

    // L2

    @Test
    fun aHubSwitchedAwayFromWritesNothing() {
        val second = FakeHub(Scenario.Member, origin = "https://second.example.org")
        val env = FakeAppEnvironment(
            hubs = listOf(fake, second),
            language = { "en" },
            snapshots = rig.store,
            snapshotContext = EmptyCoroutineContext,
        )
        val model = rig.launch(env)
        val old = model.active!!
        assertEquals(FakeHub.DEFAULT_ORIGIN, old.saved.origin)

        model.openAppLink("familyhub://open?hub=https://second.example.org")
        runBlocking { model.snapshotSettled() }
        assertTrue(old.retired)
        assertEquals("https://second.example.org", model.active!!.saved.origin)
        rig.store.deleteAll(rig.origin)

        // A late answer of the old instance: dropped, and nothing reaches the disk.
        try {
            runBlocking { old.call { it.account() } }
            fail("the old hub's call should have been dropped")
        } catch (_: ActionDroppedException) {
        }
        old.keep { it.withDocument(null) }
        runBlocking { model.snapshotSettled() }
        assertEquals(SnapshotStore.Read.None, rig.store.read(rig.origin, "per_alice"))
    }

    @Test
    fun anAnswerThatLandsAfterSigningOutIsDropped() {
        val api = CountingHub(fake)
        val model = rig.launch(rig.env(fake, api))
        val hub = model.active!!
        // A read already at the hub when the person signs out (its answer comes back afterwards).
        api.holdAccount = CompletableDeferred()
        var dropped = false
        val late = rig.scope.launch {
            try {
                hub.call { it.account() }
            } catch (_: ActionDroppedException) {
                dropped = true
            }
        }
        runBlocking { hub.wipeSnapshot() } // as signing out does
        api.holdAccount!!.complete(Unit)
        runBlocking { late.join() }
        assertTrue(dropped)
    }

    // L3

    @Test
    fun aLaunchWithNoSessionDeletesTheSnapshot() {
        val (first, _) = rig.firstLaunch(fake)
        val saved = first.env.savedHubs()
        fake.forgetSession()
        val model = rig.launch(FakeEnv(rig.env(fake).inner, CountingHub(fake), saved))
        assertEquals(HubState.SignedOut(expired = false), model.active!!.state)
        assertTrue(rig.store.files().isEmpty())
    }

    @Test
    fun theStartSweepsFilesOfNoSavedHub() {
        rig.firstLaunch(fake)
        // A hub removed long ago.
        val other = HubOrigin.parse("https://family.example.com")!!
        rig.store.write(HubSnapshot(other, "per_dana"))
        relaunch()
        assertEquals(SnapshotStore.Read.None, rig.store.read(other, "per_dana"))
        assertEquals(1, rig.store.files().size)
    }

    // L5

    @Test
    fun anExpiredSnapshotIsNeitherShownNorKept() {
        rig.firstLaunch(fake)
        val stored = rig.found("per_alice")!!
        val account = stored.account!!
        val ended = account.copy(members = account.members.map { if (it.you) it.copy(accessUntil = Instant.now().minusSeconds(60)) else it })
        rig.store.write(stored.withAccount(ended))

        val (model, _) = relaunch(FakeHub.Conditions(offline = true))
        assertEquals(HubState.Problem(HubProblem.Unreachable), model.active!!.state)
        assertTrue(rig.store.files().isEmpty())
    }

    /** Android: the session's own end, as the session store says it. */
    @Test
    fun aSnapshotPastTheSessionsEndIsNeitherShownNorKept() {
        rig.firstLaunch(fake)
        fake.setConditions(FakeHub.Conditions(offline = true))
        val base = rig.env(fake)
        val env = object : AppEnvironment by base {
            override suspend fun localSession(hub: SavedHub): LocalSession = LocalSession(Instant.now().minusSeconds(1))
        }
        val model = rig.launch(env)
        assertEquals(HubState.Problem(HubProblem.Unreachable), model.active!!.state)
        assertTrue(rig.store.files().isEmpty())
    }

    // H3

    @Test
    fun aFileThatCannotBeReadIsNeverOverwritten() {
        rig.firstLaunch(fake)
        val file = rig.store.file(rig.origin, "per_alice")
        val before = file.readBytes()
        // As a locked device: the file is there and can't be read.
        val path = file.toPath()
        Files.setPosixFilePermissions(path, emptySet())
        try {
            assumeTrue("the test runs as a user who honours permissions", !file.canRead())
            runBlocking { fake.setModuleEnabled("school", enabled = false) }
            val (model, _) = relaunch()
            val hub = model.active!!
            assertEquals(HubState.Ready, hub.state)
            assertNull(hub.snapshot)
            runBlocking {
                hub.refresh()
                model.snapshotSettled()
            }
            Files.setPosixFilePermissions(path, PosixFilePermissions.fromString("rw-------"))
            assertTrue(before.contentEquals(file.readBytes()))

            // Readable again: the snapshot goes on from the file, and takes what the tabs show.
            runBlocking {
                hub.resumeSnapshot()
                model.snapshotSettled()
            }
            assertNotNull(hub.snapshot?.account)
            assertFalse(rig.found("per_alice")!!.account!!.modules.first { it.id == "school" }.enabled)
        } finally {
            Files.setPosixFilePermissions(path, PosixFilePermissions.fromString("rw-------"))
        }
    }
}
