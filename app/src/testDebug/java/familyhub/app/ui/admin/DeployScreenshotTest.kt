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
import familyhub.app.model.DeployModel
import familyhub.app.model.DeployStart
import familyhub.app.model.FakeAppEnvironment
import familyhub.app.model.ModuleIconStore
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

/** A5 in its states: the source form, a new module's plan, an update's, a repo that is not allowed, and the job's end. */
@OptIn(ExperimentalRoborazziApi::class)
@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(qualifiers = "w360dp-h1200dp-xhdpi")
class DeployScreenshotTest {
    private val scope = MainScope()

    @Volatile
    private var clock = Instant.parse("2026-12-12T12:00:00Z")

    @After
    fun tearDown() = scope.cancel()

    private val newModule = DeployStart(repo = "github.com/example/weather-mcp", ref = "main")

    @Test
    fun form() = capture("deploy_form", DeployStart())

    @Test
    fun plan() = capture("deploy_plan", newModule)

    @Test
    fun planDark() = capture("deploy_plan_dark", newModule, darkTheme = true)

    @Test
    fun update() = capture("deploy_update", DeployStart(module = "school"))

    @Test
    fun notAllowed() = capture("deploy_not_allowed", DeployStart(repo = "github.com/example/unknown-thing"))

    @Test
    fun jobDone() = capture("deploy_job_done", newModule) { hub, model -> install(hub, model) }

    @Test
    fun jobFailed() = capture("deploy_job_failed", DeployStart(repo = "github.com/example/broken-module")) { hub, model ->
        install(hub, model)
    }

    /** Deploys the plan and reads the job once, after its time. */
    private suspend fun install(hub: ActiveHub, model: DeployModel) {
        model.deploy((model.phase as DeployModel.Phase.Plan).plan)
        clock = clock.plusSeconds(60)
        model.jobModel!!.run(hub)
    }

    private fun capture(
        name: String,
        start: DeployStart,
        darkTheme: Boolean = false,
        then: suspend (ActiveHub, DeployModel) -> Unit = { _, _ -> },
    ) {
        val fake = FakeHub(stepUpFresh = true, now = { clock })
        val app = AppModel(FakeAppEnvironment(listOf(fake), language = { "en" }), scope)
        app.start()
        shadowOf(Looper.getMainLooper()).idle()
        val hub: ActiveHub = app.active!!
        val store = AdminStore(hub)
        val model = DeployModel(start, hub, store)
        // The icons come off the UI thread: read them all first, or a tile is a plain one on some runs.
        runBlocking {
            store.refreshModules()
            model.begin()
            then(hub, model)
            val icons = ModuleIconStore.of(hub)
            icons.loadList()
            icons.hashes.orEmpty().keys.forEach { icons.loadIcon(it) }
        }
        captureRoboImage("src/testDebug/screenshots/$name.png") {
            FamilyHubTheme(darkTheme = darkTheme) {
                Surface(Modifier.fillMaxSize()) { DeployContent(hub, store, model, openModule = {}, close = {}, back = {}) }
            }
        }
    }
}
