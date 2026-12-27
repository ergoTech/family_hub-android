package familyhub.app.ui

import androidx.compose.runtime.Composable
import com.github.takahirom.roborazzi.ExperimentalRoborazziApi
import com.github.takahirom.roborazzi.captureRoboImage
import familyhub.app.R
import familyhub.app.model.FamilyApp
import familyhub.app.model.TabScreen
import familyhub.app.theme.FamilyHubTheme
import familyhub.app.ui.tabs.AttentionCard
import familyhub.app.ui.tabs.ModuleTabScreen
import familyhub.app.ui.tabs.RowPageScreen
import familyhub.app.ui.tabs.SectionPageScreen
import familyhub.fakehub.FakeHub
import familyhub.hubkit.tabs.TabAction
import familyhub.hubkit.tabs.TabLead
import familyhub.hubkit.tabs.TabTone
import org.junit.After
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

/**
 * A module's tab with every kind of row, a row's page with every kind of block, and a section's own page; then FakeHub's
 * browser sample, with the elements of family-hub v1.18.0.
 */
@OptIn(ExperimentalRoborazziApi::class)
@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(qualifiers = "w360dp-h1500dp-xhdpi")
class ModuleTabScreenshotTest {
    private var app: FamilyApp? = null

    @After
    fun tearDown() {
        app?.close()
    }

    @Test
    fun list() = list("module_tab")

    @Test
    fun listDark() = list("module_tab_dark", darkTheme = true)

    @Test
    @Config(qualifiers = "+ar-ldrtl")
    fun listArabic() = list("module_tab_arabic")

    @Test
    @Config(qualifiers = "+h3700dp", fontScale = 2f)
    fun listLargeType() = list("module_tab_large_type")

    @Test
    @Config(qualifiers = "+h1000dp")
    fun page() = page("module_row_page")

    @Test
    @Config(qualifiers = "+h1000dp")
    fun pageDark() = page("module_row_page_dark", darkTheme = true)

    @Test
    @Config(qualifiers = "+ar-ldrtl-h1000dp")
    fun pageArabic() = page("module_row_page_arabic")

    @Test
    @Config(qualifiers = "+h2300dp", fontScale = 2f)
    fun pageLargeType() = page("module_row_page_large_type")

    /** A status symbol is on the tile here, and a careful first action is not filled. */
    @Test
    @Config(qualifiers = "+h500dp")
    fun pageWithALead() {
        val made = everyRowApp(
            everyBlockPage.copy(
                emoji = null, lead = TabLead.symbol("attention", TabTone.Warning), blocks = emptyList(),
                actions = listOf(TabAction("reset", "Forget login choices", confirm = "Forget?", icon = "reset")),
            ),
        ).also { app = it }
        val model = made.pageModel()
        capture("module_row_page_lead") { RowPageScreen(made.hub, model, back = {}) }
    }

    @Test
    @Config(qualifiers = "+h720dp")
    fun section() = section("module_section")

    @Test
    @Config(qualifiers = "+h720dp")
    fun sectionDark() = section("module_section_dark", darkTheme = true)

    @Test
    @Config(qualifiers = "+ar-ldrtl-h720dp")
    fun sectionArabic() = section("module_section_arabic")

    @Test
    @Config(qualifiers = "+h1700dp", fontScale = 2f)
    fun sectionLargeType() = section("module_section_large_type")

    @Test
    @Config(qualifiers = "+h1600dp")
    fun elements() = elements("module_elements")

    @Test
    @Config(qualifiers = "+h1600dp")
    fun elementsDark() = elements("module_elements_dark", darkTheme = true)

    @Test
    @Config(qualifiers = "+ar-ldrtl-h1600dp")
    fun elementsArabic() = elements("module_elements_arabic")

    @Test
    @Config(qualifiers = "+h3350dp", fontScale = 2f)
    fun elementsLargeType() = elements("module_elements_large_type")

    /** The code and the steps. */
    @Test
    @Config(qualifiers = "+h640dp")
    fun code() = code("module_code")

    @Test
    @Config(qualifiers = "+h640dp")
    fun codeDark() = code("module_code_dark", darkTheme = true)

    @Test
    @Config(qualifiers = "+ar-ldrtl-h640dp")
    fun codeArabic() = code("module_code_arabic")

    @Test
    @Config(qualifiers = "+h1220dp", fontScale = 2f)
    fun codeLargeType() = code("module_code_large_type")

    @Test
    @Config(qualifiers = "+h480dp")
    fun keys() = keys("module_keys")

    @Test
    @Config(qualifiers = "+ar-ldrtl-h480dp")
    fun keysArabic() = keys("module_keys_arabic")

    /** The danger tone has a sign of its own, not only a colour. */
    @Test
    @Config(qualifiers = "+h200dp")
    fun attentionInTheDangerTone() = capture("module_attention_danger") {
        val action = TabScreen.Action(TabAction("open", "Check it"))
        AttentionCard(TabScreen.Attention("The payment did not go through", "Your bank's answer", TabTone.Danger, action), act = {})
    }

    private fun elements(name: String, darkTheme: Boolean = false) {
        val made = elementsApp(FakeHub.ElementsSample.Handoff).also { app = it }
        val model = made.tabModel()
        capture(name, darkTheme) { ModuleTabScreen(made.hub, model, R.drawable.ic_lucide_globe, open = {}) }
    }

    private fun code(name: String, darkTheme: Boolean = false) {
        val made = elementsApp(FakeHub.ElementsSample.Empty).also { app = it }
        val model = made.vaultPage("pairing")
        capture(name, darkTheme) { RowPageScreen(made.hub, model, back = {}) }
    }

    private fun keys(name: String) {
        val made = elementsApp(FakeHub.ElementsSample.Running).also { app = it }
        val model = made.vaultPage("paired")
        capture(name) { RowPageScreen(made.hub, model, back = {}) }
    }

    private fun list(name: String, darkTheme: Boolean = false) {
        val made = everyRowApp().also { app = it }
        val model = made.tabModel()
        capture(name, darkTheme) { ModuleTabScreen(made.hub, model, R.drawable.ic_lucide_school, open = {}) }
    }

    private fun page(name: String, darkTheme: Boolean = false) {
        val made = everyRowApp().also { app = it }
        val model = made.pageModel()
        capture(name, darkTheme) { RowPageScreen(made.hub, model, back = {}) }
    }

    private fun section(name: String, darkTheme: Boolean = false) {
        val made = everyRowApp().also { app = it }
        val model = made.tabModel()
        capture(name, darkTheme) {
            SectionPageScreen(made.hub, model, "logins", R.drawable.ic_lucide_school, openRow = {}, back = {})
        }
    }

    private fun capture(name: String, darkTheme: Boolean = false, content: @Composable () -> Unit) {
        captureRoboImage("src/testDebug/screenshots/$name.png") { FamilyHubTheme(darkTheme = darkTheme, content = content) }
    }
}
