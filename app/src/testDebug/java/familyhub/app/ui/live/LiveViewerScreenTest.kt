package familyhub.app.ui.live

import android.content.Context
import android.os.Looper
import android.view.WindowManager
import androidx.activity.ComponentActivity
import androidx.annotation.StringRes
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.test.SemanticsMatcher
import androidx.compose.ui.test.SemanticsNodeInteraction
import androidx.compose.ui.test.assertIsEnabled
import androidx.compose.ui.test.assertIsNotEnabled
import androidx.compose.ui.test.assertIsOff
import androidx.compose.ui.test.assertIsOn
import androidx.compose.ui.test.click
import androidx.compose.ui.test.doubleClick
import androidx.compose.ui.test.hasContentDescription
import androidx.compose.ui.test.hasTestTag
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.junit4.v2.createAndroidComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.onRoot
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performImeAction
import androidx.compose.ui.test.performTextReplacement
import androidx.compose.ui.test.performTouchInput
import androidx.compose.ui.test.printToString
import androidx.test.core.app.ApplicationProvider
import familyhub.app.R
import familyhub.app.model.AppModel
import familyhub.app.model.DemoLivePainter
import familyhub.app.model.FakeAppEnvironment
import familyhub.app.model.LiveEnd
import familyhub.app.model.LivePhase
import familyhub.app.theme.FamilyHubTheme
import familyhub.app.ui.AppRoot
import familyhub.app.ui.onboarding.LocalPasteboard
import familyhub.app.ui.onboarding.Pasteboard
import familyhub.fakehub.FakeHub
import familyhub.fakehub.FakeLiveScript
import familyhub.fakehub.FakePage
import familyhub.hubkit.live.LiveClose
import familyhub.hubkit.live.LiveInput
import familyhub.hubkit.live.LiveModuleState
import kotlinx.coroutines.MainScope
import kotlinx.coroutines.cancel
import kotlinx.coroutines.launch
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

/** The viewer on screen, through the whole app on the fake hub's live screen. */
@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(qualifiers = "w400dp-h800dp-xhdpi")
class LiveViewerScreenTest {
    @get:Rule
    val compose = createAndroidComposeRule<ComponentActivity>()

    private val scope = MainScope()
    private val context: Context = ApplicationProvider.getApplicationContext()
    private val fake = FakeHub(stepUpFresh = true, livePainter = DemoLivePainter).apply { offerTabElements(FakeHub.ElementsSample.Handoff) }
    private val model = AppModel(FakeAppEnvironment(listOf(fake), language = { "en" }), scope)
    private var clipboard: String? = null

    @After
    fun tearDown() = scope.cancel()

    private fun text(@StringRes id: Int, vararg args: Any) = context.getString(id, *args)

    private fun shown(matcher: SemanticsMatcher) = compose.onAllNodes(matcher).fetchSemanticsNodes().isNotEmpty()

    private fun settleUntil(what: String, condition: () -> Boolean) {
        val end = System.currentTimeMillis() + 10_000
        while (System.currentTimeMillis() < end) {
            compose.mainClock.advanceTimeByFrame()
            shadowOf(Looper.getMainLooper()).idle()
            if (condition()) return compose.waitForIdle()
            Thread.sleep(20)
        }
        throw AssertionError("$what never came:\n" + compose.onRoot().printToString(maxDepth = 14))
    }

    private fun node(tag: String): SemanticsNodeInteraction = compose.onNodeWithTag(tag)

    private fun open(script: FakeLiveScript = FakeLiveScript.Control, session: String = FakeHub.LIVE_HANDOFF) {
        fake.setLiveScript(script, session)
        val pasteboard = object : Pasteboard {
            override fun read() = clipboard

            override fun clear() = Unit
        }
        compose.setContent {
            CompositionLocalProvider(LocalPasteboard provides pasteboard) { FamilyHubTheme(darkTheme = false) { AppRoot(model) } }
        }
        compose.runOnUiThread { model.start() }
        settleUntil("the tabs") { model.active?.moduleTabs != null }
        compose.runOnUiThread { scope.launch { model.openLive("school", session, "Browser") } }
        settleUntil("the viewer") { model.live != null }
    }

    /** In control with a picture. */
    private fun control() {
        open()
        settleUntil("the picture") { model.live?.frame != null && shown(hasTestTag("live.stick")) }
    }

    /** The point of the page on the node of the picture, at zoom 1. */
    private fun SemanticsNodeInteraction.at(x: Double, y: Double): Offset {
        val area = fetchSemanticsNode().size
        val margin = 8 * compose.density.density
        return LivePlacement.rest(androidx.compose.ui.geometry.Size(area.width.toFloat(), area.height.toFloat()), model.live!!.size, margin).screenPoint(x, y)
    }

    private fun pointers() = fake.liveInputs().filterIsInstance<LiveInput.Pointer>()

