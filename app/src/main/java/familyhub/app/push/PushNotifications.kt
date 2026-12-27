package familyhub.app.push

import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import androidx.core.app.NotificationCompat
import androidx.core.content.ContextCompat
import familyhub.app.MainActivity
import familyhub.app.R
import familyhub.hubkit.confirm.ConfirmFormat
import familyhub.hubkit.push.OpenedPush
import familyhub.hubkit.push.PushKind

/**
 * Plain notifications of the pushes: the opened words in one channel, and a tap that opens the app. The words follow
 * `AlertContent` of `fh:ios/FamilyHub/Push/AlertContent.swift` (family-hub v1.23.0): the sender is always the hub's name
 * of the module, never the module's own words. The channels, `quiet`, `collapse`, `urgent` and what a tap opens are
 * T7.4's; a call shows here as a notification until T7.5 makes it ring.
 */
class PushNotifications(private val context: Context) : PushHandler {
    /** In the app's language, also below Android 13 in a process without an activity. */
    private val words: Context = ContextCompat.getContextForLanguage(context)

    private class Content(val title: String, val text: String, val sender: String? = null)

    // A push that comes twice replaces its first.
    override fun show(push: OpenedPush) = post(push.seenKey, content(push), push.payload.t0)

    override fun showUnreadable() =
        post(UNREADABLE, Content(words.getString(R.string.app_name), words.getString(R.string.android_push_unreadable)))

    private fun content(push: OpenedPush): Content {
        val p = push.payload
        val sender = p.moduleName ?: p.module ?: words.getString(R.string.app_name)
        return when (p.kind) {
            PushKind.TEST -> if (push.call == null) {
                Content(words.getString(R.string.push_test_alert), words.getString(R.string.push_test_alert_body))
            } else {
                Content(words.getString(R.string.push_test_call), words.getString(R.string.push_test_call_speech))
            }
            PushKind.CONFIRM -> {
                val module = p.module?.let { ConfirmFormat.moduleLabel(p.moduleName, it) } ?: sender
                titled(p.title, module, words.getString(R.string.push_confirm_body, p.code.orEmpty()))
            }
            PushKind.ALERT, PushKind.CALL ->
                titled(p.title, sender, listOfNotNull(p.subtitle, p.body).joinToString("\n"))
        }
    }

    /** Without a title the sender is the title, and nothing more is needed beside it. */
    private fun titled(title: String?, sender: String, text: String) =
        if (title == null) Content(sender, text) else Content(title, text, sender)

    private fun post(tag: String, content: Content, at: Long? = null) {
        val manager = context.getSystemService(NotificationManager::class.java)
        // Made again each time: its name follows the app's language.
        manager.createNotificationChannel(
            NotificationChannel(CHANNEL, words.getString(R.string.push_alerts), NotificationManager.IMPORTANCE_DEFAULT),
        )
        val open = Intent(context, MainActivity::class.java)
            .setAction(Intent.ACTION_MAIN).addCategory(Intent.CATEGORY_LAUNCHER)
            .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        val notification = NotificationCompat.Builder(context, CHANNEL)
            .setSmallIcon(R.drawable.ic_bell)
            .setContentTitle(content.title)
            .setContentText(content.text)
            .setStyle(NotificationCompat.BigTextStyle().bigText(content.text))
            .setSubText(content.sender)
            .setContentIntent(PendingIntent.getActivity(context, 0, open, PendingIntent.FLAG_IMMUTABLE))
            .setAutoCancel(true)
            .setOnlyAlertOnce(true)
            .apply { at?.let { setWhen(it).setShowWhen(true) } }
            .build()
        // Without the person's permission the system drops it.
        manager.notify(tag, NOTIFICATION, notification)
    }

    companion object {
        /** The channel of the modules' and the hub's alerts. */
        const val CHANNEL = "alerts"

        private const val NOTIFICATION = 1
        private const val UNREADABLE = "unreadable"
    }
}
