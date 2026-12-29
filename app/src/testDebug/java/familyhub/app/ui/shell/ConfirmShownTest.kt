package familyhub.app.ui.shell

import android.content.Context
import android.view.WindowManager
import androidx.activity.ComponentActivity
import androidx.annotation.StringRes
import androidx.compose.ui.test.assertCountEquals
import androidx.compose.ui.test.junit4.v2.createAndroidComposeRule
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.lifecycle.Lifecycle
import androidx.test.core.app.ApplicationProvider
import familyhub.app.R
import familyhub.app.model.ConfirmPhone
import familyhub.app.model.ConfirmSheetModel
import familyhub.app.theme.FamilyHubTheme
import familyhub.app.ui.ConfirmSheet
import familyhub.fakehub.FakeConfirmKind
import familyhub.hubkit.confirm.ConfirmAnswerBody
import familyhub.hubkit.push.PushConfirmRef
import familyhub.hubkit.push.PushPublicApi
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.cancel
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.shadows.ShadowDialog

/**
 * The values of a `show` confirmation on the screen: in a secure window, gone once the app leaves the front, and never on
 * the screen of an app that left it while they were on their way.
 */
@RunWith(RobolectricTestRunner::class)
@Config(qualifiers = "w360dp-h1000dp-xhdpi")
class ConfirmShownTest {
    @get:Rule
    val compose = createAndroidComposeRule<ComponentActivity>()

    private val scope = CoroutineScope(Job() + Dispatchers.Unconfined)

    /** The hub's reply to an answer waits for it. */
    private var hold: CompletableDeferred<Unit>? = null
    private val app = ConfirmPhone(
        public = { fake ->
            object : PushPublicApi by fake {
                override suspend fun answerConfirmation(ref: PushConfirmRef, answer: ConfirmAnswerBody) {
                    hold?.await()
                    fake.answerConfirmation(ref, answer)
                }
            }
        },
    )

    @After
    fun tearDown() {
        scope.cancel()
        app.close()
    }

    @Test
    fun theValuesAreInASecureWindowAndGoneOnceTheAppIsPaused() {
        open(FakeConfirmKind.SHOW)
        assertEquals("from the start", true, secure())
        approve()
        compose.onNodeWithText(PASSWORD).assertExists()

        move(Lifecycle.State.STARTED)
        move(Lifecycle.State.RESUMED)

        noValues()
        compose.onNodeWithText(text(R.string.confirm_done_approved)).assertExists()
    }

    @Test
    fun valuesThatComeToAPausedAppAreNotShown() {
        val reply = CompletableDeferred<Unit>().also { hold = it }
        open(FakeConfirmKind.SHOW)
        approve()
        move(Lifecycle.State.STARTED)
        reply.complete(Unit)
        move(Lifecycle.State.RESUMED)

        noValues()
        compose.onNodeWithText(text(R.string.confirm_done_approved)).assertExists()
    }

    @Test
    fun anAppThatIsBackBeforeTheValuesComeShowsThem() {
        val reply = CompletableDeferred<Unit>().also { hold = it }
        open(FakeConfirmKind.SHOW)
        approve()
        move(Lifecycle.State.STARTED)
        move(Lifecycle.State.RESUMED)
        noValues()
        reply.complete(Unit)
        compose.waitForIdle()

        compose.onNodeWithText(PASSWORD).assertExists()
    }

    @Test
    fun aRequestThatShowsNoValuesIsNotSecured() {
        open(FakeConfirmKind.PLAIN)
        assertEquals(false, secure())
    }

    private fun open(kind: FakeConfirmKind) {
        val sheet: ConfirmSheetModel = runBlocking { app.ask(kind) }
        compose.setContent {
            FamilyHubTheme(darkTheme = false) { ConfirmSheet(sheet, launch = { work -> scope.launch { work() } }, close = {}) }
        }
        compose.waitForIdle()
    }

    private fun approve() {
        compose.onNodeWithText(text(R.string.confirm_approve)).performClick()
        compose.waitForIdle()
    }

    private fun move(state: Lifecycle.State) {
        compose.activityRule.scenario.moveToState(state)
        compose.waitForIdle()
    }

    private fun noValues() = compose.onAllNodesWithText(PASSWORD).assertCountEquals(0)

    /** The sheet's own window. */
    private fun secure(): Boolean =
        ShadowDialog.getLatestDialog().window!!.attributes.flags and WindowManager.LayoutParams.FLAG_SECURE != 0

    private fun text(@StringRes id: Int): String = ApplicationProvider.getApplicationContext<Context>().getString(id)

    private companion object {
        const val PASSWORD = "correct horse battery staple"
    }
}
