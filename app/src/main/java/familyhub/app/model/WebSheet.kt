package familyhub.app.model

import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.async
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.selects.select

/**
 * The browser over the app where app connect opens a hub's page (`WebSheet` of
 * `fh:ios/FamilyHub/Model/AppEnvironment.swift`): it shows the page and answers the URL the page sends to the app's
 * scheme. Main thread only.
 */
interface WebSheet {
    /**
     * Opens [url] and waits for the page's `familyhub://connect?…`.
     *
     * @return the callback as it came, unchecked; null when the person came back without one, or no browser could show
     *   the page (the sheet has said so).
     */
    suspend fun open(url: String): String?

    /**
     * The system handed the app a `familyhub://connect?…`. Any app or page can send one: it is only passed on.
     *
     * @return whether an [open] waited for it.
     */
    fun receive(callback: String): Boolean

    /** Shows nothing: an environment without a browser. */
    object None : WebSheet {
        override suspend fun open(url: String): String? = null

        override fun receive(callback: String): Boolean = false
    }
}

/**
 * [WebSheet] on a Custom Tab. The system's sheet of iOS hands the callback to the session that opened it; here it comes
 * as an intent of the app's scheme ([receive], from `MainActivity`), and a tab that was closed is known by the app being
 * in front again ([InAppBrowser.open] returns).
 *
 * What waits is in memory only, as the attempt's verifier is: when the system ends the app's process while the tab is
 * open, the callback finds nobody ([receive] answers false), and the person starts again.
 *
 * @param browser the Custom Tab over the activity in front; null when there is none.
 */
class CustomTabSheet(private val browser: () -> InAppBrowser?) : WebSheet {
    private var waiting: CompletableDeferred<String>? = null

    override suspend fun open(url: String): String? {
        val browser = browser() ?: return null
        val callback = CompletableDeferred<String>()
        waiting = callback
        try {
            return coroutineScope {
                val closed = async { browser.open(url, sensitive = true) }
                // The callback first: the system delivers its intent before it resumes the activity, and both may be
                // there by the time this runs.
                select {
                    callback.onAwait { it }
                    closed.onAwait { null }
                }.also { closed.cancel() }
            }
        } finally {
            if (waiting === callback) waiting = null
        }
    }

    override fun receive(callback: String): Boolean = waiting?.complete(callback) ?: false
}
