package familyhub.app.push

import android.Manifest
import android.content.Context
import android.content.pm.PackageManager
import android.os.Build
import androidx.core.content.edit
import familyhub.app.model.NotificationPermission

/** `POST_NOTIFICATIONS` of the system. Android 12 and older has no such question: the app may show notifications. */
class LiveNotificationPermission(private val context: Context) : NotificationPermission {
    private val kept get() = context.getSharedPreferences(FILE, Context.MODE_PRIVATE)

    override val canAsk: Boolean
        get() = Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU &&
            context.checkSelfPermission(Manifest.permission.POST_NOTIFICATIONS) != PackageManager.PERMISSION_GRANTED &&
            !kept.getBoolean(ASKED, false)

    override fun asked() = kept.edit { putBoolean(ASKED, true) }

    private companion object {
        const val FILE = "pushes"
        const val ASKED = "asked"
    }
}
