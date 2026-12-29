package familyhub.app.ui.admin

import android.os.Looper
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import com.github.takahirom.roborazzi.ExperimentalRoborazziApi
import com.github.takahirom.roborazzi.captureRoboImage
import familyhub.app.model.AppModel
import familyhub.app.model.FakeAppEnvironment
import familyhub.app.model.WorkersModel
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

/** The sessions section of a module's page: three sessions, none, dark, large type and right to left. */
@OptIn(ExperimentalRoborazziApi::class)
@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(qualifiers = "w360dp-h800dp-xhdpi")
class WorkersScreenshotTest {
    private val scope = MainScope()
    private val clock = Instant.parse("2026-12-22T11:20:00Z")

    @After
    fun tearDown() = scope.cancel()

    @Test
    fun running() = capture("module_sessions")

    @Test
    fun runningDark() = capture("module_sessions_dark", darkTheme = true)

    @Test
    fun empty() = capture("module_sessions_empty", running = false)

    @Test
    @Config(qualifiers = "+h1400dp", fontScale = 2f)
    fun largeType() = capture("module_sessions_large_type")

    @Test
    @Config(qualifiers = "+ar-ldrtl")
    fun arabic() = capture("module_sessions_arabic", language = "ar")

    private fun capture(name: String, running: Boolean = true, darkTheme: Boolean = false, language: String = "en") {
        val fake = FakeHub(stepUpFresh = true, now = { clock })
        fake.offerWorkers(running)
        val app = AppModel(FakeAppEnvironment(listOf(fake), language = { language }), scope)
        app.start()
        shadowOf(Looper.getMainLooper()).idle()
        val model = WorkersModel("school", app.active!!) {}
        runBlocking { model.load() }
        captureRoboImage("src/testDebug/screenshots/$name.png") {
            FamilyHubTheme(darkTheme = darkTheme) {
                Surface {
                    Column(Modifier.fillMaxWidth().background(MaterialTheme.colorScheme.background).padding(vertical = 16.dp)) {
                        WorkersSection(model, clock)
                    }
                }
            }
        }
    }
}
