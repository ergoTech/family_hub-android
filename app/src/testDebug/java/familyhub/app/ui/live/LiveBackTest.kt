package familyhub.app.ui.live

import android.content.Context
import android.content.Intent
import android.os.Looper
import androidx.compose.ui.test.hasClickAction
import androidx.compose.ui.test.hasTestTag
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.junit4.v2.createEmptyComposeRule
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.test.performTextReplacement
import androidx.test.core.app.ActivityScenario
import androidx.test.core.app.ApplicationProvider
import familyhub.app.DebugLaunch
import familyhub.app.MainActivity
import familyhub.app.R
import familyhub.app.model.AppModel
import familyhub.app.model.AppTab
import familyhub.fakehub.FakeHub
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config

/**
 * «Back» over a tab that has a page of its own to go back from, in the activity made again by a rotation: the handlers of
 * the tabs are registered anew then, in another order than when the screen opened.
 */
@RunWith(RobolectricTestRunner::class)
@Config(qualifiers = "w400dp-h1600dp-xhdpi")
class LiveBackTest {
    @get:Rule
    val compose = createEmptyComposeRule()

    private lateinit var model: AppModel

    private fun settle(what: String, condition: () -> Boolean) {
        repeat(400) {
            compose.mainClock.advanceTimeByFrame()
            shadowOf(Looper.getMainLooper()).idle()
            if (condition()) return compose.waitForIdle()
            Thread.sleep(20)
        }
        throw AssertionError("never: $what; live ${model.live?.phase} editing ${model.live?.editingAddress} draft ${model.live?.addressDraft}")
    }

    private fun shows(tag: String) = compose.onAllNodes(hasTestTag(tag)).fetchSemanticsNodes(atLeastOneRootRequired = false).isNotEmpty()

    private fun showsText(text: String) = compose.onAllNodes(hasText(text)).fetchSemanticsNodes(atLeastOneRootRequired = false).isNotEmpty()

    /** The same over a page of the Family tab, which has a handler of its own; and what was typed in the address stays. */
    @Test
    fun backAfterARotationIsTheViewersOverAFamilyPageToo() {
        val intent = Intent(ApplicationProvider.getApplicationContext(), MainActivity::class.java)
            .putExtra(DebugLaunch.EXTRA_HUB, "default").putExtra(DebugLaunch.EXTRA_ELEMENTS, "handoff")
        ActivityScenario.launch<MainActivity>(intent).use { activity ->
            activity.onActivity { model = it.app.model }
            settle("the tabs") { model.active?.moduleTabs != null }
            activity.onActivity { model.tab = AppTab.Family }
            val context = ApplicationProvider.getApplicationContext<Context>()
            val passkeys = context.getString(R.string.passkeys_title)
            val add = context.getString(R.string.passkeys_add)
            settle("the family") { showsText(passkeys) }
            compose.onNode(hasText(passkeys) and hasClickAction()).performScrollTo().performClick()
            settle("its page") { showsText(add) }
            activity.onActivity { model.launch { model.openLive("school", FakeHub.LIVE_HANDOFF, "Browser") } }
            settle("the viewer") { shows("live.address") }
            compose.onNode(hasTestTag("live.address")).performClick()
            settle("the field") { shows("live.address.field") }
            compose.onNode(hasTestTag("live.address.field")).performTextReplacement("news.example.net")
            settle("the draft") { model.live?.addressDraft == "news.example.net" }

            activity.recreate()
            settle("the field with what was typed") { showsText("news.example.net") }
            activity.onActivity { it.onBackPressedDispatcher.onBackPressed() }
            settle("one step: the edit") { model.live?.editingAddress == false }
            activity.onActivity { it.onBackPressedDispatcher.onBackPressed() }
            settle("the viewer closes, and the page is still there") { model.live == null && showsText(add) }
        }
    }

    @Test
    fun backAfterARotationIsTheViewersAndThePageUnderItStays() {
        val intent = Intent(ApplicationProvider.getApplicationContext(), MainActivity::class.java)
            .putExtra(DebugLaunch.EXTRA_HUB, "default").putExtra(DebugLaunch.EXTRA_ELEMENTS, "handoff")
        ActivityScenario.launch<MainActivity>(intent).use { activity ->
            activity.onActivity { model = it.app.model }
            settle("the tabs") { model.active?.moduleTabs != null }
            activity.onActivity { model.tab = AppTab.Module("school") }
            settle("the tab") { shows("row.vault.paired") }
            compose.onNode(hasTestTag("row.vault.paired")).performScrollTo().performClick()
            settle("the row's page") { showsText("Browser key") }
            activity.onActivity { model.launch { model.openLive("school", FakeHub.LIVE_HANDOFF, "Browser") } }
            settle("the viewer") { shows("live.done") }

            activity.recreate()
            settle("the viewer again") { shows("live.done") }
            activity.onActivity { model.live!!.showKeyboard() }
            settle("the keyboard's row") { shows("live.keys.hide") }
            activity.onActivity { it.onBackPressedDispatcher.onBackPressed() }
            settle("one step: the keyboard") { model.live?.keyboard == false }
            activity.onActivity { it.onBackPressedDispatcher.onBackPressed() }
            settle("the viewer closes") { model.live == null }
            assertNull(model.live)
            settle("the page is still there") { showsText("Browser key") }
            assertTrue(!shows("row.vault.paired"))
        }
    }
}
