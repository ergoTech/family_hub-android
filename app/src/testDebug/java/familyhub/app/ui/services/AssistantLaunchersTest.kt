package familyhub.app.ui.services

import android.app.Application
import android.content.ClipboardManager
import android.content.Context
import android.content.Intent
import android.net.Uri
import androidx.browser.customtabs.CustomTabsIntent
import androidx.core.content.IntentCompat
import androidx.core.net.toUri
import androidx.fragment.app.FragmentActivity
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleOwner
import androidx.lifecycle.LifecycleRegistry
import androidx.test.core.app.ApplicationProvider
import familyhub.app.R
import familyhub.app.model.LiveAppEnvironment
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.Robolectric
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows.shadowOf
import org.robolectric.shadows.ShadowToast

/**
 * C4's Android side: what the Custom Tab and the system opener start, and when the Custom Tab counts as closed (the app
 * is resumed again). The iPhone app has no such case: its browser says when it closes.
 */
@RunWith(RobolectricTestRunner::class)
class AssistantLaunchersTest {
    private val application: Application = ApplicationProvider.getApplicationContext()

    /** A lifecycle the test moves by hand, in the place of the process's. */
    private fun lifecycle(state: Lifecycle.State): LifecycleRegistry {
        val owner = object : LifecycleOwner {
            lateinit var registry: LifecycleRegistry
            override val lifecycle: Lifecycle get() = registry
        }
        owner.registry = LifecycleRegistry.createUnsafe(owner)
        owner.registry.currentState = state
        return owner.registry
    }

    @Test
    fun theCustomTabIsAViewOfTheLinkInTheBrowser() = runBlocking {
        val job = launch(Dispatchers.Unconfined) {
            CustomTabBrowser(application, lifecycle(Lifecycle.State.RESUMED)).open("https://hub.example.org/")
        }

        val started = shadowOf(application).nextStartedActivity
        assertEquals(Intent.ACTION_VIEW, started.action)
        assertEquals("https://hub.example.org/", started.dataString)
        assertTrue("a Custom Tab, not a plain view", started.hasExtra(CustomTabsIntent.EXTRA_SESSION))
        // Started from a context that is not an activity's: a task of its own.
        assertTrue(started.flags and Intent.FLAG_ACTIVITY_NEW_TASK != 0)
        assertTrue("the tab is open: the call waits for the person", job.isActive)
        job.cancel()
    }

    @Test
    fun aDeviceWithoutABrowserSaysSoAndNobodyIsWaitedFor() = runBlocking {
        shadowOf(application).checkActivities(true)
        val job = launch(Dispatchers.Unconfined) {
            CustomTabBrowser(application, lifecycle(Lifecycle.State.RESUMED)).open("https://hub.example.org/")
        }
        assertTrue(job.isCompleted)
        assertEquals(application.getString(R.string.android_no_browser), ShadowToast.getTextOfLatestToast())
    }

    @Test
    fun aDeviceLinkTabCannotBeShared() = runBlocking {
        val job = launch(Dispatchers.Unconfined) {
            CustomTabBrowser(application, lifecycle(Lifecycle.State.RESUMED)).open("https://hub.example.org/join#t=x", sensitive = true)
        }
        val started = shadowOf(application).nextStartedActivity
        assertEquals(CustomTabsIntent.SHARE_STATE_OFF, started.getIntExtra(CustomTabsIntent.EXTRA_SHARE_STATE, -1))
        job.cancel()
    }

    /**
     * The hub lets a cross-site load of `/connect-app` through by the referrer `android-app://<package>`, and a redirect of
     * any site keeps it: only the browser app connect opens names the app.
     */
    @Test
    fun onlyTheTabThatIsAskedToNamesTheApp() = runBlocking {
        for (sensitive in listOf(false, true)) {
            val job = launch(Dispatchers.Unconfined) {
                CustomTabBrowser(application, lifecycle(Lifecycle.State.RESUMED)).open("https://other.example.net/", sensitive)
            }
            assertFalse("sensitive=$sensitive", shadowOf(application).nextStartedActivity.hasExtra(Intent.EXTRA_REFERRER))
            job.cancel()
        }
        val job = launch(Dispatchers.Unconfined) {
            CustomTabBrowser(application, lifecycle(Lifecycle.State.RESUMED), namesApp = true).open("https://hub.example.org/connect-app")
        }
        assertEquals("android-app://${application.packageName}".toUri(), referrer(shadowOf(application).nextStartedActivity))
        job.cancel()
    }

    private fun referrer(intent: Intent): Uri? = IntentCompat.getParcelableExtra(intent, Intent.EXTRA_REFERRER, Uri::class.java)

