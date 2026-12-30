package familyhub.app.calls

import android.app.Notification
import android.app.NotificationManager
import android.content.Context
import android.media.AudioAttributes
import android.provider.Settings
import familyhub.app.R
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.Shadows.shadowOf
import java.util.UUID

/** The notification of a call in each of its phases. How the system draws and rings it is `CallScenarios`' to check. */
@RunWith(RobolectricTestRunner::class)
class CallNotificationsTest {
    private val context: Context = RuntimeEnvironment.getApplication()
    private val manager = context.getSystemService(NotificationManager::class.java)
    private val ringing = ShownCall(UUID.randomUUID(), "Pick up Bella", "School diary", ShownCall.Phase.Ringing)

    private fun of(call: ShownCall?) = CallNotifications(context).of(call)

    private fun action(n: Notification, extra: String) =
        shadowOf(n.extras.getParcelable(extra, android.app.PendingIntent::class.java)).savedIntent

    @Test
    fun aRingingCallRingsAndOpensItsScreen() {
        val n = of(ringing)
        assertEquals("android.app.Notification\$CallStyle", n.extras.getString(Notification.EXTRA_TEMPLATE))
        assertEquals("School diary", n.extras.getCharSequence(Notification.EXTRA_TEXT).toString())
        assertEquals(Notification.CATEGORY_CALL, n.category)
        assertNotEquals("the ringtone goes on", 0, n.flags and Notification.FLAG_INSISTENT)
        assertEquals("a repeat of the notification rings again", 0, n.flags and Notification.FLAG_ONLY_ALERT_ONCE)
        assertEquals("familyhub.app.calls.CallActivity", shadowOf(n.fullScreenIntent).savedIntent.component!!.className)

        val channel = manager.getNotificationChannel(n.channelId)
        assertEquals(NotificationManager.IMPORTANCE_HIGH, channel.importance)
        assertEquals(Settings.System.DEFAULT_RINGTONE_URI, channel.sound)
        assertEquals(AudioAttributes.USAGE_NOTIFICATION_RINGTONE, channel.audioAttributes.usage)
        assertEquals(context.getString(R.string.push_calls), channel.name)
    }

    @Test
    fun itsButtonsNameTheCall() {
        val n = of(ringing)
        val answer = action(n, Notification.EXTRA_ANSWER_INTENT)
        val decline = action(n, Notification.EXTRA_DECLINE_INTENT)
        assertEquals(CallService.ACTION_ANSWER, answer.action)
        assertEquals(CallService.ACTION_HANG_UP, decline.action)
        for (intent in listOf(answer, decline)) {
            assertEquals("familyhub.app.calls.CallService", intent.component!!.className)
            assertEquals(listOf(ringing.id.toString()), intent.extras!!.keySet().map { intent.getStringExtra(it) })
        }
    }

    @Test
    fun anAnsweredCallIsSilentAndCanBeHungUp() {
        val n = of(ringing.copy(phase = ShownCall.Phase.Active))
        assertEquals(CallService.ACTION_HANG_UP, action(n, Notification.EXTRA_HANG_UP_INTENT).action)
        assertSilent(n)
    }

    /** While the hub is told of a decline: nothing to press any more. */
    @Test
    fun anEndingCallIsSilentWithoutButtons() {
        val n = of(ringing.copy(phase = ShownCall.Phase.Ending))
        assertNull(n.extras.getString(Notification.EXTRA_TEMPLATE))
        assertNull(n.contentIntent)
        assertSilent(n)
        assertSilent(of(null))
    }

    private fun assertSilent(n: Notification) {
        assertNull(n.fullScreenIntent)
        assertEquals(0, n.flags and Notification.FLAG_INSISTENT)
        val channel = manager.getNotificationChannel(n.channelId)
        assertNotNull(channel)
        assertEquals(NotificationManager.IMPORTANCE_LOW, channel.importance)
    }
}
