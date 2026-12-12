package familyhub.app

import android.content.Intent
import android.net.Uri
import familyhub.app.model.OnboardingStep
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.Robolectric
import org.robolectric.RobolectricTestRunner

/** The intents the manifest lets in: `familyhub://open` and a link shared as text. The app has no hub (`signed-out`). */
@RunWith(RobolectricTestRunner::class)
class MainActivityLinksTest {
    private val token = "A".repeat(43)

    private fun launch(intent: Intent) = Robolectric.buildActivity(
        MainActivity::class.java,
        intent.putExtra(DebugLaunch.EXTRA_HUB, "signed-out"),
    )

    private fun path(activity: MainActivity) = activity.app.model.rootOnboarding.path.toList()

    @Test
    fun anAppLinkOpensThePasteScreenForItsHub() {
        val intent = Intent(Intent.ACTION_VIEW, Uri.parse("familyhub://open?hub=https%3A%2F%2Fhub.example.org&kind=invite"))
        launch(intent).use { controller ->
            val step = path(controller.setup().get()).single()

            assertTrue(step is OnboardingStep.Paste)
            assertEquals("https://hub.example.org", (step as OnboardingStep.Paste).hub.string)
        }
    }

    @Test
    fun aTokenInTheSchemeIsNotPassedOn() {
        val intent = Intent(Intent.ACTION_VIEW, Uri.parse("familyhub://open?hub=https://hub.example.org&kind=device&t=$token"))
        launch(intent).use { controller ->
            val steps = path(controller.setup().get())

            assertTrue(steps.single() is OnboardingStep.Paste)
            assertFalse(steps.any { it is OnboardingStep.Link })
        }
    }

    @Test
    fun anHttpsLinkThatReachesTheActivityIsRefused() {
        val intent = Intent(Intent.ACTION_VIEW, Uri.parse("https://hub.example.org/join#t=$token"))
        launch(intent).use { controller -> assertTrue(path(controller.setup().get()).isEmpty()) }
    }

    @Test
    fun sharedTextWithAJoinLinkOpensItsFlow() {
        val intent = Intent(Intent.ACTION_SEND).setType("text/plain")
            .putExtra(Intent.EXTRA_TEXT, "https://hub.example.org/join#t=$token")
        launch(intent).use { controller ->
            val step = path(controller.setup().get()).single()

            assertTrue(step is OnboardingStep.Link)
            assertEquals("https://hub.example.org", (step as OnboardingStep.Link).link.hub.string)
        }
    }

    @Test
    fun aSharedImageIsIgnored() {
        val intent = Intent(Intent.ACTION_SEND).setType("image/png")
            .putExtra(Intent.EXTRA_TEXT, "https://hub.example.org/join#t=$token")
        launch(intent).use { controller -> assertTrue(path(controller.setup().get()).isEmpty()) }
    }

    @Test
    fun aLinkThatArrivesWhileTheAppRunsIsHandled() {
        launch(Intent(Intent.ACTION_MAIN)).use { controller ->
            val activity = controller.setup().get()
            assertTrue(path(activity).isEmpty())

            controller.newIntent(Intent(Intent.ACTION_VIEW, Uri.parse("familyhub://open?hub=https://hub.example.org&kind=recovery")))

            assertTrue(path(activity).single() is OnboardingStep.Paste)
        }
    }

    @Test
    fun anOldLaunchIntentFromTheRecentsListIsNotAFreshLink() {
        val intent = Intent(Intent.ACTION_VIEW, Uri.parse("familyhub://open?hub=https://hub.example.org&kind=invite"))
            .addFlags(Intent.FLAG_ACTIVITY_LAUNCHED_FROM_HISTORY)
        launch(intent).use { controller -> assertTrue(path(controller.setup().get()).isEmpty()) }
    }

    @Test
    fun aRecreatedActivityDoesNotHandleItsFirstIntentTwice() {
        val intent = Intent(Intent.ACTION_VIEW, Uri.parse("familyhub://open?hub=https://hub.example.org&kind=invite"))
        launch(intent).use { controller ->
            val activity = controller.setup().get()
            val model = activity.app.model
            // The person went back from the paste screen; a rotation must not bring it back.
            model.rootOnboarding.back()

            controller.recreate()

            assertTrue(model.rootOnboarding.path.isEmpty())
        }
    }
}
