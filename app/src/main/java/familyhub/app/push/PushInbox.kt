package familyhub.app.push

import android.util.Log
import familyhub.hubkit.push.OpenedPush
import familyhub.hubkit.push.PushOpenError
import familyhub.hubkit.push.PushOpenException
import familyhub.hubkit.push.PushOpener
import java.time.Instant

/** Shows what the opened pushes say: the one place every push of the app goes to. */
interface PushHandler {
    /**
     * An opened and checked push that is still worth showing. It ends in something the person sees.
     *
     * @param sealed the push's `r` and `s` as they came: a tap opens them again and trusts nothing else.
     */
    fun show(push: OpenedPush, sealed: Map<String, String>)

    /** A push of one of this phone's hubs whose content the app cannot read: the app's own words. */
    fun showUnreadable()
}

/** Rings the calls among the pushes. */
fun interface PushCalls {
    /** Returns once the call is on the screen, or when it does not ring; [instead] shows its notification in its place. */
    fun ring(push: OpenedPush, instead: () -> Unit)
}

/**
 * The pushes as they come from FCM (`fh:docs/PUSH.md`, "Android"): a data message with the device id `r` and the sealed
 * payload `s`. What does not open with a key of this phone was not sealed for it by its hub: anybody who saw the token
 * can send that, and nothing of it is drawn ("Threats"). Everything else rings or is shown, or FCM would stop
 * delivering at once, but a call or a confirmation past its `exp`, which the contract drops.
 */
class PushInbox(
    private val opener: PushOpener,
    private val handler: PushHandler,
    private val calls: PushCalls,
    private val now: () -> Instant = Instant::now,
) {
    /** Blocks on the Keystore: never on the main thread. */
    fun receive(data: Map<String, String>) {
        val push = try {
            opener.open(data)
        } catch (e: PushOpenException) {
            // The kind of the failure only: never the payload.
            Log.w(TAG, "a push did not open: ${e.error}")
            if (mayBeOurs(e.error)) handler.showUnreadable()
            return
        }
        val exp = push.call?.exp ?: push.confirm?.exp
        if (exp != null && exp <= now()) {
            Log.i(TAG, "a push came past its exp")
            return
        }
        val show = { handler.show(push, data.filterKeys { it == "r" || it == "s" }) }
        if (push.call == null) show() else calls.ring(push, instead = show)
    }

    /** The hub sealed it with this phone's key and said something this version cannot read, or the key cannot be read now. */
    private fun mayBeOurs(error: PushOpenError): Boolean = when (error) {
        PushOpenError.Malformed, PushOpenError.UnknownDevice, PushOpenError.CannotOpen -> false
        PushOpenError.KeyStore, PushOpenError.NotJson, is PushOpenError.UnsupportedVersion, PushOpenError.WrongHub,
        PushOpenError.BadCall, PushOpenError.WrongApi, PushOpenError.BadUrl,
        -> true
    }

    private companion object {
        const val TAG = "PushInbox"
    }
}
