package familyhub.app.ui.onboarding

import android.content.ActivityNotFoundException
import android.content.Context
import android.content.Intent
import android.provider.Settings
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import familyhub.app.R

/**
 * Android only: «Set screen lock» under the note that the device has none. A passkey's Keystore key needs the owner,
 * and the Keystore makes no such key without a secure screen lock (iOS has no counterpart: an iPhone without a passcode
 * fails the same way, without a way out).
 */
@Composable
internal fun ScreenLockButton() {
    val context = LocalContext.current
    TextButton(onClick = { openScreenLockSettings(context) }) { Text(stringResource(R.string.android_set_screen_lock)) }
}

/** The system's security settings, where «Screen lock» is; the Settings app itself on a device that has no such page. */
internal fun openScreenLockSettings(context: Context) {
    for (action in listOf(Settings.ACTION_SECURITY_SETTINGS, Settings.ACTION_SETTINGS)) {
        try {
            context.startActivity(Intent(action).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
            return
        } catch (_: ActivityNotFoundException) {
            // The next, more general page.
        }
    }
}
