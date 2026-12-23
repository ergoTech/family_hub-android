package familyhub.app.ui.admin

import android.os.Looper
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.material3.Surface
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import com.github.takahirom.roborazzi.ExperimentalRoborazziApi
import com.github.takahirom.roborazzi.captureRoboImage
import familyhub.app.model.ActiveHub
import familyhub.app.model.AdminStore
import familyhub.app.model.AlertsModel
import familyhub.app.model.AppModel
import familyhub.app.model.FakeAppEnvironment
import familyhub.app.model.ModuleIconStore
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
import java.time.Instant

/** A11 (with and without an alert) and A12. The clock is fixed, so the dates are the same on every run. */
@OptIn(ExperimentalRoborazziApi::class)
@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(qualifiers = "w360dp-h1200dp-xhdpi")
class AdminSystemScreenshotTest {
    private val scope = MainScope()
    private val clock = Instant.parse("2026-12-12T12:00:00Z")

    @After
    fun tearDown() = scope.cancel()

    @Test
    fun alerts() = capture("admin_alerts", Scenario.Trouble) { hub, store -> Alerts(hub, store) }

    @Test
    fun alertsQuiet() = capture("admin_alerts_quiet", Scenario.Default) { hub, store -> Alerts(hub, store) }

    @Test
    fun allowlist() = capture("admin_allowlist", Scenario.Default) { _, store -> AllowlistContent(store, back = {}) }

    @Composable
    private fun Alerts(hub: ActiveHub, store: AdminStore) =
        AlertsContent(hub, store, AlertsModel(hub), openTelegram = {}, openModule = {}, back = {})

    private fun capture(name: String, scenario: Scenario, content: @Composable (ActiveHub, AdminStore) -> Unit) {
        val fake = FakeHub(scenario, now = { clock })
        val model = AppModel(FakeAppEnvironment(listOf(fake), language = { "en" }), scope)
        model.start()
        shadowOf(Looper.getMainLooper()).idle()
        val hub: ActiveHub = model.active!!
        val store = AdminStore(hub)
        // The icons come off the UI thread: read them all first, or a tile is a plain one on some runs.
        runBlocking {
            store.refreshAll()
            store.refreshTelegram()
            val icons = ModuleIconStore.of(hub)
            icons.loadList()
            icons.hashes.orEmpty().keys.forEach { icons.loadIcon(it) }
        }
        captureRoboImage("src/testDebug/screenshots/$name.png") {
            FamilyHubTheme(darkTheme = false) {
                Surface(Modifier.fillMaxSize()) { content(hub, store) }
            }
        }
    }
}
