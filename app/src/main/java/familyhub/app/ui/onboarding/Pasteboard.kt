package familyhub.app.ui.onboarding

import android.content.ClipboardManager
import android.content.Context
import androidx.compose.runtime.Composable
import androidx.compose.runtime.compositionLocalOf
import androidx.compose.runtime.remember
import androidx.compose.ui.platform.LocalContext

/**
 * The clipboard, touched only by a tap on «Paste». Nothing reads it in the background, when a screen opens or on a
 * timer: a one-time link in it is a secret (`fh:ios/FamilyHub/Model/LinkInput.swift`, the system paste control, which
 * also reads only on a tap).
 */
interface Pasteboard {
    /** The text of the clipboard's first item, or null when it is empty or holds no text. */
    fun read(): String?

    /**
     * Empties the clipboard. Called as soon as its link was taken: the link is in the app's memory now, and a one-time
     * link left on the clipboard is readable by any app that gets the focus.
     */
    fun clear()
}

/** The device's clipboard. */
class SystemPasteboard(private val context: Context) : Pasteboard {
    private val manager: ClipboardManager?
        get() = context.getSystemService(ClipboardManager::class.java)

    override fun read(): String? {
        val clip = manager?.primaryClip?.takeIf { it.itemCount > 0 } ?: return null
        return clip.getItemAt(0).coerceToText(context)?.toString()
    }

    override fun clear() {
        manager?.clearPrimaryClip()
    }
}

/** Tests put their own clipboard here; null is the device's. */
val LocalPasteboard = compositionLocalOf<Pasteboard?> { null }

@Composable
fun rememberPasteboard(): Pasteboard {
    val context = LocalContext.current
    return LocalPasteboard.current ?: remember(context) { SystemPasteboard(context.applicationContext) }
}
