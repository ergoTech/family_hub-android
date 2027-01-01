package familyhub.app.push

import android.Manifest
import android.app.NotificationManager
import android.content.Context
import android.content.pm.PackageManager
import android.os.Build
import androidx.core.app.NotificationManagerCompat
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

    override val allowed: Boolean get() = NotificationManagerCompat.from(context).areNotificationsEnabled()

    override val fullScreenCalls: Boolean
        get() = Build.VERSION.SDK_INT < Build.VERSION_CODES.UPSIDE_DOWN_CAKE ||
            context.getSystemService(NotificationManager::class.java).canUseFullScreenIntent()

    private companion object {
        const val FILE = "pushes"
        const val ASKED = "asked"
    }
}
