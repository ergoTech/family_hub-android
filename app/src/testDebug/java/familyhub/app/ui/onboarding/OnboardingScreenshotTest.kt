package familyhub.app.ui.onboarding

import android.os.Looper
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.material3.Surface
import androidx.compose.ui.Modifier
import com.github.takahirom.roborazzi.ExperimentalRoborazziApi
import com.github.takahirom.roborazzi.captureRoboImage
import familyhub.app.model.AppModel
import familyhub.app.model.FakeAppEnvironment
import familyhub.app.model.FakeWebSheet
import familyhub.app.model.OnboardingStep
import familyhub.app.theme.FamilyHubTheme
import familyhub.app.ui.AppRoot
import familyhub.fakehub.FakeAppAttester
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

/** O1 and O1a, in both themes, and O7 through the hub's website. */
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

    @Test
    fun signInThroughTheSiteLight() = capture("onboarding_signin_site_light", darkTheme = false, conditions = appConnect) { model ->
        model.rootOnboarding.signIn(HubOrigin.parse(FakeHub.DEFAULT_ORIGIN)!!)
    }

    /** Back from the website without connecting: how else to connect this device, not an error. */
    @Test
    fun signInSiteLeftLight() = capture("onboarding_signin_site_left_light", darkTheme = false, conditions = appConnect, behavior = FakeWebSheet.Behavior.Close) { model ->
        model.rootOnboarding.signIn(HubOrigin.parse(FakeHub.DEFAULT_ORIGIN)!!)
        shadowOf(Looper.getMainLooper()).idle()
        (model.rootOnboarding.path.last() as OnboardingStep.SignIn).flow.connectThroughSite()
    }

    /** The longest footnote of the screen, over the button. */
    @Test
    fun signInTheHubRefusedDark() = capture("onboarding_signin_not_accepted_dark", darkTheme = true, conditions = appConnect) { model ->
        model.rootOnboarding.signIn(HubOrigin.parse(FakeHub.DEFAULT_ORIGIN)!!)
        shadowOf(Looper.getMainLooper()).idle()
        hub.update { it.copy(androidKeyAttestation = true) }
        (model.rootOnboarding.path.last() as OnboardingStep.SignIn).flow.connectThroughSite()
    }

    /** The phone had nothing to prove the app with: the button tries that part again. */
    @Test
    fun signInTheAttestationFailedLight() = capture(
        "onboarding_signin_attest_failed_light",
        darkTheme = false,
        conditions = appConnect.copy(androidKeyAttestation = true),
        attester = FakeAppAttester(FakeAppAttester.Behavior.Fails),
    ) { model ->
        model.rootOnboarding.signIn(HubOrigin.parse(FakeHub.DEFAULT_ORIGIN)!!)
        shadowOf(Looper.getMainLooper()).idle()
        (model.rootOnboarding.path.last() as OnboardingStep.SignIn).flow.connectThroughSite()
    }

    private val appConnect = FakeHub.Conditions(appConnect = true)

    private lateinit var hub: FakeHub

    private fun capture(
        name: String,
        darkTheme: Boolean,
        known: List<String> = emptyList(),
        lost: Set<String> = emptySet(),
        conditions: FakeHub.Conditions = FakeHub.Conditions(),
        behavior: FakeWebSheet.Behavior = FakeWebSheet.Behavior.Approve,
        attester: FakeAppAttester = FakeAppAttester(),
        open: (AppModel) -> Unit = {},
    ) {
        hub = FakeHub(Scenario.SignedOut, conditions)
        val env = FakeAppEnvironment(
            listOf(hub),
            webSheet = FakeWebSheet(listOf(hub), behavior),
            attester = attester,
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
