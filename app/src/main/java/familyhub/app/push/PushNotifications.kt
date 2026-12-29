package familyhub.app.push

import android.app.Notification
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
import familyhub.hubkit.push.PushSeen
import familyhub.hubkit.push.PushSeenStore
import java.time.Instant

/**
 * The notifications of the pushes. The words follow `AlertContent` of `fh:ios/FamilyHub/Push/AlertContent.swift`
 * (family-hub v1.23.0): the sender is always the hub's name of the module, never the module's own words.
 *
 * The channel says how loud one comes (`fh:docs/PUSH.md`, "Android"): [URGENT_CHANNEL] for `urgent` and for a call
 * that could not ring or be read aloud, [QUIET_CHANNEL] for `quiet` and for a push that came already within 24 hours ([seen]),
 * [CHANNEL] for the rest. A module's notifications are one group. A hub alert with `collapse` takes the place of the
 * earlier one of its group.
 */
class PushNotifications(
    private val context: Context,
    /** The notifications shown, so that a push that comes twice does not disturb twice. */
    private val seen: PushSeenStore,
    private val now: () -> Instant = Instant::now,
) : PushHandler {
    /** In the app's language, also below Android 13 in a process without an activity. */
    private val words: Context = ContextCompat.getContextForLanguage(context)

    private val manager: NotificationManager = context.getSystemService(NotificationManager::class.java)

    private class Content(val title: String, val text: String, val sender: String? = null)

    /** A module's notifications of one hub. */
    private class Group(val key: String, val name: String)

    override fun show(push: OpenedPush, sealed: Map<String, String>) {
        val p = push.payload
        val at = now()
        val first = seen.markFirst(push.seenKey, at.plus(PushSeen.ALERT_WINDOW), at)
        val rings = p.kind == PushKind.CALL || (p.kind == PushKind.TEST && push.call != null)
        val channel = when {
            !first || p.quiet -> QUIET_CHANNEL
            p.urgent || rings -> URGENT_CHANNEL
            else -> CHANNEL
        }
        val collapse = p.collapse?.takeIf { p.kind == PushKind.ALERT }
        val tag = if (collapse == null) push.seenKey else PushSeen.key(push.origin, "collapse|$collapse")
        // A late copy of an earlier alert of the group (a «down» after its «restored») does not take the later one's place.
        val t0 = p.t0
        if (collapse != null && t0 != null && manager.activeNotifications.any { it.tag == tag && it.notification.`when` > t0 }) {
            return
        }
        val group = p.module?.takeIf { p.kind != PushKind.TEST }
            ?.let { Group(PushSeen.key(push.origin, "module|$it"), p.moduleName ?: it) }
        // It sounds also in the place of an earlier one of its group, as on iOS; a repeat is on the quiet channel anyway.
        post(tag, channel, content(push), tap(sealed, push.seenKey), group, p.t0, onlyOnce = false)
    }

    override fun showUnreadable() = post(
        UNREADABLE, CHANNEL,
        Content(words.getString(R.string.app_name), words.getString(R.string.android_push_unreadable)), open(),
    )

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
            PushKind.ALERT -> titled(p.title, sender, listOfNotNull(p.subtitle, p.body).joinToString("\n"))
            // What the call would have said, when it says more than its title.
            PushKind.CALL -> titled(p.title, sender, listOfNotNull(p.subtitle, p.speech ?: p.body).joinToString("\n"))
        }
    }

    /** Without a title the sender is the title, and nothing more is needed beside it. */
    private fun titled(title: String?, sender: String, text: String) =
        if (title == null) Content(sender, text) else Content(title, text, sender)

    /** A tap that only opens the app. */
    private fun open(): PendingIntent = PendingIntent.getActivity(
        context, 0,
        Intent(context, MainActivity::class.java)
            .setAction(Intent.ACTION_MAIN).addCategory(Intent.CATEGORY_LAUNCHER)
            .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK),
        PendingIntent.FLAG_IMMUTABLE,
    )

    /** A tap that goes where the push leads; a push sent again, sealed anew, replaces what the earlier one carried. */
    private fun tap(sealed: Map<String, String>, key: String): PendingIntent = PendingIntent.getActivity(
        context, 0, NotificationTap.intent(context, sealed, key),
        PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT,
    )

    private fun post(
        tag: String,
        channel: String,
        content: Content,
        tap: PendingIntent,
        group: Group? = null,
        at: Long? = null,
        onlyOnce: Boolean = true,
    ) {
        createChannels()
        val notification = builder(channel, content.title, content.text)
            .setStyle(NotificationCompat.BigTextStyle().bigText(content.text))
            .setSubText(content.sender)
            .setContentIntent(tap)
            .setOnlyAlertOnce(onlyOnce)
            .setGroup(group?.key)
            .apply { at?.let { setWhen(it).setShowWhen(true) } }
            .build()
        // Without the person's permission the system drops it.
        manager.notify(tag, NOTIFICATION, notification)
        group?.let { summarize(it, channel) }
    }

    /**
     * The summary Android needs to show a group as one. It never sounds itself. It is posted on the channel of the
     * loudest notification it has had, so that a quiet one does not move an urgent group down.
     */
    private fun summarize(group: Group, channel: String) {
        val shown = manager.activeNotifications.firstOrNull { it.tag == group.key && it.id == SUMMARY }
        if (shown != null && LOUDNESS.indexOf(shown.notification.channelId) >= LOUDNESS.indexOf(channel)) return
        val summary = builder(channel, group.name, null)
            .setContentIntent(open())
            .setGroup(group.key)
            .setGroupSummary(true)
            .build()
        manager.notify(group.key, SUMMARY, summary)
    }

    /**
     * A locked screen shows the words only where the person's settings let it show sensitive content; else it shows
     * [Notification.publicVersion], which says nothing of the push.
     */
    private fun builder(channel: String, title: String, text: String?): NotificationCompat.Builder =
        NotificationCompat.Builder(context, channel)
            .setSmallIcon(R.drawable.ic_bell)
            .setContentTitle(title)
            .setContentText(text)
            .setAutoCancel(true)
            .setOnlyAlertOnce(true)
            .setGroupAlertBehavior(NotificationCompat.GROUP_ALERT_CHILDREN)
            .setVisibility(NotificationCompat.VISIBILITY_PRIVATE)
            .setPublicVersion(
                NotificationCompat.Builder(context, channel)
                    .setSmallIcon(R.drawable.ic_bell)
                    .setContentTitle(words.getString(R.string.app_name))
                    .setContentText(words.getString(R.string.android_push_unreadable))
                    .build(),
            )

    /** Made again each time: their names follow the app's language. What the person changed of them stays. */
    private fun createChannels() {
        fun channel(id: String, name: Int, importance: Int) =
            NotificationChannel(id, words.getString(name), importance)
        manager.createNotificationChannels(
            listOf(
                channel(URGENT_CHANNEL, R.string.android_push_channel_urgent, NotificationManager.IMPORTANCE_HIGH),
                channel(CHANNEL, R.string.push_alerts, NotificationManager.IMPORTANCE_DEFAULT),
                channel(QUIET_CHANNEL, R.string.android_push_channel_quiet, NotificationManager.IMPORTANCE_LOW),
            ),
        )
    }

    companion object {
        /** The channel of the modules' and the hub's ordinary alerts. */
        const val CHANNEL = "alerts"

        /** Sounds and pops up. */
        const val URGENT_CHANNEL = "urgent"

        /** No sound, no vibration, no pop-up. */
        const val QUIET_CHANNEL = "quiet"

        private val LOUDNESS = listOf(QUIET_CHANNEL, CHANNEL, URGENT_CHANNEL)

        private const val NOTIFICATION = 1
        private const val SUMMARY = 2
        private const val UNREADABLE = "unreadable"
    }
}
