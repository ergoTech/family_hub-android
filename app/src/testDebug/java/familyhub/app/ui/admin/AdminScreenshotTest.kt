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

/**
 * A1 in its states: loading (nothing read yet), data, data with an alert and a failed module, the lists failing, and
 * «No access». The clock is fixed, so the dates of the rows are the same on every run.
 */
@OptIn(ExperimentalRoborazziApi::class)
@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(qualifiers = "w360dp-h1500dp-xhdpi")
class AdminScreenshotTest {
    private val scope = MainScope()
    private val clock = Instant.parse("2026-12-12T12:00:00Z")

    @After
    fun tearDown() = scope.cancel()

    @Test
    fun loading() = capture("admin_loading", darkTheme = false) { _, _ -> }

    @Test
    fun data() = capture("admin_data", darkTheme = false) { _, store -> runBlocking { store.refreshAll() } }

    @Test
    fun dataDark() = capture("admin_data_dark", darkTheme = true) { _, store -> runBlocking { store.refreshAll() } }

    @Test
    fun trouble() = capture("admin_trouble", darkTheme = false, scenario = Scenario.Trouble) { _, store ->
        runBlocking { store.refreshAll() }
    }

    @Test
    fun error() = capture("admin_error", darkTheme = false) { fake, store ->
        fake.setConditions(FakeHub.Conditions(unreachable = true))
        runBlocking { store.refreshAll() }
    }

    @Test
    fun noAccess() = capture("admin_no_access", darkTheme = false) { fake, store ->
        fake.setConditions(FakeHub.Conditions(noAccess = true))
        runBlocking { store.refreshAll() }
    }

    @Test
    @Config(qualifiers = "+ar-ldrtl")
    fun arabic() = capture("admin_arabic", darkTheme = false) { _, store -> runBlocking { store.refreshAll() } }

    @Test
    @Config(qualifiers = "+h2600dp", fontScale = 2f)
    fun largeType() = capture("admin_large_type", darkTheme = false) { _, store -> runBlocking { store.refreshAll() } }

    private fun capture(
        name: String,
        darkTheme: Boolean,
        scenario: Scenario = Scenario.Default,
        prepare: (FakeHub, AdminStore) -> Unit,
    ) {
        val fake = FakeHub(scenario, now = { clock })
        val model = AppModel(FakeAppEnvironment(listOf(fake), language = { "en" }), scope)
        model.start()
        shadowOf(Looper.getMainLooper()).idle()
        val hub: ActiveHub = model.active!!
        val store = AdminStore(hub)
        prepare(fake, store)
        captureRoboImage("src/testDebug/screenshots/$name.png") {
            FamilyHubTheme(darkTheme = darkTheme) {
                Surface(Modifier.fillMaxSize()) { AdminScreen(store, goHome = {}, open = {}) }
            }
        }
    }
}
