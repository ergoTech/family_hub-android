package familyhub.app.scenarios

import android.app.Notification
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.Context
import android.os.ParcelFileDescriptor
import android.os.SystemClock
import androidx.core.os.BundleCompat
import androidx.test.platform.app.InstrumentationRegistry
import familyhub.app.calls.CallCoordinator
import familyhub.app.calls.CallNotifications
import familyhub.app.calls.CallService
import familyhub.app.calls.CallSpeaker
import familyhub.app.calls.CallWords
import familyhub.app.calls.ShownCall
import familyhub.app.calls.TelecomCalls
import familyhub.app.calls.TextLanguages
import familyhub.app.push.AppPushes
import familyhub.fakehub.FakeHub
import familyhub.hubkit.client.HubOrigin
import familyhub.hubkit.push.CallPhase
import familyhub.hubkit.push.InMemoryPushEntryStore
import familyhub.hubkit.push.InMemoryPushSeenStore
import familyhub.hubkit.push.NotifyKind
import familyhub.hubkit.push.PushDeviceEntry
import familyhub.hubkit.push.PushOpener
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test

/**
 * A hub's call on a device: the system's own Telecom, the service in the foreground and the call's screen, on a fake hub and
 * with a voice that only waits (the emulator has none). A push is handed over as `PushService` hands it.
 *
 * `POST_NOTIFICATIONS` is never granted here: a call must be up without it. No scenario may grant it, as a revoke would
 * end the process of the tests.
 */
class CallScenarios {
    private val instrumentation = InstrumentationRegistry.getInstrumentation()!!
    private val context: Context = instrumentation.targetContext
    private val notifications = context.getSystemService(NotificationManager::class.java)

