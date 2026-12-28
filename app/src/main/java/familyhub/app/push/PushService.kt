package familyhub.app.push

import android.content.Context
import com.google.firebase.FirebaseApp
import com.google.firebase.messaging.FirebaseMessaging
import com.google.firebase.messaging.FirebaseMessagingService
import com.google.firebase.messaging.RemoteMessage
import familyhub.app.model.PushTokens
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlinx.coroutines.withTimeoutOrNull
import kotlin.coroutines.resume

/** What FCM hands the app: a push, or a new token. Called off the main thread, also with no screen of the app open. */
class PushService : FirebaseMessagingService() {
    override fun onMessageReceived(message: RemoteMessage) = AppPushes.inbox(this).receive(message.data)

    /** Holds the service, and with it the process, while the hubs are told. */
    override fun onNewToken(token: String) {
        runBlocking { withTimeoutOrNull(TELL_HUBS_MS) { AppPushes.phone(this@PushService).tokenChanged() } }
    }

    private companion object {
        /** Within the 20 seconds FCM gives the service. */
        const val TELL_HUBS_MS = 15_000L
    }
}

/**
 * The phone's FCM token. Firebase asks Google for none on its own (`firebase_messaging_auto_init_enabled` in the
 * manifest): the first hub that takes one starts it, and from then on Firebase keeps the token fresh and tries again when
 * Google does not answer.
 */
class FirebaseTokens(private val context: Context) : PushTokens {
    /** False in a build without `google-services.json`. */
    override val available: Boolean get() = FirebaseApp.getApps(context).isNotEmpty()

    override suspend fun token(): String? {
        if (!available) return null
        val messaging = FirebaseMessaging.getInstance()
        if (!messaging.isAutoInitEnabled) messaging.isAutoInitEnabled = true
        return withTimeoutOrNull(TOKEN_MS) {
            suspendCancellableCoroutine { waiting ->
                // Fails on a phone without Google Play services.
                messaging.token.addOnCompleteListener(Runnable::run) { task ->
                    waiting.resume(if (task.isSuccessful) task.result else null)
                }
            }
        }
    }

    private companion object {
        /** Google Play services may hang; a registration with device keys goes without the token then. */
        const val TOKEN_MS = 20_000L
    }
}
