package familyhub.app.ui.services

import android.app.Activity
import android.content.ActivityNotFoundException
import android.content.ClipData
import android.content.ClipDescription
import android.content.ClipboardManager
import android.content.Context
import android.content.ContextWrapper
import android.content.Intent
import android.os.PersistableBundle
import android.widget.Toast
import androidx.browser.customtabs.CustomTabsIntent
import androidx.core.net.toUri
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleOwner
import androidx.lifecycle.ProcessLifecycleOwner
import familyhub.app.R
import familyhub.app.model.InAppBrowser
import familyhub.app.model.UrlOpener
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.flowOf

/**
 * The Custom Tab over the app (the system's sign-in sheet, `WebSheet`, on iOS): the browser-key step's device link. A
 * Custom Tab says nothing when it closes, so [open] waits for the app itself: it stops when the tab shows, and is resumed
 * again when the person comes back (see [awaitReturn]).
 *
 * @param context the activity the tab opens over.
 * @param namesApp the page is told that this app opened it: Chrome sends `Referer: android-app://<package>/`. The hub
 *   lets a cross-site load of `/connect-app` through by it, and it survives a redirect of any other site, so only app
 *   connect's own pages may get it ([familyhub.app.model.AppConnectFlow]): never a link of someone else.
 * @param process the app's own lifecycle, not an activity's: a rotation or a re-made activity while the tab is open
 *   changes nothing in it.
 */
class CustomTabBrowser(
    private val context: Context,
    private val process: Lifecycle = ProcessLifecycleOwner.get().lifecycle,
    private val namesApp: Boolean = false,
) : InAppBrowser {
    override suspend fun open(url: String, sensitive: Boolean) {
        val builder = CustomTabsIntent.Builder().setShowTitle(true)
        // A one-time link is not to be shared from the tab's menu.
        if (sensitive) builder.setShareState(CustomTabsIntent.SHARE_STATE_OFF)
        val tab = builder.build()
        if (namesApp) tab.intent.putExtra(Intent.EXTRA_REFERRER, "android-app://${context.packageName}".toUri())
        // The tab is another app's activity: a task of its own starts from a context that is not an activity's.
        if (!context.isActivity()) tab.intent.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        try {
            tab.launchUrl(context, url.toUri())
        } catch (_: ActivityNotFoundException) {
            // No browser at all: nothing opened, nobody to wait for.
            Toast.makeText(context, R.string.android_no_browser, Toast.LENGTH_LONG).show()
            return
        }
        awaitReturn(process, (context as? LifecycleOwner)?.lifecycle)
    }

    internal companion object {
        /**
         * Waits until the app has gone to the background and is resumed again. The tab covers the app, so the app stops
         * first; it is resumed again when the tab is closed (back, or the close button).
         *
         * The activity's own lifecycle says it stops at once; the [process]'s waits 700 ms before it says so, and says
         * nothing when the tab is closed sooner. So the app has left when either stopped, and is back when the process
         * is resumed and the activity with it. An activity that was destroyed meanwhile (made again) is no longer
         * waited for: the process alone says when the app is back, after it stopped.
         */
        suspend fun awaitReturn(process: Lifecycle, activity: Lifecycle?) {
            val activityState = activity?.currentStateFlow ?: flowOf(Lifecycle.State.RESUMED)
            val states = combine(process.currentStateFlow, activityState) { p, a -> p to a }
            var left = false
            var processStopped = false
            states.first { (p, a) ->
                if (!p.isAtLeast(Lifecycle.State.STARTED)) processStopped = true
                if (processStopped || !a.isAtLeast(Lifecycle.State.STARTED)) left = true
                // A destroyed activity is back only once the process has stopped and resumed: it is destroyed while the
                // tab is open, and the process may not have said so yet.
                left && p == Lifecycle.State.RESUMED && (a == Lifecycle.State.RESUMED || (a == Lifecycle.State.DESTROYED && processStopped))
            }
        }
    }
}

/**
 * `ACTION_VIEW` for a link of Claude's (`UIApplication.open` on iOS): the Claude app opens it when it claims the link
 * (Android 12 and later only for a verified app link), else the default browser.
 *
 * @param context the activity the link is opened from.
 */
class ViewUrlOpener(private val context: Context) : UrlOpener {
    override fun open(url: String): Boolean {
        val view = Intent(Intent.ACTION_VIEW, url.toUri()).addCategory(Intent.CATEGORY_BROWSABLE)
        if (!context.isActivity()) view.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        return try {
            context.startActivity(view)
            true
        } catch (_: ActivityNotFoundException) {
            false
        }
    }
}

/** Puts [value] on the clipboard under [label]. A [sensitive] one is hidden in the system's preview of it (Android 13). */
fun copyToClipboard(context: Context, label: String, value: String, sensitive: Boolean = false) {
    val clip = ClipData.newPlainText(label, value)
    if (sensitive) clip.description.extras = PersistableBundle().apply { putBoolean(ClipDescription.EXTRA_IS_SENSITIVE, true) }
    context.getSystemService(ClipboardManager::class.java)?.setPrimaryClip(clip)
}

/** The context is an activity's, or wraps one (a themed context): a task of the app is there to open over. */
private tailrec fun Context.isActivity(): Boolean = when (this) {
    is Activity -> true
    is ContextWrapper -> baseContext.isActivity()
    else -> false
}
