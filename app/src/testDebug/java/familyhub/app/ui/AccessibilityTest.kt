package familyhub.app.ui

import android.content.Context
import androidx.annotation.StringRes
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.material3.Surface
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.test.hasClickAction
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.onRoot
import androidx.compose.ui.test.performClick
import androidx.test.core.app.ApplicationProvider
import com.github.takahirom.roborazzi.ExperimentalRoborazziApi
import com.github.takahirom.roborazzi.RoborazziATFAccessibilityCheckOptions
import com.github.takahirom.roborazzi.RoborazziATFAccessibilityChecker
import com.github.takahirom.roborazzi.checkRoboAccessibility
import com.google.android.apps.common.testing.accessibility.framework.AccessibilityCheckPreset
import familyhub.app.R
import familyhub.app.model.AppModel
import familyhub.app.model.ChatGPTSheetModel
import familyhub.app.model.FakeAppEnvironment
import familyhub.app.model.FamilyApp
import familyhub.app.theme.FamilyHubTheme
import familyhub.app.ui.services.ChatGPTSteps
import familyhub.app.ui.tabs.ModuleTabScreen
import familyhub.app.ui.tabs.RowPageScreen
import familyhub.app.ui.tabs.SectionPageScreen
import familyhub.fakehub.FakeHub
import familyhub.fakehub.Scenario
import kotlinx.coroutines.MainScope
import kotlinx.coroutines.cancel
import org.junit.After
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

/**
 * Google's Accessibility Test Framework over O1, F1, C1 and the page of the "all in one" connector, the whole app on a
 * `FakeHub`, over what ChatGPT's sheet holds, and over a module's tab, a row's page and a section's page: no finding,
 * warnings included.
 */
@OptIn(ExperimentalRoborazziApi::class)
@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(qualifiers = "w360dp-h1800dp-xhdpi")
class AccessibilityTest {
    @get:Rule
    val compose = createComposeRule()

    private val scope = MainScope()
    private val context: Context = ApplicationProvider.getApplicationContext()

    @After
    fun tearDown() = scope.cancel()

    @Test
    fun welcomeLight() = welcome(darkTheme = false)

    @Test
    fun welcomeDark() = welcome(darkTheme = true)

    @Test
    fun familyLight() = family(darkTheme = false)

    @Test
    fun familyDark() = family(darkTheme = true)

    @Test
    fun servicesLight() = services(darkTheme = false)

    @Test
    fun servicesDark() = services(darkTheme = true)

    @Test
    fun chatGPTSheetLight() = chatGPTSheet(darkTheme = false)

    @Test
    fun chatGPTSheetDark() = chatGPTSheet(darkTheme = true)

    @Test
    @Config(qualifiers = "+h1600dp")
    fun moduleTabLight() = moduleTab(darkTheme = false)

    @Test
    @Config(qualifiers = "+h1600dp")
    fun moduleTabDark() = moduleTab(darkTheme = true)

    @Test
    fun rowPageLight() = rowPage(darkTheme = false)

    @Test
    fun rowPageDark() = rowPage(darkTheme = true)

    @Test
    fun sectionPageLight() = sectionPage(darkTheme = false)

    @Test
    fun sectionPageDark() = sectionPage(darkTheme = true)

    @Test
    fun tabElementsLight() = tabElements(darkTheme = false)

    @Test
    fun tabElementsDark() = tabElements(darkTheme = true)

    @Test
    fun codePageLight() = codePage(darkTheme = false)

    @Test
    fun codePageDark() = codePage(darkTheme = true)

    private fun tabElements(darkTheme: Boolean) =
        moduleScreen(darkTheme, shown = "Connected to Vault", elementsApp(FakeHub.ElementsSample.Handoff)) { app ->
            val model = app.tabModel()
            val content = @Composable { ModuleTabScreen(app.hub, model, R.drawable.ic_lucide_globe, open = {}) }
            content
        }

    private fun codePage(darkTheme: Boolean) =
        moduleScreen(darkTheme, shown = "Copy the code.", elementsApp(FakeHub.ElementsSample.Empty)) { app ->
            val model = app.vaultPage("pairing")
            val content = @Composable { RowPageScreen(app.hub, model, back = {}) }
            content
        }

    private fun moduleTab(darkTheme: Boolean) = moduleScreen(darkTheme, shown = "Water the plants") { app ->
        val model = app.tabModel()
        val content = @Composable { ModuleTabScreen(app.hub, model, R.drawable.ic_lucide_school, open = {}) }
        content
    }

