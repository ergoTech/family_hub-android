package familyhub.app.push

import android.content.Context
import android.content.Intent
import android.net.Uri
import familyhub.app.MainActivity

/**
 * What a tap on a push's notification brings to the app: the push's sealed `r` and `s`, nothing opened, as iOS keeps a
 * notification's `userInfo`. The intent is explicit; who else starts the activity with such an intent cannot seal a push.
 */
object NotificationTap {
    const val ACTION = "familyhub.app.action.OPEN_NOTIFICATION"

    private const val R_EXTRA = "familyhub.push.r"
    private const val S_EXTRA = "familyhub.push.s"

    /** @param key tells the notifications apart: `PendingIntent`s that differ only in their extras are one. */
    fun intent(context: Context, sealed: Map<String, String>, key: String): Intent =
        Intent(context, MainActivity::class.java)
            .setAction(ACTION)
            .setData(Uri.fromParts("familyhub-notification", key, null))
            .putExtra(R_EXTRA, sealed["r"])
            .putExtra(S_EXTRA, sealed["s"])
            .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)

    /** The `r` and `s` of [intent]; null for an intent without both. */
    fun sealed(intent: Intent): Map<String, String>? {
        // Another app's extras may not even read.
        val (r, s) = try {
            intent.getStringExtra(R_EXTRA) to intent.getStringExtra(S_EXTRA)
        } catch (_: RuntimeException) {
            return null
        }
        return if (r == null || s == null) null else mapOf("r" to r, "s" to s)
    }
}
