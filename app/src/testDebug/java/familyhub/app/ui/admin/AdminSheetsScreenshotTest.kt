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
import familyhub.app.model.AppModel
import familyhub.app.model.FakeAppEnvironment
import familyhub.app.theme.FamilyHubTheme
import familyhub.fakehub.FakeHub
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
 * A2, A3 and A4 before their write. The clock is fixed, so the dates are the same on every run. A4's running job is not
 * drawn here: its spinner never ends; `AdminFamiliesTest` walks through it.
 */
@OptIn(ExperimentalRoborazziApi::class)
@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(qualifiers = "w360dp-h800dp-xhdpi")
class AdminSheetsScreenshotTest {
    private val scope = MainScope()
    private val clock = Instant.parse("2026-12-12T12:00:00Z")

    @After
    fun tearDown() = scope.cancel()

    @Test
    fun createFamily() = capture("admin_create_family") { hub, store -> CreateFamilyScreen(hub, store, close = {}) }

    @Test
    fun family() = capture("admin_family") { hub, store ->
        FamilySheetScreen(hub, store, "acc_kowalscy", openRecovery = {}, close = {})
    }

    @Test
    fun keptData() = capture("admin_kept_wipe") { hub, store -> KeptSheetScreen(hub, store, "weather", install = {}, close = {}) }

    private fun capture(name: String, content: @Composable (ActiveHub, AdminStore) -> Unit) {
        val fake = FakeHub(now = { clock }, stepUpFresh = true)
        val model = AppModel(FakeAppEnvironment(listOf(fake), language = { "en" }), scope)
        model.start()
        shadowOf(Looper.getMainLooper()).idle()
        val hub: ActiveHub = model.active!!
        val store = AdminStore(hub)
        runBlocking { store.refreshAll() }
        captureRoboImage("src/testDebug/screenshots/$name.png") {
            FamilyHubTheme(darkTheme = false) { Surface(Modifier.fillMaxSize()) { content(hub, store) } }
        }
    }
}