    private fun rowPage(darkTheme: Boolean) = moduleScreen(darkTheme, shown = "Delete task") { app ->
        val model = app.pageModel()
        val content = @Composable { RowPageScreen(app.hub, model, back = {}) }
        content
    }

    private fun sectionPage(darkTheme: Boolean) = moduleScreen(darkTheme, shown = "bank.example") { app ->
        val model = app.tabModel()
        val content = @Composable { SectionPageScreen(app.hub, model, "logins", R.drawable.ic_lucide_school, openRow = {}, back = {}) }
        content
    }

    /** A screen of a module: by default the one with every kind of row and block ([everyRowApp]). */
    private fun moduleScreen(
        darkTheme: Boolean,
        shown: String,
        app: FamilyApp = everyRowApp(),
        screen: (FamilyApp) -> @Composable () -> Unit,
    ) {
        try {
            val content = screen(app)
            compose.setContent { FamilyHubTheme(darkTheme = darkTheme) { Surface(Modifier.fillMaxSize()) { content() } } }
            compose.waitForIdle()
            check(shown)
        } finally {
            app.close()
        }
    }

    private fun chatGPTSheet(darkTheme: Boolean) {
        compose.setContent {
            FamilyHubTheme(darkTheme = darkTheme) {
                Surface(Modifier.fillMaxSize()) { ChatGPTSteps(ChatGPTSheetModel("https://hub.example.org/mcp/school") {}, close = {}) }
            }
        }
        check(shown = context.getString(R.string.connect_chatgpt_sheet_title))
    }

    @Test
    fun bundleLight() = bundle(darkTheme = false)

    @Test
    fun bundleDark() = bundle(darkTheme = true)

    /** The "all in one" connector's page, with its connect section open. */
    private fun bundle(darkTheme: Boolean) {
        show(FakeAppEnvironment(listOf(FakeHub(Scenario.Demo)), language = { "en" }), darkTheme)
        for (label in listOf(R.string.tab_connect, R.string.ios_bundle_title, R.string.ios_services_connect_title)) {
            compose.onNode(hasText(context.getString(label)) and hasClickAction()).performClick()
            compose.waitForIdle()
        }
        check(shown = context.getString(R.string.connect_hint))
    }

    @Test
    fun bundleSheet() {
        compose.setContent {
            FamilyHubTheme(darkTheme = false) {
                Surface(Modifier.fillMaxSize()) { ChatGPTSteps(ChatGPTSheetModel("https://hub.example.org/mcp/all", "Family Hub") {}, close = {}) }
            }
        }
        check(shown = context.getString(R.string.ios_bundle_chatgpt_name))
    }

    private fun welcome(darkTheme: Boolean) {
        show(FakeAppEnvironment(listOf(FakeHub(Scenario.SignedOut)), language = { "en" }), darkTheme)
        check(shown = context.getString(R.string.ios_scan_title))
    }

    private fun family(darkTheme: Boolean) =
        tab(R.string.tab_account, shown = context.getString(R.string.account_logout), darkTheme)

    private fun services(darkTheme: Boolean) = tab(R.string.tab_connect, shown = "Photo Album", darkTheme)

    private fun tab(@StringRes label: Int, shown: String, darkTheme: Boolean) {
        show(FakeAppEnvironment(listOf(FakeHub()), language = { "en" }), darkTheme)
        compose.onNodeWithText(context.getString(label)).performClick()
        compose.waitForIdle()
        check(shown)
    }

    private fun show(env: FakeAppEnvironment, darkTheme: Boolean) {
        val model = AppModel(env, scope)
        // As MainActivity draws it: the Surface gives the screen its background and text colour.
        compose.setContent { FamilyHubTheme(darkTheme = darkTheme) { Surface(Modifier.fillMaxSize()) { AppRoot(model) } } }
        compose.runOnUiThread { model.start() }
        compose.waitForIdle()
    }

    /** [shown] is a text of the loaded screen: a screen still on its placeholders would pass the check unread. */
    private fun check(shown: String) {
        compose.onNodeWithText(shown).assertExists()
        compose.onRoot().checkRoboAccessibility(
            roborazziATFAccessibilityCheckOptions = RoborazziATFAccessibilityCheckOptions(
                checker = RoborazziATFAccessibilityChecker(preset = AccessibilityCheckPreset.LATEST),
                failureLevel = RoborazziATFAccessibilityChecker.CheckLevel.Warning,
            ),
        )
    }
}
