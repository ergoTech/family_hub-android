package familyhub.app.calls

import android.app.Service
import android.content.Context
import android.content.Intent
import android.content.pm.ServiceInfo
import android.os.IBinder
import android.os.PowerManager
import android.util.Log
import androidx.core.app.ServiceCompat
import androidx.core.content.ContextCompat
import familyhub.app.push.AppPushes
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.launch
import kotlinx.coroutines.withTimeoutOrNull
import java.util.UUID

/**
 * Keeps the app running, awake and on the network from a call's ring to its end, and holds its notification
 * ([CallNotifications]); the notification's buttons come here. Once the call is off the screen the service stays, in the
 * background, until the hub was told of the answer or the decline.
 */
class CallService : Service() {
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)
    private val calls by lazy { AppPushes.calls(this) }
    private val notifications by lazy { CallNotifications(this) }
    private val awake by lazy {
        getSystemService(PowerManager::class.java)
            .newWakeLock(PowerManager.PARTIAL_WAKE_LOCK, "familyhub:call").apply { setReferenceCounted(false) }
    }
    private var following = false

    /** What the notification shows: posted again as it is, it would start the ringtone anew. */
    private var posted: ShownCall? = null
    private var lastStart = 0

    override fun onBind(intent: Intent?): IBinder? = null

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        lastStart = startId
        val call = intent?.getStringExtra(CALL)?.let(UUID::fromString)
        when (intent?.action) {
            // The system ends an app whose service was started for the foreground and does not come there, also when the
            // call is over by now.
            null -> foreground(calls.system.shown.value).let { up -> raised?.complete(up) }
            ACTION_ANSWER -> call?.let(calls.system::answer)
            ACTION_HANG_UP -> call?.let(calls.system::hangUp)
        }
        if (!following) {
            following = true
            scope.launch { calls.system.shown.collectLatest(::follow) }
        } else if (calls.system.shown.value == null) {
            // Started for a call that is over by now: no change of the call will come to take the notification away.
            scope.launch { follow(null) }
        }
        return START_NOT_STICKY
    }

    private suspend fun follow(call: ShownCall?) {
        if (call != null) {
            if (call != posted) foreground(call)
            return
        }
        posted = null
        ServiceCompat.stopForeground(this, ServiceCompat.STOP_FOREGROUND_REMOVE)
        calls.coordinator.told()
        // Only with no call on the screen: another may have come while the hub was told, and its end comes here again. A start
        // that is on its way still counts for the system, as it is newer than the last one.
        if (calls.system.shown.value == null) stopSelf(lastStart)
    }

    private fun foreground(call: ShownCall?): Boolean = try {
        ServiceCompat.startForeground(this, NOTIFICATION, notifications.of(call), ServiceInfo.FOREGROUND_SERVICE_TYPE_PHONE_CALL)
        posted = call
        if (call != null) awake.acquire(LONGEST_MS)
        true
    } catch (e: IllegalStateException) {
        Log.w(TAG, "no foreground now: ${e.javaClass.simpleName}")
        false
    }

    override fun onDestroy() {
        awake.release()
        scope.cancel()
    }

    companion object {
        private const val TAG = "CallService"
        const val ACTION_ANSWER = "familyhub.app.action.ANSWER_CALL"
        const val ACTION_HANG_UP = "familyhub.app.action.HANG_UP_CALL"
        private const val CALL = "familyhub.call"

        /** Not an id of [familyhub.app.push.PushNotifications]. */
        private const val NOTIFICATION = 100

        /** Longer than any call: the ring and the longest text. */
        private const val LONGEST_MS = 10 * 60_000L

        /** What the system gives a started service to come to the foreground. */
        private const val RAISE_MS = 5_000L

        /** Waits for the service to come to the foreground. Main thread only. */
        private var raised: CompletableDeferred<Boolean>? = null

        /** A button of the notification: [action] for [call]. */
        fun intent(context: Context, action: String, call: UUID): Intent =
            Intent(context, CallService::class.java).setAction(action).putExtra(CALL, call.toString())

        /**
         * Brings the call to the foreground. False when the system lets the app start no service now: the push came without
         * its high priority, or the person restricted the app's work in the background.
         */
        suspend fun raise(context: Context): Boolean {
            val up = CompletableDeferred<Boolean>().also { raised = it }
            try {
                ContextCompat.startForegroundService(context, Intent(context, CallService::class.java))
            } catch (e: IllegalStateException) {
                Log.w(TAG, "no service now: ${e.javaClass.simpleName}")
                return false
            }
            return withTimeoutOrNull(RAISE_MS) { up.await() } ?: false
        }
    }
}