    private val hub = FakeHub()
    private val entries = InMemoryPushEntryStore()
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)
    private val voice = Voice()
    private lateinit var system: TelecomCalls
    private var instead = 0

    /** Reads until the test lets it end. */
    private class Voice : CallSpeaker {
        @Volatile
        var speaking: String? = null
        val end = CompletableDeferred<Unit>()

        override fun prepare() = Unit

        override suspend fun speak(text: String): Boolean {
            speaking = text
            end.await()
            return true
        }

        override fun stop() {
            speaking = null
        }
    }

    @Before
    fun prepare() {
        shell("input keyevent KEYCODE_WAKEUP")
        shell("wm dismiss-keyguard")
        hub.addDevice(PushDeviceEntry.make(HubOrigin.parse(hub.origin)!!, hub.viewerId()!!), BUNDLE).also(entries::save)
        system = TelecomCalls(context, scope) { CallService.raise(context) }
        val coordinator = CallCoordinator(
            system, hub, voice, { CallWords("Family Hub", "Test call", "This is a test call.") }, InMemoryPushSeenStore(), scope,
        )
        system.coordinator = coordinator
        AppPushes.useCalls(AppPushes.Calls(coordinator, system))
    }

    @After
    fun cleanUp() {
        instrumentation.runOnMainSync { system.shown.value?.let { system.hangUp(it.id) } }
        waitFor("the call is off the screen") { system.shown.value == null && notification() == null }
        scope.cancel()
        AppPushes.useCalls(null)
        shell("input keyevent KEYCODE_WAKEUP")
        shell("wm dismiss-keyguard")
    }

    private fun ring(title: String = "Pick up Bella"): FakeHub.FakePush {
        hub.notify("school", NotifyKind.CALL, title, speech = "Time to pick up Bella from school")
        val push = hub.takePushes().single()
        runBlocking { AppPushes.calls(context).coordinator.pushReceived(PushOpener(entries, BUNDLE).open(push.data)) { instead++ } }
        return push
    }

    private fun phase(push: FakeHub.FakePush) = hub.callPhase(push.payload.id)!!.state

    /** The call's notification, as the system holds it. */
    private fun notification(): Notification? =
        notifications.activeNotifications.map { it.notification }.firstOrNull { it.category == Notification.CATEGORY_CALL }

    private fun press(extra: String) =
        BundleCompat.getParcelable(notification()!!.extras, extra, PendingIntent::class.java)!!.send()

    private fun screenIsUp() = "familyhub.app.calls.CallActivity" in
        shell("dumpsys activity activities").lines().filter { "ResumedActivity" in it }.joinToString()

    @Test
    fun aCallRingsAndIsAnsweredFromItsNotification() {
        assertFalse("the person did not allow notifications", notifications.areNotificationsEnabled())
        val push = ring()
        assertEquals(ShownCall.Phase.Ringing, system.shown.value?.phase)
        waitFor("the call rings") { notification()?.channelId == CallNotifications.RING_CHANNEL }
        assertTrue("held by a service in the foreground", notification()!!.flags and Notification.FLAG_FOREGROUND_SERVICE != 0)

        press(Notification.EXTRA_ANSWER_INTENT)

        waitFor("the text is read out") { voice.speaking == "Time to pick up Bella from school" }
        assertEquals(CallPhase.Answered, phase(push))
        waitFor("the ring is over") { notification()?.channelId == CallNotifications.ACTIVE_CHANNEL }

        voice.end.complete(Unit)

        waitFor("the call is over") { system.shown.value == null && notification() == null }
        assertEquals(0, instead)
    }

    @Test
    fun aCallIsDeclinedFromItsNotification() {
        val push = ring()
        waitFor("the call rings") { notification() != null }

        press(Notification.EXTRA_DECLINE_INTENT)

        waitFor("the hub hears it") { phase(push) == CallPhase.Declined }
        waitFor("the call is over") { system.shown.value == null && notification() == null }
        assertNull(voice.speaking)
    }

    @Test
    fun aCallThatEndsOnAnotherDeviceStopsRinging() {
        val push = ring()
        val call = PushOpener(entries, BUNDLE).open(push.data).call!!
        runBlocking { hub.decline(call) }
        waitFor("the ring is over") { system.shown.value == null && notification() == null }
    }

    /** One call at a time: the second is a notification of its own. */
    @Test
    fun aSecondCallIsShownInstead() {
        ring()
        ring("Dinner is ready")
        assertEquals(1, instead)
        assertEquals("Pick up Bella", system.shown.value?.caller)
    }

    @Test
    fun aCallOpensItsScreenOverALockedPhone() {
        shell("input keyevent KEYCODE_SLEEP")
        SystemClock.sleep(1_000)
        ring()
        waitFor("the call's screen is up") { screenIsUp() }
        instrumentation.runOnMainSync { system.answer(system.shown.value!!.id) }
        waitFor("the text is read out") { voice.speaking != null }
        voice.end.complete(Unit)
        waitFor("the screen closes") { !screenIsUp() }
    }

    /** The system's own model, which a JVM test has not. */
    @Test
    fun theSystemTellsTheLanguageOfAText() {
        fun of(text: String) = TextLanguages.of(context, text)?.language
        assertEquals("pl", of("Czas odebrać Bellę ze szkoły, nie zapomnij"))
        assertEquals("uk", of("Час забрати Беллу зі школи, не забудь"))
        assertEquals("en", of("Time to pick up Bella from school"))
        assertNull(of("12:30"))
    }

    private fun waitFor(what: String, condition: () -> Boolean) {
        val end = SystemClock.uptimeMillis() + TIMEOUT_MS
        while (!condition()) {
            if (SystemClock.uptimeMillis() > end) throw AssertionError("$what: not within $TIMEOUT_MS ms")
            SystemClock.sleep(50)
        }
    }

    private fun shell(command: String): String =
        ParcelFileDescriptor.AutoCloseInputStream(instrumentation.uiAutomation.executeShellCommand(command))
            .use { it.readBytes().decodeToString() }

    private companion object {
        const val BUNDLE = "org.example.familyhub"
        const val TIMEOUT_MS = 20_000L
    }
}
