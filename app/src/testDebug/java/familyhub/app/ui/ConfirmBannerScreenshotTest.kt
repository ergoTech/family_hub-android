package familyhub.app.ui

import android.os.Looper
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.material3.Surface
import androidx.compose.ui.Modifier
import com.github.takahirom.roborazzi.ExperimentalRoborazziApi
import com.github.takahirom.roborazzi.captureRoboImage
import familyhub.app.model.AppModel
import familyhub.app.model.ModuleTab
import familyhub.app.model.Person
import familyhub.app.model.ScriptedEnvironment
import familyhub.app.model.ScriptedHub
import familyhub.app.theme.FamilyHubTheme
import familyhub.fakehub.FakeHub
import familyhub.hubkit.discovery.DiscoveryFetch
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
import java.time.Duration

/** The banner of the open confirmations over the tabs: one waiting, and several. */
@OptIn(ExperimentalRoborazziApi::class)
@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(qualifiers = "w360dp-h720dp-xhdpi")
class ConfirmBannerScreenshotTest {
    private val scope = MainScope()

    @After
    fun tearDown() = scope.cancel()

    @Test
    fun oneLight() = capture("confirm_banner_one_light", darkTheme = false, waiting = 1)

    @Test
    fun oneDark() = capture("confirm_banner_one_dark", darkTheme = true, waiting = 1)

    @Test
    fun severalLight() = capture("confirm_banner_several_light", darkTheme = false, waiting = 3)

    @Test
    @Config(qualifiers = "+ar-ldrtl")
    fun arabic() = capture("confirm_banner_arabic", darkTheme = false, waiting = 3)

    @Test
    @Config(fontScale = 2f)
    fun largeType() = capture("confirm_banner_large_type", darkTheme = false, waiting = 3)

    private fun capture(name: String, darkTheme: Boolean, waiting: Int) {
        val fake = FakeHub(conditions = FakeHub.Conditions(confirm = true))
        repeat(waiting) { i ->
            fake.addConfirm(
                "cf_$i",
                "Share the login for the school portal with the new tablet",
                moduleId = "vault",
                moduleName = "Vault",
            )
        }
        val document = runBlocking { (fake.discovery() as DiscoveryFetch.Document).document }
        val hub = ScriptedHub(
            person = Person(name = "Alice", superadmin = false),
            moduleTabs = listOf(ModuleTab("school", "School")),
            api = fake,
            document = document,
        )
        val model = AppModel(ScriptedEnvironment(hub), scope)
        model.start()
        shadowOf(Looper.getMainLooper()).idle()
        // The shell reads the list when it comes to the front; the banner slides in.
        model.shellStarted(model.active!!)
        shadowOf(Looper.getMainLooper()).idle()
        captureRoboImage("src/testDebug/screenshots/$name.png") {
            FamilyHubTheme(darkTheme = darkTheme) { Surface(Modifier.fillMaxSize()) { AppRoot(model) } }
        }
        shadowOf(Looper.getMainLooper()).idleFor(Duration.ofMillis(500))
    }
}