    @Test
    fun theWindowIsSecureOnlyWhileTheViewerIsOpen() {
        fun secure() = compose.activity.window.attributes.flags and WindowManager.LayoutParams.FLAG_SECURE != 0
        assertFalse(secure())
        control()
        assertTrue(secure())
        node("live.close").performClick()
        settleUntil("closed") { model.live == null }
        assertFalse(secure())
        assertFalse(shown(hasTestTag("live.frame")))
    }

    @Test
    fun aTapClicksThePagesPointAlsoThroughTheZoom() {
        control()
        val frame = node("live.frame")
        val field = FakePage.FIELDS[0].rect!!
        frame.performTouchInput { click(frame.at(field.midX, field.midY)) }
        settleUntil("the click") { pointers().size == 2 }
        assertEquals(field.midX, pointers()[0].x, 0.004)
        assertEquals(field.midY, pointers()[0].y, 0.004)
        settleUntil("the keyboard's row") { shown(hasTestTag("live.keys.tab")) }
        node("live.keys.hide").performClick()
        settleUntil("the stick again") { shown(hasTestTag("live.stick")) }

        // Two taps zoom in and click nothing; then the middle of the screen is still the middle of what was tapped.
        val before = pointers().size
        frame.performTouchInput { doubleClick(frame.at(0.5, 0.5)) }
        compose.mainClock.advanceTimeBy(600)
        assertEquals(before, pointers().size)
        frame.performTouchInput { click(center) }
        settleUntil("the click through the zoom") { pointers().size == before + 2 }
        assertEquals(0.5, pointers().last().x, 0.02)
        assertEquals(0.5, pointers().last().y, 0.02)
    }

    @Test
    fun oneFingerScrollsThePageAndIsNoClick() {
        control()
        node("live.frame").performTouchInput {
            down(center)
            repeat(10) {
                moveBy(Offset(0f, -12f))
                advanceEventTime(20)
            }
            up()
        }
        settleUntil("the scroll") { fake.livePage().scroll > 100 }
        assertTrue(pointers().isEmpty())
        val wheels = fake.liveInputs().filterIsInstance<LiveInput.Wheel>()
        assertTrue("whole pixels, downwards, and not one for each move", wheels.size < 10 && wheels.all { it.dy > 0 && it.dy % 1 == 0.0 })
    }

    @Test
    fun theStickScrollsByNotchesAndAScreenReaderHasItsActions() {
        control()
        val actions = node("live.stick").fetchSemanticsNode().config[SemanticsActions.CustomActions]
        assertEquals(
            listOf(R.string.ios_live_stick_up, R.string.ios_live_stick_down, R.string.ios_live_stick_left, R.string.ios_live_stick_right).map { text(it) },
            actions.map { it.label },
        )
        compose.runOnUiThread { actions[1].action() }
        assertEquals("three notches", 300, fake.livePage().scroll)
        node("live.stick").performTouchInput { down(center); moveBy(Offset(0f, -60f)) }
        settleUntil("back up") { fake.livePage().scroll == 0 }
        node("live.stick").performTouchInput { up() }
        assertTrue(fake.liveInputs().filterIsInstance<LiveInput.Wheel>().drop(1).all { it.dy == -100.0 && it.dx == 0.0 })
    }

    @Test
    fun theKeyRowSendsTabAndThePaste() {
        clipboard = "alice@example.net"
        control()
        node("live.keyboard").performClick()
        settleUntil("the row") { shown(hasTestTag("live.keys.paste")) }
        assertFalse("the stick steps aside", shown(hasTestTag("live.stick")))
        node("live.keys.paste").performClick()
        settleUntil("no field has the focus") { shown(hasText(text(R.string.android_live_notice_no_field))) }
        assertEquals(LiveInput.Paste("alice@example.net", 1, 1), fake.liveInputs().last())
        node("live.keys.tab").performClick()
        assertEquals("Tab", (fake.liveInputs().last() as LiveInput.Key).key.wire)
    }

    @Test
    fun anAddressGoesOpensAndIsRefused() {
        control()
        assertTrue(shown(hasContentDescription("${text(R.string.android_live_address)}: shop.example.net")))
        node("live.address").performClick()
        node("live.address.field").performTextReplacement("news.example.net")
        node("live.address.field").performImeAction()
        settleUntil("the page") { shown(hasContentDescription("${text(R.string.android_live_address)}: news.example.net")) }
        node("live.address").performClick()
        node("live.address.field").performTextReplacement("file:///etc/passwd")
        node("live.address.field").performImeAction()
        settleUntil("refused") { shown(hasText(text(R.string.android_live_notice_refused))) }
        node("live.reload").performClick()
        assertEquals(LiveInput.Reload, fake.liveInputs().last())
        node("live.address").performClick()
        val sent = fake.liveInputs().size
        node("live.address.cancel").performClick()
        compose.waitForIdle()
        assertFalse(shown(hasTestTag("live.address.field")))
        assertEquals(sent, fake.liveInputs().size)
    }

