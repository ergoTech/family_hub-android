package familyhub.app.ui.admin

import android.content.Context
import androidx.annotation.StringRes
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.test.core.app.ApplicationProvider
import familyhub.app.R
import familyhub.app.model.AppModel
import familyhub.app.model.FakeAppEnvironment
import familyhub.app.theme.FamilyHubTheme
import familyhub.app.ui.AppRoot
import familyhub.fakehub.FakeHub
import familyhub.fakehub.Scenario
import familyhub.hubkit.client.HubApi
import familyhub.hubkit.models.AdminModule
import familyhub.hubkit.models.ModuleAlert
import kotlinx.coroutines.MainScope
import kotlinx.coroutines.cancel
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import java.util.concurrent.atomic.AtomicInteger

/**
 * A1, the Admin tab's root, through the whole app on a `FakeHub`: the lists it shows, the page a row opens, the 403 that
 * shows «No access», and the reads every minute while the tab is on the front. The iPhone app has no UI test of A1: these
 * are Android's own.
 */
@RunWith(RobolectricTestRunner::class)
@Config(qualifiers = "w360dp-h1400dp-xhdpi")
class AdminTabTest {
    @get:Rule
    val compose = createComposeRule()

    private val scope = MainScope()
    private val context: Context = ApplicationProvider.getApplicationContext()

    @After
    fun tearDown() = scope.cancel()

    private fun text(@StringRes id: Int, vararg args: Any) = context.getString(id, *args)

    /** The reads of the modules and the alerts the hub answered. */
    private class Reads {
        val modules = AtomicInteger()
        val alerts = AtomicInteger()
    }

    private fun open(
        scenario: Scenario = Scenario.Default,
        conditions: FakeHub.Conditions = FakeHub.Conditions(),
        reads: Reads = Reads(),
        tab: Boolean = true,
    ) {
        val fake = FakeHub(scenario, conditions)
        val env = FakeAppEnvironment(
            listOf(fake),
            language = { "en" },
            client = { hub ->
                object : HubApi by hub {
                    override suspend fun adminModules(): List<AdminModule> = hub.adminModules().also { reads.modules.incrementAndGet() }

                    override suspend fun alerts(): List<ModuleAlert> = hub.alerts().also { reads.alerts.incrementAndGet() }
                }
            },
        )
        val model = AppModel(env, scope)
        compose.setContent { FamilyHubTheme(darkTheme = false) { AppRoot(model) } }
        compose.runOnUiThread { model.start() }
        compose.waitForIdle()
        if (tab) {
            compose.onNodeWithText(text(R.string.tab_admin)).performClick()
            compose.waitForIdle()
        }
    }

    private fun assertShown(label: String) = compose.onNodeWithText(label).assertExists()

    @Test
    fun theRootShowsTheFamiliesTheModulesAndTheSystemRows() {
        open()

        assertShown(text(R.string.admin_families))
        assertShown("Наша семья")
        assertShown("Ковальские")
        assertShown("Новаки")
        assertShown(text(R.string.admin_family_create))
        for (name in listOf("Школьный дневник", "Фотоальбом")) compose.onNodeWithText(name).performScrollTo().assertExists()
        compose.onNodeWithText(text(R.string.admin_modules_install)).performScrollTo().assertExists()
        compose.onNodeWithText(text(R.string.admin_kept)).performScrollTo().assertExists()
        compose.onNodeWithText("weather").performScrollTo().assertExists()
        compose.onNodeWithText(text(R.string.alerts_title)).performScrollTo().assertExists()
        compose.onNodeWithText(text(R.string.allowlist_title)).performScrollTo().assertExists()
    }

    @Test
    fun aModuleRowOpensItsPage() {
        open()

        compose.onNodeWithText("Школьный дневник").performScrollTo().performClick()
        compose.waitForIdle()
        // The module's page is T4.4's: until then a page under the module's name.
        assertShown("Школьный дневник")
        assertShown(text(R.string.ios_placeholder_text))
        compose.onNodeWithText(text(R.string.admin_families)).assertDoesNotExist()
    }

    @Test
    fun aTroubledModuleShowsItsAlert() {
        open(Scenario.Trouble)

        compose.onNodeWithText(text(R.string.module_state_failed), substring = true).performScrollTo().assertExists()
        compose.onNodeWithText(text(R.string.alerts_title)).performScrollTo().assertExists()
    }

    @Test
    fun aHubThatForbidsTheRoutesShowsNoAccess() {
        open(conditions = FakeHub.Conditions(noAccess = true))

        assertShown(text(R.string.noaccess_title))
        assertShown(text(R.string.noaccess_text))
        compose.onNodeWithText(text(R.string.common_home)).performClick()
        compose.waitForIdle()
        compose.onNodeWithText(text(R.string.noaccess_title)).assertDoesNotExist()
    }

    @Test
    fun theModulesAndTheAlertsAreReadEveryMinuteWhileTheTabIsOnTheFront() {
        val reads = Reads()
        open(reads = reads)
        compose.mainClock.autoAdvance = false
        compose.mainClock.advanceTimeBy(1_000)
        compose.waitForIdle()
        val before = reads.modules.get()
        val alertsBefore = reads.alerts.get()
        assertTrue("the root read at once", before >= 1)

        compose.mainClock.advanceTimeBy(30_000)
        compose.waitForIdle()
        assertEquals("not before the minute", before, reads.modules.get())

        compose.mainClock.advanceTimeBy(31_000)
        compose.waitForIdle()
        assertTrue("the minute read the modules again", reads.modules.get() > before)
        assertTrue("and the alerts", reads.alerts.get() > alertsBefore)
    }
}
