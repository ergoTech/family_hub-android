package familyhub.app

import android.content.Intent
import android.os.Looper
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.lifecycle.SavedStateHandle
import familyhub.app.model.AppModel
import familyhub.app.model.FakeAppEnvironment
import familyhub.app.model.HubConnection
import familyhub.app.model.HubState
import familyhub.app.theme.FamilyHubTheme
import familyhub.app.ui.AppRoot
import familyhub.fakehub.FakeHub
import familyhub.hubkit.snapshot.HmacSnapshotNames
import familyhub.hubkit.snapshot.SnapshotStore
import familyhub.hubkit.testing.SoftwareSessionCipher
import org.junit.Assert.assertEquals
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows.shadowOf
import org.robolectric.shadows.ShadowLog
import java.nio.file.Files
import java.time.Duration

/**
 * What a launch asks the hub for, as the debug build logs it (`FakeHubCalls`), with the tabs on screen: one discovery
 * per attempt (the launch, each tick of the retry schedule, a retry by hand), and one `GET /api/me` and one
 * `GET /api/account` per verdict of it that lets the app in.
 */
@RunWith(RobolectricTestRunner::class)
class LaunchCallsTest {
    @get:Rule
    val compose = createComposeRule()

    /** The fake device's snapshots: a software key in place of the Keystore's, which Robolectric has not got. */
    private val store = SnapshotStore(
        Files.createTempDirectory("launch-calls-").toFile(),
        SoftwareSessionCipher(),
        HmacSnapshotNames(HmacSnapshotNames.makeSalt()),
    )

    @Test
    fun aLaunchWithoutASnapshotReadsEachThingOnce() {
        val model = launch(snapshots = null)

        assertEquals(HubState.Ready, model.active?.state)
        assertEquals(LAUNCH, calls())
    }

    @Test
    fun aLaunchFromTheSnapshotReadsEachThingOnce() {
        keepASnapshot()

        val model = launch()

        assertEquals(HubState.Ready, model.active?.state)
        assertEquals(LAUNCH, calls())
    }

    /** The shell is on screen before discovery answers: its first read is the launch's, not another. */
    @Test
    fun aSlowHubIsAskedOnceToo() {
        keepASnapshot()

        launch(DebugLaunch.EXTRA_LATENCY to "0.5")
        assertEquals(listOf("discovery"), calls())
        passTime(5)

        assertEquals(LAUNCH, calls())
    }

    @Test
    fun anUnreachableHubIsAskedOncePerAttemptOfTheSchedule() {
        keepASnapshot()

        val model = launch(DebugLaunch.EXTRA_STATE to "unreachable")

        assertEquals(HubState.Ready, model.active?.state)
        assertEquals(HubConnection.Problem.HubUnreachable, model.active?.connection?.problem)
        assertEquals("the launch", 1, calls().size)
        // 2, 5 and 10 s, then every 30 s; the superadmin's read of the badges (60 s) adds none.
        listOf(2L, 5L, 10L, 30L, 30L, 30L).forEachIndexed { retry, seconds ->
            passTime(seconds - 1)
            assertEquals("before retry $retry", retry + 1, calls().size)
            passTime(1)
            assertEquals("retry $retry", retry + 2, calls().size)
        }
        assertEquals("no session traffic", setOf("discovery"), calls().toSet())
    }

    @Test
    fun theAttemptThatFindsTheHubBackReadsEachThingOnce() {
        keepASnapshot()
        val launch = debugLaunch(DebugLaunch.EXTRA_STATE to "unreachable")
        val model = show(launch)
        assertEquals(listOf("discovery"), calls())

        (launch.env as FakeAppEnvironment).hubs.single().setConditions(FakeHub.Conditions())
        ShadowLog.clear()
        passTime(2)

        assertEquals(null, model.active?.connection?.problem)
        assertEquals(LAUNCH, calls())
    }

    /** Only the launch stands in for the shell's read: a return to the shell reads the person and the account again. */
    @Test
    fun aReturnToTheShellReadsAgain() {
        val model = launch(snapshots = null)
        ShadowLog.clear()

        compose.runOnUiThread {
            model.shellStopped()
            model.appStopped()
            model.appStarted()
            model.shellStarted(model.active!!)
        }
        compose.waitForIdle()

        assertEquals(listOf("me", "account"), calls())
    }

    /** What the launch read is old once the app was away: the shell that appears after it reads for itself. */
    @Test
    fun aShellThatAppearsOnlyAfterAReturnReadsForItself() {
        val model = start(debugLaunch(snapshots = null))
        compose.runOnUiThread { model.appStopped() }
        ShadowLog.clear()

        compose.runOnUiThread { model.appStarted() }
        draw(model)

        assertEquals(listOf("me", "account"), calls())
    }

    /** A first launch on the same device, which leaves the snapshot of the hub; its calls are not counted. */
    private fun keepASnapshot() {
        val vm = AppViewModel(debugLaunch(), SavedStateHandle())
        compose.waitUntil(WAIT_MS) {
            shadowOf(Looper.getMainLooper()).idle()
            store.files().isNotEmpty()
        }
        vm.model.active?.retire()
        ShadowLog.clear()
    }

    private fun launch(vararg extras: Pair<String, String>, snapshots: SnapshotStore? = store): AppModel =
        show(debugLaunch(*extras, snapshots = snapshots))

    private fun debugLaunch(vararg extras: Pair<String, String>, snapshots: SnapshotStore? = store): AppLaunch {
        val intent = Intent().putExtra(DebugLaunch.EXTRA_HUB, "default")
        extras.forEach { (key, value) -> intent.putExtra(key, value) }
        return DebugLaunch.from(intent, snapshots = snapshots)!!
    }

    /** The app as `MainActivity` shows it, until the tabs are drawn and the launch's calls are sent. */
    private fun show(launch: AppLaunch): AppModel = start(launch).also(::draw)

    /** The launch, answered before the first frame, as by a hub that refuses the connection. */
    private fun start(launch: AppLaunch): AppModel {
        val model = AppViewModel(launch, SavedStateHandle()).model
        compose.waitUntil(WAIT_MS) {
            shadowOf(Looper.getMainLooper()).idle()
            calls().isNotEmpty() && model.active?.state == HubState.Ready
        }
        return model
    }

    private fun draw(model: AppModel) {
        compose.setContent { FamilyHubTheme(darkTheme = false) { AppRoot(model) } }
        compose.waitForIdle()
    }

    private fun passTime(seconds: Long) {
        shadowOf(Looper.getMainLooper()).idleFor(Duration.ofSeconds(seconds))
        compose.waitForIdle()
    }

    /** The calls the debug launch logged, in order. */
    private fun calls(): List<String> = ShadowLog.getLogsForTag("FakeHubCalls").map { it.msg }

    private companion object {
        /** A launch on a hub that answers. */
        val LAUNCH = listOf("discovery", "me", "account")

        const val WAIT_MS = 10_000L
    }
}
