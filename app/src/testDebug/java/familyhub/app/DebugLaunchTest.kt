package familyhub.app

import android.content.Intent
import familyhub.app.model.AppTab
import familyhub.app.model.Connection
import familyhub.app.model.FakeAppEnvironment
import familyhub.app.model.assertNotAnswering
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner

/** The debug launch's extras (`adb shell am start … --es fakeHub default`). */
@RunWith(RobolectricTestRunner::class)
class DebugLaunchTest {
    private fun launch(vararg extras: Pair<String, String>): AppLaunch? =
        DebugLaunch.from(Intent().apply { extras.forEach { (key, value) -> putExtra(key, value) } })

    private fun env(launch: AppLaunch?) = launch!!.env as FakeAppEnvironment

    private fun connect(env: FakeAppEnvironment): Connection =
        runBlocking { env.connector.connect(env.savedHubs().single()) }

    @Test
    fun withoutFakeHubTheAppRunsAsUsual() {
        assertNull(launch())
        assertNull(launch(DebugLaunch.EXTRA_STATE to "offline", DebugLaunch.EXTRA_SCREEN to "admin"))
    }

    @Test
    fun aSignedInScenarioIsASavedHub() {
        val env = env(launch(DebugLaunch.EXTRA_HUB to "default"))

        assertEquals(1, env.savedHubs().size)
        assertTrue(connect(env) is Connection.SignedIn)
    }

    @Test
    fun fakeLongFormsAddsSixFieldsToTheSchoolSetupOnly() {
        fun fields(vararg extras: Pair<String, String>): List<String> {
            val env = env(launch(DebugLaunch.EXTRA_HUB to "default", *extras))
            return runBlocking { env.hubs.single().setup("school").fields.map { it.key } }
        }
        assertEquals(listOf("login", "password"), fields())
        assertEquals(listOf("login", "password"), fields(DebugLaunch.EXTRA_LONG_FORMS to "NO"))
        assertEquals(
            listOf("login", "password") + (1..6).map { "extra$it" },
            fields(DebugLaunch.EXTRA_LONG_FORMS to "YES"),
        )
    }

    @Test
    fun signedOutLeavesTheAppWithNoHub() {
        assertTrue(env(launch(DebugLaunch.EXTRA_HUB to "signed-out")).savedHubs().isEmpty())
    }

    @Test
    fun aSecondHubIsSavedAfterTheFirst() {
        val env = env(launch(DebugLaunch.EXTRA_HUB to "default", DebugLaunch.EXTRA_SECOND_HUB to "YES"))

        assertEquals(listOf("https://hub.example.org", "https://demo.example.net"), env.savedHubs().map { it.origin })
        assertEquals(1, env(launch(DebugLaunch.EXTRA_HUB to "default", DebugLaunch.EXTRA_SECOND_HUB to "NO")).savedHubs().size)
    }

    @Test
    fun aSavedHubMayHaveNoSession() {
        fun sessions(saved: String): List<Boolean> {
            val env = env(
                launch(
                    DebugLaunch.EXTRA_HUB to "default",
                    DebugLaunch.EXTRA_SECOND_HUB to "YES",
                    DebugLaunch.EXTRA_SAVED to saved,
                ),
            )
            return runBlocking { env.savedHubs().map { env.hasSession(it) } }
        }
        assertEquals(listOf(false, true), sessions("signed-out"))
        assertEquals(listOf(true, false), sessions("signed-out-second"))
        assertEquals(listOf(true, true), sessions("something"))
    }

    @Test
    fun everyPortedScenarioIsKnown() {
        listOf("default", "member", "fresh", "trouble").forEach {
            assertEquals(1, env(launch(DebugLaunch.EXTRA_HUB to it)).savedHubs().size)
        }
    }

    @Test
    fun aNameThatIsNotPortedRunsDefault() {
        // Alice's family, as `default`.
        assertEquals("Наша семья", env(launch(DebugLaunch.EXTRA_HUB to "pending-recovery")).savedHubs().single().name)
    }

    @Test
    fun offlineAndUnreachableMakeTheHubNotAnswer() {
        listOf("offline", "unreachable").forEach { state ->
            val env = env(launch(DebugLaunch.EXTRA_HUB to "default", DebugLaunch.EXTRA_STATE to state))

            assertNotAnswering(connect(env))
        }
    }

    @Test
    fun aStateThatIsNotPortedIsIgnored() {
        val env = env(launch(DebugLaunch.EXTRA_HUB to "default", DebugLaunch.EXTRA_STATE to "hub-too-old"))

        assertTrue(connect(env) is Connection.SignedIn)
    }

    @Test
    fun theLatencyDelaysEveryAnswer() {
        val env = env(launch(DebugLaunch.EXTRA_HUB to "default", DebugLaunch.EXTRA_LATENCY to "0.1"))

        val started = System.nanoTime()
        connect(env)
        val tookMs = (System.nanoTime() - started) / 1_000_000

        // Discovery and the person's read: two answers.
        assertTrue("took $tookMs ms", tookMs >= 190)
    }

    @Test
    fun aLatencyThatIsNotANumberOrNotPositiveIsNone() {
        listOf("soon", "-3", "NaN", "Infinity").forEach {
            val env = env(launch(DebugLaunch.EXTRA_HUB to "default", DebugLaunch.EXTRA_LATENCY to it))

            val started = System.nanoTime()
            connect(env)
            assertTrue("'$it' took too long", (System.nanoTime() - started) / 1_000_000 < 1000)
        }
    }

    @Test
    fun theScreenNamesATab() {
        assertEquals(AppTab.Family, launch(DebugLaunch.EXTRA_HUB to "default", DebugLaunch.EXTRA_SCREEN to "family")?.tab)
        assertEquals(AppTab.Family, launch(DebugLaunch.EXTRA_HUB to "default", DebugLaunch.EXTRA_SCREEN to "hub")?.tab)
        assertEquals(AppTab.Admin, launch(DebugLaunch.EXTRA_HUB to "default", DebugLaunch.EXTRA_SCREEN to "admin")?.tab)
        assertNull(launch(DebugLaunch.EXTRA_HUB to "default", DebugLaunch.EXTRA_SCREEN to "scan")?.tab)
        assertNull(launch(DebugLaunch.EXTRA_HUB to "default")?.tab)
    }

    @Test
    fun theExtrasAreNamedAsOnIos() {
        assertEquals(
            listOf("fakeHub", "fakeSecondHub", "fakeSaved", "fakeState", "screen", "fakeLatency"),
            listOf(
                DebugLaunch.EXTRA_HUB,
                DebugLaunch.EXTRA_SECOND_HUB,
                DebugLaunch.EXTRA_SAVED,
                DebugLaunch.EXTRA_STATE,
                DebugLaunch.EXTRA_SCREEN,
                DebugLaunch.EXTRA_LATENCY,
            ),
        )
    }
}
