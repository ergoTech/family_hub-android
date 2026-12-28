package familyhub.app.model

import android.content.Context
import android.util.Log
import androidx.test.core.app.ApplicationProvider
import familyhub.fakehub.FakeHub
import familyhub.fakehub.FakePage
import familyhub.hubkit.live.LiveFieldKind
import familyhub.hubkit.live.LiveInput
import familyhub.hubkit.live.LiveKey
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
import org.robolectric.shadows.ShadowLog
import java.io.File

/**
 * The one way into the viewer and the viewer on the fake hub's module: `LiveEntryTests`
 * (`fh:ios/FamilyHubTests/Live/LiveEntryTests.swift`, family-hub v1.22.0) without its cases of a push, which come with
 * T7.4; two viewers of one session; and that nothing of a screen is kept.
 */
@RunWith(RobolectricTestRunner::class)
class LiveEntryTest {
    private var app: FamilyApp? = null

    @After
    fun tearDown() {
        app?.close()
    }

    private fun app(live: Boolean = true, others: List<FakeHub> = emptyList()): FamilyApp =
        FamilyApp.make(stepUpFresh = true, conditions = FakeHub.Conditions(live = live), others = others).also {
            app = it
            it.fake.offerTabElements(FakeHub.ElementsSample.Handoff)
        }

    private suspend fun FamilyApp.open(session: String = FakeHub.LIVE_HANDOFF) = model.openLive("school", session, "Browser")

    @Test
    fun aHubWithTheViewerOpensIt() = runBlocking {
        val app = app()
        app.open()
        assertEquals(LiveTarget(app.fake.origin, "school", FakeHub.LIVE_HANDOFF, "Browser"), app.model.live?.target)
    }

    @Test
    fun aHubWithoutTheViewerOpensTheModulesTab() = runBlocking {
        val app = app(live = false)
        app.model.tab = AppTab.Family
        app.open()
        assertNull(app.model.live)
        assertEquals(AppTab.Module("school"), app.model.tab)
    }

    @Test
    fun anIdThatIsNoSessionOpensTheModulesTab() = runBlocking {
        val app = app()
        for (bad in listOf("l-1", "../../admin", "L-0123456789ABCDEF", "")) {
            app.model.tab = AppTab.Family
            app.open(bad)
            assertNull(bad, app.model.live)
            assertEquals(bad, AppTab.Module("school"), app.model.tab)
        }
    }

    @Test
    fun aHubWithNobodySignedInOpensNoViewer() = runBlocking {
        val app = app()
        app.hub.signedOut()
        app.open()
        assertNull(app.model.live)
    }

    /** A link's step came up while the screen was being opened: it is not opened under it. */
    @Test
    fun aLinkThatCameMeanwhileIsNotCovered() = runBlocking {
        val app = app()
        app.model.addHub()
        app.open()
        assertNull(app.model.live)
        assertEquals(0, app.fake.liveOpens())
    }

    /** The person left while the module was opening its screen: nothing connects until they are back. */
    @Test
    fun aViewerThatOpensInTheBackgroundWaitsForTheReturn() = runBlocking {
        val app = app()
        app.model.appStopped()
        app.open()
        val viewer = app.model.live!!
        kotlinx.coroutines.delay(150)
        assertEquals(0 to LivePhase.Connecting, app.fake.liveOpens() to viewer.phase)
        app.model.appStarted()
        eventually("live") { viewer.phase == LivePhase.Live }
        assertEquals(1, app.fake.liveOpens())
    }

    /** The whole way: the words, the page, a field, typing, a paste, an address, «Done». */
    @Test
    fun theViewerWorksThroughTheHub() = runBlocking {
        val app = app()
        app.open()
        val viewer = app.model.live!!
        eventually("a picture") { viewer.phase == LivePhase.Live && viewer.frame != null }
        assertEquals(FakePage.SHOP, viewer.meta?.url)
        assertEquals("Your assistant says: “Solve the captcha on shop.example.net and tap “Done””", viewer.words)
        val email = FakePage.FIELDS[0].rect!!
        viewer.tap(email.midX, email.midY)
        eventually("the keyboard") { viewer.keyboard && viewer.focus?.kind == LiveFieldKind.Email }
        viewer.type("alicee")
        viewer.press(LiveKey.Backspace)
        viewer.paste("@example.net")
        assertEquals("alice@example.net", app.fake.livePage().fields[0])
        viewer.scroll(0.5, 0.5, 0.0, 100.0)
        assertEquals(100, app.fake.livePage().scroll)
        viewer.navigate("news.example.net")
        eventually("the page") { viewer.meta?.url == "https://news.example.net" }
        viewer.done()
        assertEquals(LiveEnd.Done, viewer.end)
        assertTrue(LiveInput.Done in app.fake.liveInputs())
        app.model.closeLive()
        assertNull(app.model.live)
    }

