package familyhub.app.ui.admin

import android.content.Context
import androidx.annotation.StringRes
import androidx.compose.ui.test.assertIsNotEnabled
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.test.performTextInput
import androidx.test.core.app.ApplicationProvider
import familyhub.app.R
import familyhub.app.model.ActiveHub
import familyhub.app.model.AdminStore
import familyhub.app.model.AppModel
import familyhub.app.model.FakeAppEnvironment
import familyhub.app.theme.FamilyHubTheme
import familyhub.app.ui.AppRoot
import familyhub.fakehub.FakeHub
import familyhub.hubkit.client.HubApi
import familyhub.hubkit.models.DeployerJob
import kotlinx.coroutines.MainScope
import kotlinx.coroutines.cancel
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import java.time.Instant
import java.util.concurrent.atomic.AtomicInteger

/**
 * A5 and A10 through the whole app on a `FakeHub`: install a module from A1, watch the job read every second, and the
 * job's sheet. The iPhone app has no UI test of these: they are Android's own.
 */
@RunWith(RobolectricTestRunner::class)
@Config(qualifiers = "w360dp-h1600dp-xhdpi")
class DeployScreenTest {
    @get:Rule
    val compose = createComposeRule()

    private val scope = MainScope()
    private val context: Context = ApplicationProvider.getApplicationContext()

    @Volatile
    private var clock: Instant = Instant.parse("2026-12-12T12:00:00Z")
    private val jobReads = AtomicInteger()

    private val fake = FakeHub(stepUpFresh = true, now = { clock })
    private val env = FakeAppEnvironment(
        listOf(fake),
        language = { "en" },
        client = { hub ->
            object : HubApi by hub {
                override suspend fun job(id: String): DeployerJob = hub.job(id).also { jobReads.incrementAndGet() }
            }
        },
    )
    private val model = AppModel(env, scope)

    @After
    fun tearDown() = scope.cancel()

    private fun text(@StringRes id: Int, vararg args: Any) = context.getString(id, *args)

    private fun openInstall() {
        compose.setContent { FamilyHubTheme(darkTheme = false) { AppRoot(model) } }
        compose.runOnUiThread { model.start() }
        compose.waitForIdle()
        compose.onNodeWithText(text(R.string.tab_admin)).performClick()
        compose.waitForIdle()
        compose.onNodeWithText(text(R.string.admin_modules_install)).performScrollTo().performClick()
        compose.waitForIdle()
    }

    private fun plan(repo: String) {
        compose.onNodeWithTag(DEPLOY_REPO_TAG).performTextInput(repo)
        compose.onNodeWithTag(DEPLOY_PRIMARY_TAG).performClick()
        compose.waitForIdle()
    }

    /**
     * Moves the frame clock, then draws what the app's scope changed meanwhile: it runs on the main looper, which
     * `waitForIdle` drains, and a clock that does not advance by itself draws no frame for it.
     */
    private fun advance(millis: Long) {
        compose.waitForIdle()
        compose.mainClock.advanceTimeBy(millis)
        compose.waitForIdle()
        compose.mainClock.advanceTimeByFrame()
        compose.waitForIdle()
    }

    @Test
    fun aNewModuleIsPlannedInstalledAndOpened() {
        openInstall()
        compose.onNodeWithTag(DEPLOY_PRIMARY_TAG).assertIsNotEnabled()

        plan("example/weather-mcp")
        compose.onNodeWithText("API_TOKEN").performScrollTo().performTextInput("secret")
        compose.mainClock.autoAdvance = false
        compose.onNodeWithTag(DEPLOY_PRIMARY_TAG).performClick()
        advance(100)

        compose.onNodeWithText(text(R.string.job_step_build)).assertExists()
        compose.onNodeWithTag(DEPLOY_PRIMARY_TAG).assertDoesNotExist()
        val before = jobReads.get()
        advance(3_100)
        assertTrue("read every second while the job runs", jobReads.get() - before in 3..4)

        clock = clock.plusSeconds(60)
        advance(1_100)
        compose.onNodeWithText(text(R.string.deploy_job_next)).assertExists()
        val ended = jobReads.get()
        advance(5_000)
        assertEquals("an ended job is not read again", ended, jobReads.get())

        compose.mainClock.autoAdvance = true
        compose.onNodeWithTag(DEPLOY_PRIMARY_TAG).performClick()
        compose.waitForIdle()
        // The module's page is T4.4's: until then a page under the module's name.
        compose.onNodeWithText(text(R.string.ios_placeholder_text)).assertExists()
    }

