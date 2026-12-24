package familyhub.app.ui

import androidx.compose.runtime.Composable
import com.github.takahirom.roborazzi.ExperimentalRoborazziApi
import com.github.takahirom.roborazzi.captureRoboImage
import familyhub.app.R
import familyhub.app.model.FamilyApp
import familyhub.app.theme.FamilyHubTheme
import familyhub.app.ui.tabs.ModuleTabScreen
import familyhub.app.ui.tabs.RowPageScreen
import familyhub.app.ui.tabs.SectionPageScreen
import familyhub.hubkit.tabs.TabAction
import familyhub.hubkit.tabs.TabLead
import familyhub.hubkit.tabs.TabTone
import org.junit.After
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

/** A module's tab with every kind of row, a row's page with every kind of block, and a section's own page. */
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