    /** One viewer a session: the second closes the first, which says so and does not take the screen back by itself. */
    @Test
    fun aSecondViewerReplacesTheFirstWithoutALoop() = runBlocking {
        val app = app()
        app.open()
        val first = app.model.live!!
        eventually("live") { first.phase == LivePhase.Live }
        val second = LiveViewerModel(first.target, app.model.scope, opener = { app.fake.openLive("school", FakeHub.LIVE_HANDOFF) }, decode = { null })
        second.start()
        eventually("replaced") { first.end == LiveEnd.Replaced }
        kotlinx.coroutines.delay(1_500)
        assertEquals("two upgrades, and no more", 2, app.fake.liveOpens())
        assertEquals(LivePhase.Live, second.phase)
        first.reopen()
        eventually("taken back by hand") { first.phase == LivePhase.Live && second.end == LiveEnd.Replaced }
        assertEquals(3, app.fake.liveOpens())
        second.stop()
    }

    @Test
    fun theAppsBackgroundClosesTheLine() = runBlocking {
        val app = app()
        app.open()
        val viewer = app.model.live!!
        eventually("live") { viewer.phase == LivePhase.Live }
        app.model.appStopped()
        assertEquals(LivePhase.Reconnecting, viewer.phase)
        kotlinx.coroutines.delay(100)
        assertEquals(1, app.fake.liveOpens())
        app.model.appStarted()
        eventually("live again") { viewer.phase == LivePhase.Live && app.fake.liveOpens() == 2 }
    }

    @Test
    fun theViewerGoesWithItsSessionAndItsHub() = runBlocking {
        val app = app(others = listOf(FakeHub(origin = "https://other.example.org")))
        app.open()
        assertNotNull(app.model.live)
        app.hub.signedOut()
        assertNull("the session here ended", app.model.live)

        val next = app.model.hubs.first { it.origin == "https://other.example.org" }
        app.model.activate(next)
        assertNull(app.model.live)
    }

    /** What the person typed, pasted and opened is in no log line, no file of the app and no snapshot. */
    @Test
    fun nothingOfTheScreenIsLoggedOrKept() = runBlocking {
        val context = ApplicationProvider.getApplicationContext<Context>()
        ShadowLog.clear()
        val secret = "hunter2-correct-horse"
        val app = app()
        app.open()
        val viewer = app.model.live!!
        eventually("a picture") { viewer.frame != null }
        val field = FakePage.FIELDS[1].rect!!
        viewer.tap(field.midX, field.midY)
        eventually("the keyboard") { viewer.keyboard }
        viewer.type(secret)
        viewer.paste(secret)
        viewer.navigate("$secret.example.net")
        eventually("the page") { viewer.meta?.url?.contains(secret) == true }
        app.model.appStopped()
        app.model.closeLive()
        // The log works in this test: an own line is seen.
        Log.i("LiveEntryTest", "probe")
        val logs = ShadowLog.getLogs()
        assertTrue(logs.any { it.msg == "probe" })
        assertFalse(logs.any { secret in it.msg.orEmpty() || secret in it.throwable?.stackTraceToString().orEmpty() })
        val roots = listOf(context.filesDir, context.cacheDir, context.noBackupFilesDir, context.codeCacheDir)
        val kept = roots.flatMap { it.walk().filter(File::isFile).toList() }
        for (file in kept) {
            val bytes = file.readBytes()
            assertFalse("${file.name} has the text", String(bytes, Charsets.ISO_8859_1).contains(secret))
            assertFalse("${file.name} is a frame", bytes.size > 3 && bytes[0] == 0xFF.toByte() && bytes[1] == 0xD8.toByte())
        }
        assertFalse(secret in app.model.savedUi().toString())
        assertFalse(secret in viewer.meta.toString() + viewer.phase)
    }
}
