package familyhub.app.ui

import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.hapticfeedback.HapticFeedback
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.platform.LocalHapticFeedback

// The haptics of `fh:ios/README.md` («Haptics»), family-hub v1.16.0, as Android's own constants. The view performs them,
// so the system's «touch feedback» setting turns them off.

/** Something was done: a saved change, a new device, a finished link. */
fun HapticFeedback.success() = performHapticFeedback(HapticFeedbackType.Confirm)

/** Something was taken away (a revoke, a removal), or the connection was lost. Android has no «warning» of its own. */
fun HapticFeedback.warning() = performHapticFeedback(HapticFeedbackType.LongPress)

/** Something failed. */
fun HapticFeedback.failure() = performHapticFeedback(HapticFeedbackType.Reject)

/** A value went to the clipboard: the light tap of a copy button. */
fun HapticFeedback.copied() = performHapticFeedback(HapticFeedbackType.ContextClick)

/** Plays [play] once when this enters the screen with [event], not again after a rotation. */
@Composable
fun HapticOnce(event: Any, play: HapticFeedback.() -> Unit) {
    val haptic = LocalHapticFeedback.current
    val name = event.toString()
    var played by rememberSaveable { mutableStateOf<String?>(null) }
    LaunchedEffect(name) {
        if (played != name) {
            played = name
            haptic.play()
        }
    }
}
