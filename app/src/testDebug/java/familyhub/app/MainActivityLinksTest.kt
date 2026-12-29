package familyhub.app

import android.app.Application
import android.content.Intent
import android.content.pm.PackageManager
import android.net.Uri
import android.os.Looper
import familyhub.app.push.NotificationTap
import familyhub.hubkit.push.PushDeviceEntry
import familyhub.hubkit.push.PushKind
import familyhub.hubkit.push.PushPayload
import familyhub.hubkit.push.PushSeal
import androidx.test.core.app.ApplicationProvider
import familyhub.app.model.OnboardingStep
import familyhub.app.model.SignInFlow
import familyhub.hubkit.client.HubOrigin
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.Robolectric
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows.shadowOf

/** The intents the manifest lets in: `familyhub://open`, `familyhub://connect` and a link shared as text. The app has no hub (`signed-out`). */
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

    /** Only the hub page's two addresses of the scheme are the app's, and no https link (App Links wait for a domain). */
    @Test
    fun theManifestClaimsOpenAndConnectOnly() {
        val application = ApplicationProvider.getApplicationContext<Application>()
        fun claimed(url: String) = application.packageManager.queryIntentActivities(
            Intent(Intent.ACTION_VIEW, Uri.parse(url)).addCategory(Intent.CATEGORY_BROWSABLE).setPackage(application.packageName),
            PackageManager.MATCH_DEFAULT_ONLY,
        ).isNotEmpty()

        assertTrue(claimed("familyhub://open?hub=https%3A%2F%2Fhub.example.org"))
        assertTrue(claimed("familyhub://connect?error=cancelled&state=x&iss=y"))
        assertFalse(claimed("familyhub://other"))
        assertFalse(claimed("https://hub.example.org/join#t=$token"))
    }

    /** The page's answer reaches O7 of the activity that is already open; this one waits for none, and says so. */
    @Test
    fun aConnectCallbackReachesTheOpenActivity() {
        launch(Intent(Intent.ACTION_MAIN)).use { controller ->
            val activity = controller.setup().get()
            activity.app.model.rootOnboarding.signIn(HubOrigin.parse("https://hub.example.org")!!)

            controller.newIntent(Intent(Intent.ACTION_VIEW, Uri.parse("familyhub://connect?code=$token&state=${"B".repeat(22)}&iss=https%3A%2F%2Fhub.example.org")))

            val flow = (path(activity).single() as OnboardingStep.SignIn).flow
            assertEquals(SignInFlow.Footnote.StartAgain, flow.footnote)
        }
    }

    /** A notification's intent, as a cold start and as a tap on the running app, sealed to the fake launch's entry. */
    private fun tap(url: String, id: String, key: ByteArray? = null): Intent {
        val hub = HubOrigin.parse("https://hub.example.org")!!
        val entry = DebugLaunch.pushEntries.entry(hub, "per_alice")
            ?: PushDeviceEntry.make(hub, "per_alice").also(DebugLaunch.pushEntries::save)
        val sealed = PushSeal.seal(
            PushPayload(hub = hub.string, kind = PushKind.ALERT, id = id, url = url),
            key ?: entry.sealKey, BuildConfig.APPLICATION_ID, entry.deviceId,
        )
        return NotificationTap.intent(
            ApplicationProvider.getApplicationContext<Application>(),
            mapOf("r" to entry.deviceId, "s" to sealed), id,
        )
    }

    @Test
    fun aTappedNotificationReachesTheModelAlsoFromAColdStart() {
        launch(tap("https://shop.example.net/a", "ntf_cold")).use { controller ->
            val model = controller.setup().get().app.model
            shadowOf(Looper.getMainLooper()).idle()
            assertEquals("https://shop.example.net/a", model.linking?.url)

            model.linking = null
            controller.newIntent(tap("https://shop.example.net/b", "ntf_warm"))
            shadowOf(Looper.getMainLooper()).idle()
            assertEquals("https://shop.example.net/b", model.linking?.url)
        }
    }

    /** The activity is exported: anybody can start it with such an intent, but nobody else can seal the push. */
    @Test
    fun aForgedNotificationIntentLeadsNowhere() {
        val forged = tap("https://evil.example.net/x", "ntf_forged", key = ByteArray(32) { 1 })
            .putExtra("url", "https://evil.example.net/x")
        launch(forged).use { controller ->
            val model = controller.setup().get().app.model
            shadowOf(Looper.getMainLooper()).idle()
            assertNull(model.linking)
            assertNull(model.opensLink)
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
