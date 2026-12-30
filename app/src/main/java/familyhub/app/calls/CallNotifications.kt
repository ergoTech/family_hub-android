package familyhub.app.calls

import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.Context
import android.media.AudioAttributes
import android.provider.Settings
import androidx.core.app.NotificationCompat
import androidx.core.app.Person
import androidx.core.content.ContextCompat
import familyhub.app.R

/**
 * The notification of a call: the ring itself, as Android plays no ringtone for an app's own call, and the buttons over
 * other apps. On a locked or dark screen it opens [CallActivity] in its place.
 *
 * It shows its words on a locked screen whatever the person's setting for sensitive notifications says, as every call
 * does: without them nobody could tell whether to answer.
 */
class CallNotifications(private val context: Context) {
    /** In the app's language, also below Android 13 in a process without an activity. */
    private val words: Context = ContextCompat.getContextForLanguage(context)

    /** @param call null: what a service that has no call left shows until it is gone. */
    fun of(call: ShownCall?): Notification {
        createChannels()
        val rings = call?.phase == ShownCall.Phase.Ringing
        val builder = NotificationCompat.Builder(context, if (rings) RING_CHANNEL else ACTIVE_CHANNEL)
            .setSmallIcon(R.drawable.ic_call)
            .setContentTitle(call?.caller ?: words.getString(R.string.app_name))
            .setContentText(call?.handle)
            .setCategory(NotificationCompat.CATEGORY_CALL)
            .setVisibility(NotificationCompat.VISIBILITY_PUBLIC)
            .setOngoing(true)
            .setShowWhen(false)
            // At once: the system may hold a service's notification back for ten seconds.
            .setForegroundServiceBehavior(NotificationCompat.FOREGROUND_SERVICE_IMMEDIATE)
        if (call == null || call.phase == ShownCall.Phase.Ending) return builder.build()
        val screen = PendingIntent.getActivity(
            context, 0, CallActivity.intent(context), PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT,
        )
        val person = Person.Builder().setName(call.caller).setImportant(true).build()
        val end = button(CallService.ACTION_HANG_UP, call)
        builder.setContentIntent(screen).addPerson(person)
        if (!rings) return builder.setStyle(NotificationCompat.CallStyle.forOngoingCall(person, end)).build()
        // The system opens the screen only where the app may (NotificationManager.canUseFullScreenIntent, Android 14). Asked
        // and refused, it keeps the heads-up on the screen while the call rings; not asked, it would hide it in seconds.
        return builder.setStyle(NotificationCompat.CallStyle.forIncomingCall(person, end, button(CallService.ACTION_ANSWER, call)))
            .setFullScreenIntent(screen, true)
            .build()
            // The ringtone again and again, until the notification changes.
            .apply { flags = flags or Notification.FLAG_INSISTENT }
    }

    private fun button(action: String, call: ShownCall): PendingIntent = PendingIntent.getService(
        context, 0, CallService.intent(context, action, call.id), PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT,
    )

    /** Made again each time: their names follow the app's language. What the person changed of them stays. */
    private fun createChannels() {
        val ring = NotificationChannel(RING_CHANNEL, words.getString(R.string.push_calls), NotificationManager.IMPORTANCE_HIGH)
        ring.setSound(
            Settings.System.DEFAULT_RINGTONE_URI,
            AudioAttributes.Builder()
                .setUsage(AudioAttributes.USAGE_NOTIFICATION_RINGTONE)
                .setContentType(AudioAttributes.CONTENT_TYPE_SONIFICATION)
                .build(),
        )
        ring.enableVibration(true)
        ring.vibrationPattern = VIBRATION
        val active = NotificationChannel(
            ACTIVE_CHANNEL, words.getString(R.string.android_call_channel_active), NotificationManager.IMPORTANCE_LOW,
        )
        context.getSystemService(NotificationManager::class.java).createNotificationChannels(listOf(ring, active))
    }

    companion object {
        /** Rings with the phone's ringtone. */
        const val RING_CHANNEL = "calls"

        /** Silent: a call that is answered or ends. */
        const val ACTIVE_CHANNEL = "calls-active"

        private val VIBRATION = longArrayOf(0, 1_000, 1_000)
    }
}
