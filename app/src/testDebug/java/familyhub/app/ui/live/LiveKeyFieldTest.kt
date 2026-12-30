package familyhub.app.ui.live

import android.content.Intent
import android.os.IBinder
import android.os.Looper
import android.view.View
import android.view.ViewGroup
import android.view.inputmethod.InputMethodManager
import androidx.compose.ui.test.hasTestTag
import androidx.compose.ui.test.junit4.v2.createEmptyComposeRule
import androidx.core.view.children
import androidx.test.core.app.ActivityScenario
import androidx.test.core.app.ApplicationProvider
import familyhub.app.DebugLaunch
import familyhub.app.MainActivity
import familyhub.app.model.AppModel
import familyhub.fakehub.FakeHub
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config
import org.robolectric.annotation.Implementation
import org.robolectric.annotation.Implements
import org.robolectric.shadows.ShadowInputMethodManager

/**
 * The page's keyboard keeps its field. A rotation makes the activity again, and the system carries the keyboard over to the
 * new window: the old view must not ask for it to go, or the person sees it go and come back a second later. A viewer that
 * closes does put it away. How it looks on a device: `LiveScenarios`.
 */
@RunWith(RobolectricTestRunner::class)
@Config(qualifiers = "w400dp-h1600dp-xhdpi", shadows = [HidesShadow::class])
class LiveKeyFieldTest {
    @get:Rule
    val compose = createEmptyComposeRule()

    private lateinit var model: AppModel

    @Before
    fun forgetTheHides() {
        HidesShadow.hides = 0
    }

    private fun settle(what: String, condition: () -> Boolean) {
        repeat(400) {
            compose.mainClock.advanceTimeByFrame()
            shadowOf(Looper.getMainLooper()).idle()
            if (condition()) return compose.waitForIdle()
            Thread.sleep(20)
        }
        throw AssertionError("never: $what; live ${model.live?.phase}")
    }

    private fun shows(tag: String) = compose.onAllNodes(hasTestTag(tag)).fetchSemanticsNodes(atLeastOneRootRequired = false).isNotEmpty()

    /** The viewer over the tabs, with the keyboard up for the page. */
    private fun typing(then: (ActivityScenario<MainActivity>) -> Unit) {
        val intent = Intent(ApplicationProvider.getApplicationContext(), MainActivity::class.java)
            .putExtra(DebugLaunch.EXTRA_HUB, "default").putExtra(DebugLaunch.EXTRA_ELEMENTS, "handoff")
        ActivityScenario.launch<MainActivity>(intent).use { activity ->
            activity.onActivity { model = it.app.model }
            settle("the tabs") { model.active?.moduleTabs != null }
            activity.onActivity { model.launch { model.openLive("school", FakeHub.LIVE_HANDOFF, "Browser") } }
            settle("the viewer") { model.live?.showsStick == true }
            activity.onActivity { model.live!!.showKeyboard() }
            settle("the keyboard's row") { shows("live.keys.hide") }
            assertEquals(0, HidesShadow.hides)
            then(activity)
        }
    }

    @Test
    fun aRotationDoesNotPutTheKeyboardAway() = typing { activity ->
        activity.recreate()
        settle("the keyboard's row again") { shows("live.keys.hide") }
        assertEquals(0, HidesShadow.hides)
        assertTrue(model.live!!.keyboard)
    }

    @Test
    fun aViewerThatClosesPutsTheKeyboardAway() = typing { activity ->
        activity.onActivity { model.closeLive() }
        settle("the viewer is gone") { !shows("live.done") }
        assertEquals(1, HidesShadow.hides)
    }

    /** A phone on its side, the keyboard up: the two bars take all the height, and the picture gets none. */
    @Test
    @Config(qualifiers = "w640dp-h90dp-land-xhdpi")
    fun theFieldKeepsTheKeyboardWithNoRoomForThePicture() = typing { activity ->
        activity.onActivity {
            val field = keyView(it.window.decorView)!!
            assertTrue("${field.width}x${field.height}, focused ${field.isFocused}", field.isFocused && field.height > 0)
        }
    }

    private fun keyView(from: View): LiveKeyView? = when (from) {
        is LiveKeyView -> from
        is ViewGroup -> from.children.firstNotNullOfOrNull(::keyView)
        else -> null
    }
}

/** Counts how often the app asked for the keyboard to go. */
@Implements(InputMethodManager::class)
class HidesShadow : ShadowInputMethodManager() {
    @Implementation
    override fun hideSoftInputFromWindow(token: IBinder?, flags: Int): Boolean {
        hides++
        return super.hideSoftInputFromWindow(token, flags)
    }

    companion object {
        var hides = 0
    }
}
