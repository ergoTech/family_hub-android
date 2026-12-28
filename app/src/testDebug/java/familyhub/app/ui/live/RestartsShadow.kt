package familyhub.app.ui.live

import android.view.View
import android.view.inputmethod.InputMethodManager
import org.robolectric.annotation.Implementation
import org.robolectric.annotation.Implements
import org.robolectric.shadows.ShadowInputMethodManager

/** Counts how often the keyboard was told to start with a field afresh. */
@Implements(InputMethodManager::class)
class RestartsShadow : ShadowInputMethodManager() {
    var restarts = 0
        private set

    @Implementation
    override fun restartInput(view: View?) {
        restarts++
    }
}
