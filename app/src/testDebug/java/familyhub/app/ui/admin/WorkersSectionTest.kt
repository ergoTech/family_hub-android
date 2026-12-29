package familyhub.app.ui.admin

import android.content.Context
import androidx.annotation.StringRes
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.test.SemanticsNodeInteraction
import androidx.compose.ui.test.assertHasClickAction
import androidx.compose.ui.test.assertHasNoClickAction
import androidx.compose.ui.test.assertIsEnabled
import androidx.compose.ui.test.assertIsNotEnabled
import androidx.compose.ui.test.assertIsSelected
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.test.core.app.ApplicationProvider
import familyhub.app.R
import familyhub.app.model.AppModel
import familyhub.app.model.FakeAppEnvironment
import familyhub.app.theme.FamilyHubTheme
import familyhub.app.ui.AppRoot
import familyhub.app.ui.offTheBar
import familyhub.fakehub.FakeHub
import familyhub.hubkit.client.HubApi
import familyhub.hubkit.client.HubError
import familyhub.hubkit.client.HubErrorCode
import familyhub.hubkit.models.AdminWorkers
import kotlinx.coroutines.MainScope
import kotlinx.coroutines.cancel
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import java.time.Instant

/** The sessions of a module on its page, through the whole app on a `FakeHub`. */
@RunWith(RobolectricTestRunner::class)
@Config(qualifiers = "w360dp-h2000dp-xhdpi")
class WorkersSectionTest {
    @get:Rule
    val compose = createComposeRule()

    private val scope = MainScope()
    private val context: Context = ApplicationProvider.getApplicationContext()
    // Far ahead: the page takes a hold for past by the real time.
    private val clock = Instant.parse("2126-12-22T11:20:00Z")
    private val fake = FakeHub(stepUpFresh = true, now = { clock })
    private val asked = mutableListOf<String>()
    private var missing = false

    private val model = AppModel(
        FakeAppEnvironment(
            listOf(fake),
            language = { "en" },
            client = { hub ->
                object : HubApi by hub {
                    override suspend fun adminWorkers(moduleId: String): AdminWorkers {
                        asked += moduleId
                        if (missing) throw HubError(HubErrorCode.NotFound, 404, "no such route")
                        return hub.adminWorkers(moduleId)
                    }
                }
            },
        ),
        scope,
    )

    @After
    fun tearDown() = scope.cancel()

    private fun text(@StringRes id: Int, vararg args: Any) = context.getString(id, *args)

    private fun open(module: String = "Diary") {
        compose.setContent { FamilyHubTheme(darkTheme = false) { AppRoot(model) } }
        compose.runOnUiThread { model.start() }
        compose.waitForIdle()
        compose.onNodeWithText(text(R.string.tab_admin)).performClick()
        compose.waitForIdle()
        compose.onNode(offTheBar(module)).performScrollTo().performClick()
        compose.waitForIdle()
    }

    private fun tap(label: String) {
        compose.onNodeWithText(label).performScrollTo().performClick()
        compose.waitForIdle()
    }

    private fun SemanticsNodeInteraction.clickLabel() =
        fetchSemanticsNode().config[SemanticsActions.OnClick].label

    @Test
    fun aModuleWithoutWorkersIsNeitherAskedNorShown() {
        fake.offerWorkers(running = true)
        open("Photo Album")
        compose.onNodeWithText(text(R.string.module_source)).assertExists()
        compose.onNodeWithText(text(R.string.sessions_limit_row)).assertDoesNotExist()
        assertEquals(emptyList<String>(), asked)
    }

    @Test
    fun aHubWithoutTheRouteShowsNoSectionAndNoError() {
        fake.offerWorkers(running = true)
        missing = true
        open()
        assertEquals(listOf("school"), asked)
        compose.onNodeWithText(text(R.string.sessions_limit_row)).assertDoesNotExist()
        compose.onNodeWithText(text(R.string.error_title)).assertDoesNotExist()
        compose.onNodeWithText(text(R.string.module_manage)).assertExists()
    }