    /** App connect's tab as the live app makes it, on the hub's own page. */
    @Test
    fun appConnectsTabNamesTheApp() = runBlocking {
        val activity = Robolectric.buildActivity(FragmentActivity::class.java).setup().get()
        val env = LiveAppEnvironment(application).apply { promptHost = activity }
        val job = launch(Dispatchers.Unconfined) { env.webSheet.open("https://hub.example.org/connect-app#c=x&s=y") }

        val started = shadowOf(activity).nextStartedActivity
        assertEquals("https://hub.example.org/connect-app#c=x&s=y", started.dataString)
        assertEquals("android-app://${application.packageName}".toUri(), referrer(started))
        assertEquals(CustomTabsIntent.SHARE_STATE_OFF, started.getIntExtra(CustomTabsIntent.EXTRA_SHARE_STATE, -1))
        job.cancel()
    }

    @Test
    fun theProcessStoppingAndResumingIsTheTabClosing() = runBlocking {
        val process = lifecycle(Lifecycle.State.RESUMED)
        val job = launch(Dispatchers.Unconfined, start = CoroutineStart.UNDISPATCHED) { CustomTabBrowser.awaitReturn(process, null) }
        assertTrue(job.isActive)

        // A dialog or a prompt over the app pauses it, and resumes it: not a trip to the browser.
        process.currentState = Lifecycle.State.STARTED
        process.currentState = Lifecycle.State.RESUMED
        assertTrue("paused only", job.isActive)

        process.currentState = Lifecycle.State.CREATED
        assertTrue("the tab covers the app", job.isActive)
        process.currentState = Lifecycle.State.STARTED
        assertTrue("started, not resumed yet", job.isActive)
        process.currentState = Lifecycle.State.RESUMED
        assertTrue("the tab was closed", job.isCompleted)
    }

    @Test
    fun aTabClosedBeforeTheProcessSaidItStoppedIsStillAReturn() = runBlocking {
        val process = lifecycle(Lifecycle.State.RESUMED)
        val activity = lifecycle(Lifecycle.State.RESUMED)
        val job = launch(Dispatchers.Unconfined, start = CoroutineStart.UNDISPATCHED) { CustomTabBrowser.awaitReturn(process, activity) }

        // The activity stops at once; the process waits 700 ms, and the person closed the tab sooner.
        activity.currentState = Lifecycle.State.CREATED
        assertTrue("the tab covers the activity", job.isActive)
        activity.currentState = Lifecycle.State.STARTED
        assertTrue("started, not resumed yet", job.isActive)
        activity.currentState = Lifecycle.State.RESUMED
        assertTrue("the process never stopped, the activity is back", job.isCompleted)
    }

    @Test
    fun anActivityMadeAgainWhileTheTabIsOpenIsNotWaitedFor() = runBlocking {
        val process = lifecycle(Lifecycle.State.RESUMED)
        val activity = lifecycle(Lifecycle.State.RESUMED)
        val job = launch(Dispatchers.Unconfined, start = CoroutineStart.UNDISPATCHED) { CustomTabBrowser.awaitReturn(process, activity) }

        activity.currentState = Lifecycle.State.DESTROYED
        process.currentState = Lifecycle.State.CREATED
        assertTrue(job.isActive)
        process.currentState = Lifecycle.State.STARTED
        process.currentState = Lifecycle.State.RESUMED
        assertTrue("the process says the app is back", job.isCompleted)
    }

    @Test
    fun claudesLinkIsAViewThatOpensTheAppOrTheBrowser() {
        val url = "https://claude.ai/customize/connectors?modal=add-custom-connector"
        assertTrue(ViewUrlOpener(application).open(url))

        val started = shadowOf(application).nextStartedActivity
        assertEquals(Intent.ACTION_VIEW, started.action)
        assertEquals(url, started.dataString)
        assertTrue(started.categories.contains(Intent.CATEGORY_BROWSABLE))
        assertFalse("someone else's link never names the app", started.hasExtra(Intent.EXTRA_REFERRER))
    }

    @Test
    fun aLinkNothingCanOpenSaysSo() {
        val refusing = object : android.content.ContextWrapper(application) {
            override fun startActivity(intent: Intent?) = throw android.content.ActivityNotFoundException()
        }
        assertFalse(ViewUrlOpener(refusing).open("https://claude.ai/"))
    }

    @Test
    fun copyingPutsTheAddressOnTheClipboard() {
        copyToClipboard(application, "Connection address", "https://hub.example.org/mcp/school")

        val clip = application.getSystemService(Context.CLIPBOARD_SERVICE).let { it as ClipboardManager }.primaryClip
        assertNotNull(clip)
        assertEquals("https://hub.example.org/mcp/school", clip!!.getItemAt(0).text.toString())
        assertNull(shadowOf(application).nextStartedActivity)
    }
}
