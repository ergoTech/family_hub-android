package familyhub.hubkit.android

import android.content.Context
import androidx.datastore.core.DataStore
import androidx.datastore.core.handlers.ReplaceFileCorruptionHandler
import androidx.datastore.preferences.core.Preferences
import androidx.datastore.preferences.core.edit
import androidx.datastore.preferences.core.emptyPreferences
import androidx.datastore.preferences.core.stringPreferencesKey
import androidx.datastore.preferences.preferencesDataStore
import familyhub.hubkit.client.JsonSavedHubs
import familyhub.hubkit.client.SavedHubs
import kotlinx.coroutines.flow.catch
import kotlinx.coroutines.flow.first
import java.io.IOException

private val Context.savedHubsDataStore: DataStore<Preferences> by preferencesDataStore(
    name = "saved_hubs",
    corruptionHandler = ReplaceFileCorruptionHandler { emptyPreferences() },
)

/**
 * The saved hubs in DataStore: the JSON list of [JsonSavedHubs] under the key `fh.savedHubs`, where iOS keeps it in
 * `UserDefaults`. Nothing secret is in it. A file DataStore cannot read is no saved hub, as a value that does not
 * decode.
 */
class DataStoreSavedHubs(dataStore: DataStore<Preferences>) : SavedHubs by JsonSavedHubs(Value(dataStore)) {
    /** The app's own store; DataStore keeps one per file and process. */
    constructor(context: Context) : this(context.applicationContext.savedHubsDataStore)

    private class Value(private val dataStore: DataStore<Preferences>) : JsonSavedHubs.Value {
        override suspend fun read(): String? = dataStore.data
            .catch { if (it is IOException) emit(emptyPreferences()) else throw it }
            .first()[KEY]

        override suspend fun update(transform: (String?) -> String) {
            dataStore.edit { it[KEY] = transform(it[KEY]) }
        }
    }

    private companion object {
        val KEY = stringPreferencesKey(SavedHubs.KEY)
    }
}
