package familyhub.app

import android.content.Intent
import familyhub.app.model.AppTab
import familyhub.app.model.Connection
import familyhub.app.model.FakeAppEnvironment
import familyhub.app.model.assertNotAnswering
import familyhub.fakehub.FakeHub
import familyhub.hubkit.client.SessionCipher
import familyhub.hubkit.models.TunnelPhase
import familyhub.hubkit.models.TunnelScope
import familyhub.hubkit.snapshot.HmacSnapshotNames
import familyhub.hubkit.snapshot.SnapshotStore
import familyhub.hubkit.tabs.TabActionRequest
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner

/** The debug launch's extras (`adb shell am start … --es fakeHub default`). */
@RunWith(RobolectricTestRunner::class)
class DebugLaunchTest {
    @get:Rule
    val folder = TemporaryFolder()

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
    fun fakeLongFormsAddsSixFieldsToThePortalLoginFormToo() {
        fun fields(vararg extras: Pair<String, String>): List<String> {
            val env = env(launch(DebugLaunch.EXTRA_HUB to "default", *extras))
            return runBlocking {
                env.hubs.single().form("school", "portal_login", "en", TabActionRequest.document("portal_login")).fields.map { it.key }
            }
        }
        val own = listOf("site", "login", "password")
        assertEquals(own, fields())
        assertEquals(own + (1..6).map { "extra$it" }, fields(DebugLaunch.EXTRA_LONG_FORMS to "YES"))
    }

    @Test
    fun fakeTabPinsSetsWhatTheHubDoesAboutPins() {
        fun pins(vararg extras: Pair<String, String>) =
            env(launch(DebugLaunch.EXTRA_HUB to "default", *extras)).hubs.single().conditions().tabPins
        assertEquals(FakeHub.TabPinMode.StartsOn, pins())
        assertEquals(FakeHub.TabPinMode.StartsOn, pins(DebugLaunch.EXTRA_TAB_PINS to "all"))
        assertEquals(FakeHub.TabPinMode.StartsOff, pins(DebugLaunch.EXTRA_TAB_PINS to "empty"))
        assertEquals(FakeHub.TabPinMode.Unsupported, pins(DebugLaunch.EXTRA_TAB_PINS to "none"))
        assertEquals(FakeHub.TabPinMode.StartsOn, pins(DebugLaunch.EXTRA_TAB_PINS to "some"))
    }

    @Test
    fun fakeConfirmLeavesARequestWaiting() {
        fun waiting(vararg extras: Pair<String, String>): List<Pair<String, Boolean>> {
            val hub = env(launch(*extras)).hubs.single()
            return if (!hub.conditions().confirm) emptyList() else runBlocking { hub.pendingConfirms().map { it.title to it.approvable } }
        }
        val fake = DebugLaunch.EXTRA_HUB to "default"
        assertEquals(emptyList<Any>(), waiting(fake))
        assertEquals(listOf("Send the message?" to true), waiting(fake, DebugLaunch.EXTRA_CONFIRM to "banner"))
        assertEquals(listOf("Log in to example.com?" to false), waiting(fake, DebugLaunch.EXTRA_CONFIRM to "nokeys"))
        assertEquals(emptyList<Any>(), waiting(fake, DebugLaunch.EXTRA_CONFIRM to "browser"))
        // Nobody to ask: the launch still works.
        assertNotNull(launch(DebugLaunch.EXTRA_HUB to "signed-out", DebugLaunch.EXTRA_CONFIRM to "banner"))
    }

    @Test
    fun fakeTunnelOffersTheTunnelsOfItsSamples() {
        fun phases(vararg extras: Pair<String, String>) = env(launch(DebugLaunch.EXTRA_HUB to "default", *extras)).hubs.single()
            .let { hub -> TunnelScope.entries.map { hub.tunnelState(it)?.phase } }
        assertEquals(listOf(null, null), phases())
        assertEquals(listOf(TunnelPhase.Up, null), phases(DebugLaunch.EXTRA_TUNNEL to "up"))
        assertEquals(listOf(TunnelPhase.Empty, TunnelPhase.Down), phases(DebugLaunch.EXTRA_TUNNEL to "empty,hub-down"))
        assertEquals(listOf(null, null), phases(DebugLaunch.EXTRA_TUNNEL to "sideways"))
    }

    @Test
    fun fakeSetupCodeOffersTheLinkedDeviceSample() {
        fun ids(vararg extras: Pair<String, String>) =
            runBlocking { env(launch(DebugLaunch.EXTRA_HUB to "default", *extras)).hubs.single().account().modules.map { it.id } }
        assertFalse("linked" in ids())
        assertTrue("linked" in ids(DebugLaunch.EXTRA_SETUP_CODE to "check"))
        assertTrue("linked" in ids(DebugLaunch.EXTRA_SETUP_CODE to "2"))
        assertFalse("an unknown way is ignored", "linked" in ids(DebugLaunch.EXTRA_SETUP_CODE to "sideways"))
    }

    @Test
    fun fakeFreshDeletesTheSnapshotsOfTheLastLaunch() {
        val left = folder.newFile("left" + SnapshotStore.EXTENSION)
        val store = SnapshotStore(folder.root, NoCipher, HmacSnapshotNames(HmacSnapshotNames.makeSalt()))
        val intent = Intent().putExtra(DebugLaunch.EXTRA_HUB, "default")

        DebugLaunch.from(intent, snapshots = store)
        assertTrue(left.exists())
        DebugLaunch.from(intent.putExtra(DebugLaunch.EXTRA_FRESH, "YES"), snapshots = store)
        assertFalse(left.exists())
    }

    /** Nothing is sealed or opened by a launch alone. */
    private object NoCipher : SessionCipher {
        override fun seal(plaintext: ByteArray, aad: ByteArray) = throw UnsupportedOperationException()

        override fun open(sealed: SessionCipher.Sealed, aad: ByteArray) = throw UnsupportedOperationException()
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
        assertEquals("Our Family", env(launch(DebugLaunch.EXTRA_HUB to "pending-recovery")).savedHubs().single().name)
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
    fun fakeElementsPutsTheBrowserSampleOnTheSchoolTab() {
        fun titles(value: String) = runBlocking {
            val launch = launch(DebugLaunch.EXTRA_HUB to "default", DebugLaunch.EXTRA_ELEMENTS to value)!!
            (launch.env as FakeAppEnvironment).hubs.first().tab("school", "en")
        }
        assertNotNull(titles("handoff").attention)
        assertEquals("Browser" to null, titles("running").let { it.title to it.attention })
        assertNull("an unknown sample is ignored", titles("nothing").title)
    }

    @Test
    fun theExtrasAreNamedAsOnIos() {
        assertEquals(
            listOf(
                "fakeHub", "fakeSecondHub", "fakeSaved", "fakeState", "screen", "fakeLatency", "fakeLongForms",
                "fakePeople", "fakeTabPins", "fakeConfirm", "fakeFresh",
            ),
            listOf(
                DebugLaunch.EXTRA_HUB,
                DebugLaunch.EXTRA_SECOND_HUB,
                DebugLaunch.EXTRA_SAVED,
                DebugLaunch.EXTRA_STATE,
                DebugLaunch.EXTRA_SCREEN,
                DebugLaunch.EXTRA_LATENCY,
                DebugLaunch.EXTRA_LONG_FORMS,
                DebugLaunch.EXTRA_PEOPLE,
                DebugLaunch.EXTRA_TAB_PINS,
                DebugLaunch.EXTRA_CONFIRM,
                DebugLaunch.EXTRA_FRESH,
            ),
        )
    }
}
