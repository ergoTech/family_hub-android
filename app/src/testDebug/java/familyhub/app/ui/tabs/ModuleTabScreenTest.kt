package familyhub.app.ui.tabs

import android.content.Context
import androidx.annotation.StringRes
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.onRoot
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performTouchInput
import androidx.compose.ui.test.swipeRight
import androidx.compose.ui.test.swipeLeft
import androidx.compose.ui.test.longClick
import androidx.compose.ui.test.printToString
import androidx.test.core.app.ApplicationProvider
import familyhub.app.R
import familyhub.app.model.AppModel
import familyhub.app.model.FakeAppEnvironment
import familyhub.app.theme.FamilyHubTheme
import familyhub.app.ui.AppRoot
import familyhub.fakehub.FakeHub
import familyhub.hubkit.tabs.TabActionRequest
import kotlinx.coroutines.MainScope
import kotlinx.coroutines.cancel
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config

/**
 * A module's tab on screen, through the whole app on a `FakeHub` (the school diary, the leftmost tab, so the one that
 * opens): sections, badges, the header's actions, a row's menu with its confirm question, and a link's host. The iPhone
 * app has no UI test of it: these are Android's own.
 */
@RunWith(RobolectricTestRunner::class)
@Config(qualifiers = "w360dp-h1800dp-xhdpi")
class ModuleTabScreenTest {
    @get:Rule
    val compose = createComposeRule()

    private val scope = MainScope()
    private val context: Context = ApplicationProvider.getApplicationContext()
    private lateinit var fake: FakeHub

    @After
    fun tearDown() = scope.cancel()

    private fun text(@StringRes id: Int, vararg args: Any) = context.getString(id, *args)

    private fun open() {
        fake = FakeHub(stepUpFresh = true)
        val model = AppModel(FakeAppEnvironment(listOf(fake), language = { "en" }), scope)
        compose.setContent { FamilyHubTheme(darkTheme = false) { AppRoot(model) } }
        compose.runOnUiThread { model.start() }
        compose.waitForIdle()
    }

    /** Frames, with the looper let go, until [label] is shown (at most five seconds): the hub answers off the UI thread. */
    private fun settleUntil(label: String) {
        val end = System.currentTimeMillis() + 5_000
        while (System.currentTimeMillis() < end) {
            compose.mainClock.advanceTimeByFrame()
            shadowOf(android.os.Looper.getMainLooper()).idle()
            if (compose.onAllNodesWithText(label).fetchSemanticsNodes().isNotEmpty()) return
            Thread.sleep(20)
        }
        throw AssertionError("\"$label\" never showed up. On screen:\n" + compose.onRoot().printToString(maxDepth = 12))
    }

    @Test
    fun theTabShowsItsSectionsRowsBadgesAndHeaderActions() {
        open()

        settleUntil("Математика")
        compose.onNodeWithText("Сегодня").assertExists()
        compose.onNodeWithText("Новые оценки").assertExists()
        compose.onNodeWithText("Замена").assertExists()
        compose.onNodeWithText("Оценки за последнюю неделю.").assertExists()
        // At most two header actions, both open a form (a later task draws them).
        compose.onNodeWithText("Add a note").assertExists()
        compose.onNodeWithText("Portal login").assertExists()
    }

    @Test
    fun aFormActionSaysItsFormComesLater() {
        open()
        settleUntil("Add a note")

        compose.onNodeWithText("Add a note").performClick()
        compose.waitForIdle()

        compose.onNodeWithText(text(R.string.ios_placeholder_text)).assertExists()
    }

