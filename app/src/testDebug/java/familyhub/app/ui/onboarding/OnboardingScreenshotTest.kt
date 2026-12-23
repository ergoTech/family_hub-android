package familyhub.app.ui.onboarding

import android.os.Looper
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.material3.Surface
import androidx.compose.ui.Modifier
import com.github.takahirom.roborazzi.ExperimentalRoborazziApi
import com.github.takahirom.roborazzi.captureRoboImage
import familyhub.app.model.AppModel
import familyhub.app.model.FakeAppEnvironment
import familyhub.app.theme.FamilyHubTheme
import familyhub.app.ui.AppRoot
import familyhub.fakehub.FakeHub
import familyhub.fakehub.Scenario
import familyhub.hubkit.client.HubOrigin
import kotlinx.coroutines.MainScope
import kotlinx.coroutines.cancel
import org.junit.After
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

/** O1 and O1a, in both themes. */
@OptIn(ExperimentalRoborazziApi::class)
@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(qualifiers = "w360dp-h720dp-xhdpi")
class OnboardingScreenshotTest {
    private val scope = MainScope()

    @After
    fun tearDown() = scope.cancel()

    @Test
    fun welcomeLight() = capture("onboarding_welcome_light", darkTheme = false)

    @Test
    fun welcomeDark() = capture("onboarding_welcome_dark", darkTheme = true)

    @Test
    fun welcomeWithKnownHubsLight() =
        capture("onboarding_welcome_hubs_light", darkTheme = false, known = listOf("https://home.example.org"))

    @Test
    fun welcomeWithALostKeyLight() = capture(
        "onboarding_welcome_key_lost_light",
        darkTheme = false,
        known = listOf("https://home.example.org"),
        lost = setOf("https://home.example.org"),
    )

    @Test
    fun linkedAddressLight() = capture("onboarding_address_linked_light", darkTheme = false) { model ->
        model.openAppLink("familyhub://open?hub=https://hub.example.org&kind=connect")
    }

    @Test
    fun pasteLight() = capture("onboarding_paste_light", darkTheme = false) { model ->
        model.openAppLink("familyhub://open?hub=https://hub.example.org&kind=device")
    }

    @Test
    @Config(qualifiers = "+ar-ldrtl")
    fun welcomeArabic() =
        capture("onboarding_welcome_arabic", darkTheme = false, known = listOf("https://home.example.org"))

    @Test
    @Config(fontScale = 2f)
    fun welcomeLargeType() =
        capture("onboarding_welcome_large_type", darkTheme = false, known = listOf("https://home.example.org"))

    private fun capture(
        name: String,
        darkTheme: Boolean,
        known: List<String> = emptyList(),
        lost: Set<String> = emptySet(),
        open: (AppModel) -> Unit = {},
    ) {
        val env = FakeAppEnvironment(
            listOf(FakeHub(Scenario.SignedOut)),
            known = known.map { HubOrigin.parse(it)!! },
            lost = lost.map { HubOrigin.parse(it)!! }.toSet(),
        )
        val model = AppModel(env, scope)
        open(model)
        shadowOf(Looper.getMainLooper()).idle()
        captureRoboImage("src/testDebug/screenshots/$name.png") {
            FamilyHubTheme(darkTheme = darkTheme) {
                Surface(Modifier.fillMaxSize()) { AppRoot(model, NoCamera) }
            }
        }
    }

    private object NoCamera : QrCamera {
        override fun isAvailable(context: android.content.Context) = false

        @androidx.compose.runtime.Composable
        override fun Preview(modifier: Modifier, onUnavailable: () -> Unit, onCode: (String) -> Unit) = Unit
    }
}
