package familyhub.app.ui.services

import android.os.Looper
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.material3.Surface
import androidx.compose.ui.Modifier
import com.github.takahirom.roborazzi.ExperimentalRoborazziApi
import com.github.takahirom.roborazzi.captureRoboImage
import familyhub.app.model.ActiveHub
import familyhub.app.model.AppModel
import familyhub.app.model.ChatGPTSheetModel
import familyhub.app.model.FakeAppEnvironment
import familyhub.app.model.ModuleIconStore
import familyhub.app.model.ServicesModel
import familyhub.app.theme.FamilyHubTheme
import familyhub.fakehub.FakeHub
import familyhub.fakehub.Scenario
import kotlinx.coroutines.MainScope
import kotlinx.coroutines.cancel
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

/** C1 for the owner, in both themes and as a member, and C2 of a service, on a `FakeHub`. */
@OptIn(ExperimentalRoborazziApi::class)
@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(qualifiers = "w360dp-h900dp-xhdpi")
class ServicesScreenshotTest {
    private val scope = MainScope()

    @After
    fun tearDown() = scope.cancel()

    @Test
    fun list() = capture("services_list", darkTheme = false) { hub, model -> ServicesScreen(hub, model, open = {}, install = {}) }

    @Test
    fun listDark() = capture("services_list_dark", darkTheme = true) { hub, model ->
        ServicesScreen(hub, model, open = {}, install = {})
    }

    @Test
    fun listMember() = capture("services_list_member", darkTheme = false, scenario = Scenario.PersonalMember) { hub, model ->
        ServicesScreen(hub, model, open = {}, install = {})
    }

    @Test
    fun page() = capture("services_page", darkTheme = false) { hub, model ->
        ServiceScreen(hub, model, id = "school", openScreen = {}, home = {}, back = {})
    }

    @Test
    fun pageDark() = capture("services_page_dark", darkTheme = true) { hub, model ->
        ServiceScreen(hub, model, id = "school", openScreen = {}, home = {}, back = {})
    }

    @Test
    @Config(qualifiers = "+ar-ldrtl")
    fun listArabic() = capture("services_list_arabic", darkTheme = false) { hub, model ->
        ServicesScreen(hub, model, open = {}, install = {})
    }

    @Test
    @Config(qualifiers = "+h1400dp", fontScale = 2f)
    fun listLargeType() = capture("services_list_large_type", darkTheme = false) { hub, model ->
        ServicesScreen(hub, model, open = {}, install = {})
    }

    @Test
    @Config(qualifiers = "+ar-ldrtl")
    fun pageArabic() = capture("services_page_arabic", darkTheme = false) { hub, model ->
        ServiceScreen(hub, model, id = "school", openScreen = {}, home = {}, back = {})
    }

    @Test
    @Config(qualifiers = "+h2000dp", fontScale = 2f)
    fun pageLargeType() = capture("services_page_large_type", darkTheme = false) { hub, model ->
        ServiceScreen(hub, model, id = "school", openScreen = {}, home = {}, back = {})
    }

    /** The demo's card: a new service, one that needs its setup, and two services that are also connected on their own. */
    @Test
    @Config(qualifiers = "+h1300dp")
    fun bundle() = captureBundle("services_bundle")

    @Test
    @Config(qualifiers = "+h1300dp")
    fun bundleDark() = captureBundle("services_bundle_dark", darkTheme = true)

    @Test
    @Config(qualifiers = "+ar-ldrtl-h1300dp")
    fun bundleArabic() = captureBundle("services_bundle_arabic")

    @Test
    @Config(qualifiers = "+h2200dp", fontScale = 2f)
    fun bundleLargeType() = captureBundle("services_bundle_large_type")

    private fun captureBundle(name: String, darkTheme: Boolean = false) =
        capture(name, darkTheme, Scenario.Demo) { hub, model -> BundleScreen(hub, model, back = {}) }

    /** ChatGPT's sheet, as a page: what the bottom sheet holds. */
    @Test
    fun chatGPTSheet() = captureSheet("services_chatgpt_sheet")

    @Test
    fun chatGPTSheetDark() = captureSheet("services_chatgpt_sheet_dark", darkTheme = true)

    @Test
    @Config(qualifiers = "+ar-ldrtl")
    fun chatGPTSheetArabic() = captureSheet("services_chatgpt_sheet_arabic")

    @Test
    @Config(qualifiers = "+h1400dp", fontScale = 2f)
    fun chatGPTSheetLargeType() = captureSheet("services_chatgpt_sheet_large_type")

    /** The "all in one" connector's sheet: ChatGPT has to be told its name. */
    @Test
    fun chatGPTSheetBundle() = captureSheet("services_chatgpt_sheet_bundle", sheet = bundleSheet)

    @Test
    @Config(qualifiers = "+h1600dp", fontScale = 2f)
    fun chatGPTSheetBundleLargeType() = captureSheet("services_chatgpt_sheet_bundle_large_type", sheet = bundleSheet)

    private val bundleSheet = ChatGPTSheetModel("https://hub.example.org/mcp/all", name = "Family Hub") {}

    private fun captureSheet(
        name: String,
        darkTheme: Boolean = false,
        sheet: ChatGPTSheetModel = ChatGPTSheetModel("https://hub.example.org/mcp/school") {},
    ) {
        captureRoboImage("src/testDebug/screenshots/$name.png") {
            FamilyHubTheme(darkTheme = darkTheme) {
                Surface { ChatGPTSteps(sheet, close = {}) }
            }
        }
    }

    private fun capture(
        name: String,
        darkTheme: Boolean,
        scenario: Scenario = Scenario.Default,
        content: @androidx.compose.runtime.Composable (ActiveHub, ServicesModel) -> Unit,
    ) {
        val fake = FakeHub(scenario)
        val model = AppModel(FakeAppEnvironment(listOf(fake), language = { "en" }), scope)
        model.start()
        shadowOf(Looper.getMainLooper()).idle()
        val hub: ActiveHub = model.active!!
        val services = ServicesModel(hub)
        // The icons come off the UI thread: read them all first, or the tile is a plain one on some runs.
        runBlocking {
            services.load()
            val icons = ModuleIconStore.of(hub)
            icons.loadList()
            icons.hashes.orEmpty().keys.forEach { icons.loadIcon(it) }
        }
        captureRoboImage("src/testDebug/screenshots/$name.png") {
            FamilyHubTheme(darkTheme = darkTheme) { Surface(Modifier.fillMaxSize()) { content(hub, services) } }
        }
    }
}
