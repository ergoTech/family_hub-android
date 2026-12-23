package familyhub.app.ui.tabs

import android.content.Context
import androidx.annotation.StringRes
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.onRoot
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performTouchInput
import androidx.core.view.WindowCompat
import androidx.compose.ui.test.swipeRight
import androidx.compose.ui.test.swipeLeft
import androidx.compose.ui.test.longClick
import androidx.compose.ui.test.printToString
import androidx.test.core.app.ApplicationProvider
import androidx.compose.ui.test.assertIsEnabled
import androidx.compose.ui.test.assertIsNotEnabled
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.test.performTextInput
import androidx.compose.ui.test.performTextReplacement
import familyhub.hubkit.models.LocalizedText
import familyhub.hubkit.models.SetupFieldType
import familyhub.hubkit.tabs.FormField
import familyhub.hubkit.tabs.FormOption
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
import org.robolectric.shadows.ShadowDialog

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
        // At most two header actions, both open a form.
        compose.onNodeWithText("Add a note").assertExists()
        compose.onNodeWithText("Portal login").assertExists()
    }

    private fun openNoteForm() {
        open()
        settleUntil("Add a note")
        compose.onNodeWithText("Add a note").performClick()
        settleUntil("New note")
    }

    @Test
    fun aFormActionOpensItsFormAndTheSubmitAddsTheRow() {
        openNoteForm()
        compose.onNodeWithText("A note for the family, with a reminder if you like.").assertExists()
        compose.onNodeWithText("Leave it empty for a note without a reminder.").assertExists()
        compose.onNodeWithTag("form.submit").assertIsNotEnabled()

        compose.onNodeWithTag("field.text").performTextInput("Bring the slip")
        compose.onNodeWithTag("form.submit").assertIsEnabled().performClick()

        settleUntil("Note added")
        compose.onNodeWithText("Bring the slip").assertExists()
        compose.onNodeWithText("New note").assertDoesNotExist()
        assertEquals("Bring the slip", fake.receivedForms().single().request.values["text"])
    }

    /** The form's dialog is a window of its own: on the light theme its status bar icons are dark. */
    @Test
    fun theFormsWindowDrawsDarkSystemBarIconsOnTheLightTheme() {
        openNoteForm()

        val window = ShadowDialog.getLatestDialog().window!!
        val bars = WindowCompat.getInsetsController(window, window.decorView)
        assertTrue(bars.isAppearanceLightStatusBars)
        assertTrue(bars.isAppearanceLightNavigationBars)
    }

    @Test
    fun closingAFormWithTypedTextAsksFirst() {
        openNoteForm()
        compose.onNodeWithTag("field.text").performTextInput("x")

        compose.onNodeWithTag("form.close").performClick()
        compose.onNodeWithText(text(R.string.android_form_discard_title)).assertExists()
        compose.onNodeWithText(text(R.string.android_form_keep_editing)).performClick()
        compose.onNodeWithText("New note").assertExists()

        compose.onNodeWithTag("form.close").performClick()
        compose.onNodeWithText(text(R.string.android_form_discard)).performClick()
        compose.waitForIdle()
        compose.onNodeWithText("New note").assertDoesNotExist()
        assertTrue(fake.receivedForms().isEmpty())
    }

    @Test
    fun aRefusalIsShownAtItsField() {
        open()
        settleUntil("Portal login")
        compose.onNodeWithText("Portal login").performClick()
        settleUntil("Only the diary service can read the password.")

        compose.onNodeWithTag("field.site").performTextReplacement("http://school.example.org")
        compose.onNodeWithTag("field.login").performTextInput("bella")
        compose.onNodeWithTag("field.password").performTextInput("secret")
        compose.onNodeWithTag("form.submit").performClick()

        settleUntil("That is not a web address.")
    }

    @Test
    fun aFormOfTheNewTypesDrawsThemAndSendsWhatWasPicked() {
        open()
        fun add(field: FormField) = fake.addFormField("school", "note", field)
        fun label(value: String) = LocalizedText(mapOf("en" to value))
        add(FormField("body", label("Details"), SetupFieldType.Textarea))
        add(FormField("kind", label("Kind"), SetupFieldType.Choice, options = listOf(FormOption("a", "Task"), FormOption("b", "Event"))))
        add(
            FormField(
                "room", label("Room"), SetupFieldType.Choice,
                options = listOf("r1", "r2", "r3", "r4").map { FormOption(it, "Room $it") },
            ),
        )
        add(FormField("who", label("For whom"), SetupFieldType.People, options = listOf(FormOption("p1", "Alice"), FormOption("p2", "Bob"))))
        settleUntil("Add a note")
        compose.onNodeWithText("Add a note").performClick()
        settleUntil("New note")

        compose.onNodeWithTag("field.text").performTextInput("x")
        compose.onNodeWithText("Event").performClick()
        compose.onNodeWithTag("field.room").performScrollTo().performClick()
        compose.onNodeWithText("Room r3").performClick()
        compose.onNodeWithTag("people.who.p2").performScrollTo().performClick()
        compose.onNodeWithTag("form.submit").performClick()

        settleUntil("Note added")
        val sent = fake.receivedForms().single().request.values
        assertEquals("b", sent["kind"])
        assertEquals("r3", sent["room"])
        assertEquals("p2", sent["who"])
        assertEquals("", sent["body"])
    }

    @Test
    fun aFormSealedToTheDeviceSendsToTheIPhone() {
        open()
        fake.addFormField(
            "school", "portal_login",
            FormField("password", LocalizedText(mapOf("en" to "Password")), SetupFieldType.Sealed, seal = "device"),
        )
        settleUntil("Portal login")
        compose.onNodeWithText("Portal login").performClick()
        settleUntil(text(R.string.android_form_iphone_title))

        compose.onNodeWithTag("form.submit").assertDoesNotExist()
        compose.onNodeWithTag("field.password").assertDoesNotExist()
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