    @Test
    fun aLongPressOpensTheRowsActionsAndADestructiveOneAsksFirst() {
        open()
        settleUntil("Родительское собрание")

        compose.onNodeWithText("Родительское собрание").performTouchInput { longClick() }
        compose.waitForIdle()
        compose.onNodeWithText("Прочитано").assertExists()
        compose.onNodeWithText("Удалить").performClick()
        compose.waitForIdle()
        // The question first; nothing reached the hub yet.
        compose.onNodeWithText("Удалить сообщение?").assertExists()
        assertTrue(fake.receivedTabActions().isEmpty())

        compose.onNodeWithText("Удалить").performClick()
        val end = System.currentTimeMillis() + 5_000
        while (fake.receivedTabActions().isEmpty() && System.currentTimeMillis() < end) {
            compose.mainClock.advanceTimeByFrame()
            shadowOf(android.os.Looper.getMainLooper()).idle()
            Thread.sleep(20)
        }
        compose.waitForIdle()

        assertEquals(listOf(TabActionRequest("messages", "m1", "delete")), fake.receivedTabActions())
        compose.onNodeWithText("Родительское собрание").assertDoesNotExist()
    }

    @Test
    fun cancellingTheQuestionSendsNothing() {
        open()
        settleUntil("Родительское собрание")

        compose.onNodeWithText("Родительское собрание").performTouchInput { longClick() }
        compose.waitForIdle()
        compose.onNodeWithText("Удалить").performClick()
        compose.waitForIdle()
        compose.onNodeWithText(text(R.string.common_cancel)).performClick()
        compose.waitForIdle()

        assertTrue(fake.receivedTabActions().isEmpty())
        compose.onNodeWithText("Родительское собрание").assertExists()
    }

    private fun waitForActions(count: Int) {
        val end = System.currentTimeMillis() + 5_000
        while (fake.receivedTabActions().size < count && System.currentTimeMillis() < end) {
            compose.mainClock.advanceTimeByFrame()
            shadowOf(android.os.Looper.getMainLooper()).idle()
            Thread.sleep(20)
        }
        compose.waitForIdle()
    }

    /** One swipe is one action: the drag's frames and its release ask the state again and again. */
    @Test
    fun oneSwipeSendsTheRowsActionOnce() {
        open()
        settleUntil("Родительское собрание")

        compose.onNodeWithText("Родительское собрание").performTouchInput { swipeRight() }
        waitForActions(1)
        // Let any second send show up.
        repeat(20) {
            compose.mainClock.advanceTimeByFrame()
            shadowOf(android.os.Looper.getMainLooper()).idle()
            Thread.sleep(10)
        }

        assertEquals(listOf(TabActionRequest("messages", "m1", "read")), fake.receivedTabActions())
        compose.onNodeWithText("Родительское собрание").assertExists()
    }

    /** A destructive swipe from the end asks first, and the row springs back. */
    @Test
    fun aDestructiveSwipeAsksBeforeItSends() {
        open()
        settleUntil("Родительское собрание")

        compose.onNodeWithText("Родительское собрание").performTouchInput { swipeLeft() }
        compose.waitForIdle()

        compose.onNodeWithText("Удалить сообщение?").assertExists()
        assertTrue(fake.receivedTabActions().isEmpty())
    }

    /** After a row went away the rows below move up: a swipe acts on the row now under the finger. */
    @Test
    fun aSwipeActsOnTheRowNowOnScreen() {
        open()
        settleUntil("Родительское собрание")
        compose.onNodeWithText("Родительское собрание").performTouchInput { longClick() }
        compose.waitForIdle()
        compose.onNodeWithText("Удалить").performClick()
        compose.waitForIdle()
        compose.onNodeWithText("Удалить").performClick()
        waitForActions(1)
        compose.onNodeWithText("Родительское собрание").assertDoesNotExist()

        compose.onNodeWithText("Экскурсия в музей").performTouchInput { swipeRight() }
        waitForActions(2)

        assertEquals(
            listOf(TabActionRequest("messages", "m1", "delete"), TabActionRequest("messages", "m2", "archive")),
            fake.receivedTabActions(),
        )
    }

    @Test
    fun aRowsLinkShowsItsHostBeforeOpening() {
        open()
        settleUntil("Экскурсия в музей")

        compose.onNodeWithText("Экскурсия в музей").performClick()
        compose.waitForIdle()

        compose.onNodeWithText(text(R.string.ios_tabs_link_message, "school.example.org")).assertExists()
        compose.onNodeWithText(text(R.string.common_cancel)).performClick()
        compose.waitForIdle()
        compose.onNodeWithText(text(R.string.ios_tabs_link_title)).assertDoesNotExist()
    }
}