    /** Back ends the edit first, then puts the keyboard away, then leaves; the session lives on. */
    @Test
    fun backGoesOneStepAtATime() {
        control()
        fun back() {
            compose.runOnUiThread { compose.activity.onBackPressedDispatcher.onBackPressed() }
            compose.waitForIdle()
        }
        node("live.address").performClick()
        back()
        assertFalse(model.live!!.editingAddress)
        node("live.keyboard").performClick()
        back()
        assertFalse(model.live!!.keyboard)
        back()
        assertNull(model.live)
        assertFalse(LiveInput.Done in fake.liveInputs())
    }

    @Test
    fun watchingHasTheStripAndNoWayToThePage() {
        open(FakeLiveScript.Watch(), FakeHub.LIVE_WATCH)
        settleUntil("the strip") { model.live?.frame != null && shown(hasTestTag("live.take")) }
        compose.onNodeWithText(text(R.string.ios_live_watching)).assertExists()
        for (tag in listOf("live.done", "live.stick", "live.keyboard", "live.reload")) assertFalse(tag, shown(hasTestTag(tag)))
        node("live.frame").performTouchInput { click(center) }
        compose.mainClock.advanceTimeBy(500)
        assertTrue(fake.liveInputs(FakeHub.LIVE_WATCH).none { it is LiveInput.Pointer })

        node("live.take").assertIsEnabled().performClick()
        settleUntil("in control") { shown(hasText(text(R.string.ios_live_youControl))) }
        node("live.done").assertIsEnabled().performClick()
        settleUntil("back in watch") { shown(hasTestTag("live.take")) }
        assertNull(model.live!!.end)
    }

    @Test
    fun doneShowsItsCardAndClosesTheViewer() {
        control()
        compose.onNodeWithText("Your assistant says: “Solve the captcha on shop.example.net and tap “Done””").assertExists()
        node("live.done").performClick()
        settleUntil("the card") { shown(hasTestTag("live.end")) }
        compose.onNodeWithText(text(R.string.ios_live_done_text)).assertExists()
        assertFalse("no words under a card", shown(hasTestTag("live.words")))
        node("live.end.action").performClick()
        settleUntil("closed") { model.live == null }
        assertTrue(LiveInput.Done in fake.liveInputs())
    }

    /** Each way a screen can end says why, in words of its own, and offers the one thing that helps. */
    @Test
    fun everyCloseCodeSaysWhy() {
        control()
        val words = mutableSetOf<String>()
        val ends = listOf(
            Triple(LiveClose(LiveClose.REPLACED), LiveEnd.Replaced, R.string.ios_live_replaced_text),
            Triple(LiveClose(LiveClose.LIMITS, "idle"), LiveEnd.Idle, R.string.ios_live_idle_text),
            Triple(LiveClose(LiveClose.UNAVAILABLE), LiveEnd.Unavailable, R.string.ios_live_unavailable_text),
            Triple(LiveClose(LiveClose.EXPIRED), LiveEnd.Expired, R.string.ios_live_expired_text),
            Triple(LiveClose(LiveClose.ACCESS), LiveEnd.NoAccess, R.string.ios_live_noAccess_text),
            Triple(LiveClose(LiveClose.UNKNOWN), LiveEnd.Gone, R.string.ios_live_ended_gone),
            Triple(LiveClose(LiveClose.ENDED), LiveEnd.Ended, R.string.ios_live_ended_text),
        )
        for ((close, end, said) in ends) {
            fake.endLive(close)
            settleUntil("$end") { model.live?.end == end && shown(hasText(text(said))) }
            words += text(said)
            assertFalse(shown(hasTestTag("live.done")))
            compose.onNodeWithTag("live.end.action").assertExists()
            if (end.reopens) {
                node("live.end.action").performClick()
            } else {
                node("live.end.action").performClick()
                settleUntil("closed") { model.live == null }
                compose.runOnUiThread { scope.launch { model.openLive("school", FakeHub.LIVE_HANDOFF, "Browser") } }
            }
            settleUntil("open again after $end") { model.live?.phase == LivePhase.Live }
        }
        fake.endLive(LiveClose(LiveClose.ENDED), LiveModuleState("ended", "idle"))
        settleUntil("closed as unused") { shown(hasText(text(R.string.ios_live_ended_idle))) }
        words += text(R.string.ios_live_ended_idle)
        assertEquals(8, words.size)
        assertTrue(shown(hasText(text(R.string.ios_live_ended_title))))
    }

    @Test
    fun beforeTheFirstPictureItConnectsAndDoneWaits() {
        open(FakeLiveScript.Silent)
        settleUntil("connecting") { shown(hasText(text(R.string.ios_live_connecting))) }
        node("live.done").assertIsNotEnabled()
        assertFalse(shown(hasTestTag("live.address")))
    }

    @Test
    fun theDarkScreenIsASwitch() {
        control()
        node("live.darkScreen").assertIsOff().performClick()
        settleUntil("on") { runCatching { node("live.darkScreen").assertIsOn() }.isSuccess }
        node("live.darkScreen").performClick()
        settleUntil("off") { runCatching { node("live.darkScreen").assertIsOff() }.isSuccess }
        assertNotEquals("the setting only: the line stays", LivePhase.Reconnecting, model.live!!.phase)
    }
}
