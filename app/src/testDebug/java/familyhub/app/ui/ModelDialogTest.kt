package familyhub.app.ui

import android.content.Context
import androidx.annotation.StringRes
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.test.core.app.ApplicationProvider
import familyhub.app.R
import familyhub.app.model.AppModel
import familyhub.app.model.FakeAppEnvironment
import familyhub.app.model.HubState
import familyhub.app.model.ScriptedEnvironment
import familyhub.app.model.ScriptedHub
import familyhub.app.theme.FamilyHubTheme
import familyhub.fakehub.FakeHub
import kotlinx.coroutines.MainScope
import kotlinx.coroutines.cancel
import kotlinx.coroutines.launch
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner

/** The model's dialogs (the step-up's alerts, the account chooser) and the expired session's capsule, on screen. */
@RunWith(RobolectricTestRunner::class)
class ModelDialogTest {
    @get:Rule
    val compose = createComposeRule()

    private val scope = MainScope()

    @After
    fun tearDown() = scope.cancel()

    private fun show(model: AppModel): AppModel {
        compose.setContent { FamilyHubTheme(darkTheme = false) { AppRoot(model) } }
        compose.runOnUiThread { model.start() }
        compose.waitForIdle()
        return model
    }

    @Test
    fun anAlertShowsItsWordsAndOkClosesIt() {
        val model = show(AppModel(ScriptedEnvironment(ScriptedHub()), scope))

        compose.runOnUiThread { model.alert(R.string.error_title, R.string.stepup_failed) }

        compose.onNodeWithText(text(R.string.error_title)).assertExists()
        compose.onNodeWithText(text(R.string.stepup_failed)).assertExists()
        compose.onNodeWithText(text(R.string.common_ok)).performClick()
        compose.waitForIdle()
        assertNull(model.dialog)
        compose.onNodeWithText(text(R.string.stepup_failed)).assertDoesNotExist()
    }

    @Test
    fun theAccountChooserAnswersTheTappedPerson() {
        val model = show(AppModel(ScriptedEnvironment(ScriptedHub()), scope))

        var answer: Int? = -1
        compose.runOnUiThread { scope.launch { answer = model.choose(R.string.ios_login_choose, listOf("Алиса", "Боб")) } }
        compose.waitForIdle()

        compose.onNodeWithText(text(R.string.ios_login_choose)).assertExists()
        compose.onNodeWithText("Боб").performClick()
        compose.waitForIdle()
        assertEquals(1, answer)
        assertNull(model.dialog)
    }

    @Test
    fun cancellingTheAccountChooserAnswersNobody() {
        val model = show(AppModel(ScriptedEnvironment(ScriptedHub()), scope))

        var answer: Int? = -1
        compose.runOnUiThread { scope.launch { answer = model.choose(R.string.ios_login_choose, listOf("Алиса", "Боб")) } }
        compose.waitForIdle()

        compose.onNodeWithText(text(R.string.common_cancel)).performClick()
        compose.waitForIdle()
        assertNull(answer)
        assertNull(model.dialog)
    }

    /** The session ended and this device holds no key to sign in again: the sign-in, under the capsule. */
    @Test
    fun anExpiredSessionShowsTheCapsuleOverTheSignIn() {
        val fake = FakeHub(stepUpFresh = true)
        val model = show(AppModel(FakeAppEnvironment(listOf(fake), language = { "en" }), scope))
        val hub = model.active!!
        assertEquals(HubState.Ready, hub.state)

        fake.endSession()
        compose.runOnUiThread { scope.launch { runCatching { hub.call { it.me() } } } }
        compose.waitForIdle()

        assertEquals(HubState.SignedOut(expired = true), hub.state)
        compose.onNodeWithText(text(R.string.session_expired)).assertExists()
        compose.onNodeWithText(text(R.string.login_button)).assertExists()
    }

    private fun text(@StringRes id: Int, vararg args: Any) =
        ApplicationProvider.getApplicationContext<Context>().getString(id, *args)
}