    @Test
    fun noSessionsSaysSo() {
        fake.offerWorkers(running = false)
        open()
        compose.onNodeWithText(text(R.string.sessions_header)).assertExists()
        compose.onNodeWithText(text(R.string.sessions_empty)).assertExists()
        compose.onNodeWithText(text(R.string.sessions_upto, 3)).assertExists()
    }

    @Test
    fun aRowSaysWhoSinceWhenAndTheHoldAndTalkBackHearsItsAction() {
        fake.offerWorkers(running = true)
        open()
        compose.onNodeWithText(context.resources.getQuantityString(R.plurals.sessions_header_running, 2, 2)).assertExists()
        // 11:10 UTC is 12:10 on the hub's clock, whatever the phone's zone.
        val alice = compose.onNodeWithText("Alice").performScrollTo()
        compose.onNodeWithText("Our Family\u00a0· since\u00a012:10\u00a0· stays open until\u00a013:00").assertExists()
        alice.assertHasClickAction()
        assertEquals(text(R.string.session_stop_label, "Alice"), alice.clickLabel())
        // A session that stops already takes no tap.
        compose.onNodeWithText("Dana").performScrollTo().assertHasNoClickAction()
    }

    @Test
    fun aStopIsAskedForFirstAndTheRowSaysStoppingAfterTheHubTookIt() {
        fake.offerWorkers(running = true)
        open()
        tap("Carlos")
        compose.onNodeWithText(text(R.string.session_stop_title, "Carlos")).assertExists()
        compose.onNodeWithText(text(R.string.common_cancel)).performClick()
        compose.waitForIdle()
        assertEquals(emptyList<String>(), fake.stoppedWorkers())

        tap("Carlos")
        compose.onNodeWithText(text(R.string.session_stop_button)).performClick()
        compose.waitForIdle()
        assertEquals(listOf("w-1123456789abcdef"), fake.stoppedWorkers())
        compose.onNodeWithText(text(R.string.session_stop_toast)).assertExists()
        compose.onNodeWithText("Carlos").assertHasNoClickAction()
        compose.onNodeWithText(context.resources.getQuantityString(R.plurals.sessions_header_running, 1, 1)).assertExists()
    }

    @Test
    fun aSessionThatIsGoneByTheAnswerShowsTheError() {
        fake.offerWorkers(running = true)
        open()
        tap("Carlos")
        fake.dropWorker("w-1123456789abcdef")
        compose.onNodeWithText(text(R.string.session_stop_button)).performClick()
        compose.waitForIdle()
        compose.onNodeWithText(text(R.string.error_title)).assertExists()
        compose.onNodeWithText(text(R.string.common_ok)).performClick()
        compose.waitForIdle()
        compose.onNodeWithText("Carlos").assertDoesNotExist()
        compose.onNodeWithText("Alice").assertExists()
    }

    @Test
    fun theSheetSavesAnotherNumberOnly() {
        fake.offerWorkers(running = true)
        open()
        tap(text(R.string.sessions_limit_row))
        compose.onNodeWithTag(MODULE_SHEET_BUTTON_TAG).assertIsNotEnabled()
        val one = context.resources.getQuantityString(R.plurals.sessions_count, 1, 1)
        compose.onNodeWithText(one).performClick()
        compose.waitForIdle()
        compose.onNodeWithText(one).assertIsSelected()
        compose.onNodeWithTag(MODULE_SHEET_BUTTON_TAG).assertIsEnabled().performClick()
        compose.waitForIdle()
        compose.onNodeWithTag(MODULE_SHEET_BUTTON_TAG).assertDoesNotExist()
        compose.onNodeWithText(text(R.string.sessions_upto, 1)).assertExists()
        // The two sessions above the new limit run on.
        compose.onNodeWithText(context.resources.getQuantityString(R.plurals.sessions_header_running, 2, 2)).assertExists()
    }
}
