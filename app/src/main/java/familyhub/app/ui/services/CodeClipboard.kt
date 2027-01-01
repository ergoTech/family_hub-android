package familyhub.app.ui.services

import android.content.ClipDescription
import android.content.ClipboardManager
import android.content.Context
import android.os.SystemClock
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalWindowInfo
import kotlinx.coroutines.delay

/**
 * A setup code on the clipboard (`fh:docs/CONTRACT.md`, "Setup codes"): copied only by the code's own «Copy», as a
 * sensitive clip (the system's preview and the keyboard's history leave it out), and taken off again [KEEP_MS] later,
 * as the iPhone's copy expires. Android lets an app read the clipboard only while its window has the focus, so the code
 * goes once the app is in front past that time ([Cleaner]), and only while the clipboard still holds it: what the person
 * copied since stays, and is never read (only its description is looked at, which shows no "pasted" notice). The time
 * is kept in memory only: after the process dies, the clip is left to the system.
 */
object CodeClipboard {
    /** How long a copied code stays on the clipboard. */
    const val KEEP_MS = 10 * 60 * 1000L

    /**
     * The clip this app put on the clipboard last: its label, the system's timestamp of it (0 when the system gives none),
     * and when ([SystemClock.elapsedRealtime], which counts sleep too).
     */
    private class Held(val label: String, val stamp: Long, val at: Long)

    private var held: Held? by mutableStateOf(null)

    /** Copies [code] as a sensitive clip named [label]. */
    fun copy(context: Context, label: String, code: String, now: Long = SystemClock.elapsedRealtime()) {
        copyToClipboard(context, label = label, value = code, sensitive = true)
        val stamp = context.getSystemService(ClipboardManager::class.java)?.primaryClipDescription?.timestamp ?: 0
        held = Held(label, stamp, now)
    }

    /** How long until the held code is due to go; null while none is held. */
    fun dueIn(now: Long = SystemClock.elapsedRealtime()): Long? = held?.let { (it.at + KEEP_MS - now).coerceAtLeast(0) }

    /**
     * Takes the held code off the clipboard once it is due, if the clipboard still holds it. Call it only while the app's
     * window has the focus: otherwise the system shows the app an empty clipboard.
     */
    fun clearIfDue(context: Context, now: Long = SystemClock.elapsedRealtime()) {
        val mine = held?.takeIf { now - it.at >= KEEP_MS } ?: return
        held = null
        val manager = context.getSystemService(ClipboardManager::class.java) ?: return
        val description = manager.primaryClipDescription ?: return
        val same = description.label?.toString() == mine.label &&
            description.extras?.getBoolean(ClipDescription.EXTRA_IS_SENSITIVE) == true &&
            (mine.stamp == 0L || description.timestamp == mine.stamp)
        if (same) manager.clearPrimaryClip()
    }

    /** At the app's root: while the window has the focus, the held code goes as soon as it is due. */
    @Composable
    fun Cleaner() {
        val context = LocalContext.current.applicationContext
        val focused = LocalWindowInfo.current.isWindowFocused
        val held = held
        LaunchedEffect(focused, held) {
            if (!focused || held == null) return@LaunchedEffect
            delay(dueIn() ?: return@LaunchedEffect)
            clearIfDue(context)
        }
    }
}
