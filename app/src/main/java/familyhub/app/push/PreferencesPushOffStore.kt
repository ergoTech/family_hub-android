package familyhub.app.push

import android.content.Context
import androidx.core.content.edit
import familyhub.app.model.PushOffStore
import familyhub.hubkit.client.HubOrigin

/** [PushOffStore] in the app's preferences, which are in no backup (`allowBackup="false"`). */
class PreferencesPushOffStore(private val context: Context) : PushOffStore {
    private val kept get() = context.getSharedPreferences("push_off", Context.MODE_PRIVATE)

    override fun isOff(origin: HubOrigin, personId: String) = kept.getBoolean(key(origin, personId), false)

    override fun set(origin: HubOrigin, personId: String, off: Boolean) = kept.edit(commit = true) {
        if (off) putBoolean(key(origin, personId), true) else remove(key(origin, personId))
    }

    private fun key(origin: HubOrigin, personId: String) = "${origin.string} $personId"
}
