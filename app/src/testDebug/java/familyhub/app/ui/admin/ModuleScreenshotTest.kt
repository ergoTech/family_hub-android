package familyhub.app.ui.admin

import android.os.Looper
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.material3.Surface
import androidx.compose.ui.Modifier
import com.github.takahirom.roborazzi.ExperimentalRoborazziApi
import com.github.takahirom.roborazzi.captureRoboImage
import familyhub.app.model.ActiveHub
import familyhub.app.model.AdminStore
import familyhub.app.model.AppModel
import familyhub.app.model.FakeAppEnvironment
import familyhub.app.model.ModuleIconStore
import familyhub.app.model.ModulePageModel
import familyhub.app.theme.FamilyHubTheme
import familyhub.fakehub.FakeHub
import familyhub.fakehub.Scenario
import kotlinx.coroutines.MainScope
import kotlinx.coroutines.cancel
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode
import java.time.Instant
import java.util.TimeZone

/** A6 as it stands: a running module with a newer release, a crashed one, and one with families it does not answer. */
@OptIn(ExperimentalRoborazziApi::class)
@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(qualifiers = "w360dp-h1200dp-xhdpi")
class ModuleScreenshotTest {
    private val scope = MainScope()
    private val clock = Instant.parse("2026-12-12T12:00:00Z")

    private val zone = TimeZone.getDefault()

    // An alert shows its time: the same picture on every machine.
    @Before
    fun setUp() = TimeZone.setDefault(TimeZone.getTimeZone("UTC"))

    @After
    fun tearDown() {
        TimeZone.setDefault(zone)
        scope.cancel()
    }

    @Test
    fun running() = capture("module_running", "school")

    @Test
    fun runningDark() = capture("module_running_dark", "school", darkTheme = true)

    @Test
    fun failed() = capture("module_failed", "hello", Scenario.Trouble)

    @Test
    fun alerts() = capture("module_alerts", "school", Scenario.Trouble)

    private fun capture(name: String, id: String, scenario: Scenario = Scenario.Default, darkTheme: Boolean = false) {
        val fake = FakeHub(scenario, stepUpFresh = true, now = { clock })
        val app = AppModel(FakeAppEnvironment(listOf(fake), language = { "en" }), scope)
        app.start()
        shadowOf(Looper.getMainLooper()).idle()
        val hub: ActiveHub = app.active!!
        val store = AdminStore(hub)
        runBlocking {
            store.refreshModules()
            store.refreshAlerts()
            store.loadRelease(id)
            // The tile draws what was read before the capture, not a placeholder.
            val icons = ModuleIconStore.of(hub)
            icons.loadList()
            icons.loadIcon(id)
        }
        val model = ModulePageModel(id, hub, store)
        captureRoboImage("src/testDebug/screenshots/$name.png") {
            FamilyHubTheme(darkTheme = darkTheme) {
                Surface(Modifier.fillMaxSize()) {
                    ModuleContent(hub, store, model, update = {}, home = {}, back = {}, now = clock)
                }
            }
        }
    }
}
