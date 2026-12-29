package familyhub.app.ui

import android.view.Window
import android.view.WindowManager
import androidx.activity.compose.LocalActivity
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import java.util.WeakHashMap

/**
 * The window shows in no screenshot, recording or list of recent apps while this is on screen. Counted by window: the
 * flag goes with the last screen that asked for it, so one that closes does not uncover another.
 */
@Composable
internal fun SecureWindow() {
    val window = LocalActivity.current?.window ?: return
    DisposableEffect(window) {
        val holders = (secured[window] ?: 0) + 1
        secured[window] = holders
        if (holders == 1) window.addFlags(WindowManager.LayoutParams.FLAG_SECURE)
        onDispose {
            val left = (secured[window] ?: 1) - 1
            if (left > 0) {
                secured[window] = left
            } else {
                secured.remove(window)
                window.clearFlags(WindowManager.LayoutParams.FLAG_SECURE)
            }
        }
    }
}

/** The screens that hold each window secure. Main thread only. */
private val secured = WeakHashMap<Window, Int>()