    @Test
    fun aRepoThatIsNotAllowedSaysHowToAllowItAndTheSourceCanBeChanged() {
        openInstall()
        plan("example/unknown-thing")

        compose.onNodeWithText(text(R.string.deploy_not_allowed_title)).assertExists()
        compose.onNodeWithText("deployer allow add github.com/example/unknown-thing@main", substring = true).assertExists()
        compose.onNodeWithText(text(R.string.deploy_edit)).performClick()
        compose.waitForIdle()
        compose.onNodeWithTag(DEPLOY_REPO_TAG).assertExists()
        compose.onNodeWithText("github.com/example/unknown-thing").assertExists()
    }

    @Test
    fun aFailedJobShowsItsLogAndCanBeTriedAgain() {
        openInstall()
        plan("example/broken-module")
        compose.mainClock.autoAdvance = false
        compose.onNodeWithTag(DEPLOY_PRIMARY_TAG).performClick()
        advance(100)
        clock = clock.plusSeconds(60)
        advance(1_100)

        compose.onNodeWithText("sandbox: the module failed its checks", substring = true).assertExists()
        compose.onNodeWithTag(JOB_LOG_TAG).performScrollTo().performClick()
        advance(100)
        compose.onNodeWithText("sandbox: the module failed its checks", substring = true).assertDoesNotExist()

        compose.mainClock.autoAdvance = true
        compose.onNodeWithTag(DEPLOY_PRIMARY_TAG).performClick()
        compose.waitForIdle()
        compose.onNodeWithText(text(R.string.deploy_inside)).assertExists()
    }

    @Test
    fun aJobsSheetComesWithDoneOnceItWorked() {
        model.start()
        compose.waitForIdle()
        val hub: ActiveHub = model.active!!
        val store = AdminStore(hub)
        val job = runBlocking { fake.stop("school") }
        var closed = 0
        compose.mainClock.autoAdvance = false
        compose.setContent {
            FamilyHubTheme(darkTheme = false) { JobSheet(hub, store, job, "School", close = { closed++ }) }
        }
        advance(1_000)
        compose.onNodeWithText(text(R.string.job_title_stop, "“School”")).assertExists()
        compose.onNodeWithText(text(R.string.common_done)).assertDoesNotExist()

        clock = clock.plusSeconds(60)
        advance(1_100)
        compose.onNodeWithText(text(R.string.job_done_stop, "“School”")).assertExists()
        compose.onNodeWithText(text(R.string.common_done)).performClick()
        advance(1_000)
        assertEquals(1, closed)
    }

    @Test
    fun aRemovalThatWorkedClosesItsSheetByItself() {
        model.start()
        compose.waitForIdle()
        val hub: ActiveHub = model.active!!
        val store = AdminStore(hub)
        val job = runBlocking { fake.removeModule("school", familyhub.hubkit.models.ModuleDataChoice.Keep, null)!! }
        clock = clock.plusSeconds(60)
        var closed = 0
        var removed = 0
        compose.setContent {
            FamilyHubTheme(darkTheme = false) {
                JobSheet(hub, store, job, "School", close = { closed++ }, onSucceeded = { removed++ })
            }
        }
        compose.waitForIdle()
        assertEquals(1, closed)
        assertEquals(1, removed)
    }
}
