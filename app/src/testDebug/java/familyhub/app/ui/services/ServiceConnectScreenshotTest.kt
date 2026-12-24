package familyhub.app.ui.services

import android.content.Context
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.material3.Surface
import androidx.compose.ui.Modifier
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.onRoot
import androidx.compose.ui.test.performClick
import androidx.test.core.app.ApplicationProvider
import com.github.takahirom.roborazzi.ExperimentalRoborazziApi
import com.github.takahirom.roborazzi.captureRoboImage
import familyhub.app.R
import familyhub.app.model.AppModel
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
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

/**
 * «Connect to an assistant» of a service's page, opened: the address, the two buttons and the connections share one edge.
 * The service has no connections yet: when one was made and used is told by the clock, and a shot must not follow it.
 */
@OptIn(ExperimentalRoborazziApi::class)
@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(qualifiers = "w360dp-h1100dp-xhdpi")
class ServiceConnectScreenshotTest {
    @get:Rule
    val compose = createComposeRule()

    private val scope = MainScope()

    @After
    fun tearDown() = scope.cancel()

    @Test
    fun opened() = capture("services_connect")

    @Test
    @Config(qualifiers = "+ar-ldrtl")
    fun openedArabic() = capture("services_connect_arabic")

    private fun capture(name: String) {
        val model = AppModel(FakeAppEnvironment(listOf(FakeHub(Scenario.Demo)), language = { "en" }), scope)
        compose.runOnUiThread { model.start() }
        compose.waitForIdle()
        val hub = model.active!!
        val services = ServicesModel(hub)
        // The icons come off the UI thread: read them all first, or the tile is a plain one on some runs.
        runBlocking {
            services.load()
            val icons = ModuleIconStore.of(hub)
            icons.loadList()
            icons.hashes.orEmpty().keys.forEach { icons.loadIcon(it) }
        }
        compose.setContent {
            FamilyHubTheme(darkTheme = false) {
                Surface(Modifier.fillMaxSize()) {
                    ServiceScreen(hub, services, id = "pets", openScreen = {}, home = {}, back = {})
                }
            }
        }
        val title = ApplicationProvider.getApplicationContext<Context>().getString(R.string.ios_services_connect_title)
        compose.onNodeWithText(title).performClick()
        compose.waitForIdle()
        compose.onRoot().captureRoboImage("src/testDebug/screenshots/$name.png")
    }
}
