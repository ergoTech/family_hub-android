package familyhub.app

import android.content.Intent

/** The release build has no debug launch: the intent's extras are ignored and the app never runs on a fake hub. */
object DebugLaunch {
    @Suppress("UNUSED_PARAMETER")
    fun from(intent: Intent): AppLaunch? = null
}
