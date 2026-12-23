package familyhub.app.appearance

import android.content.Context
import androidx.datastore.core.DataStore
import androidx.datastore.core.handlers.ReplaceFileCorruptionHandler
import androidx.datastore.preferences.core.Preferences
import androidx.datastore.preferences.core.edit
import androidx.datastore.preferences.core.emptyPreferences
import androidx.datastore.preferences.core.stringPreferencesKey
import androidx.datastore.preferences.preferencesDataStore
import java.io.IOException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.catch
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.flowOn
import kotlinx.coroutines.flow.map

private val Context.appearanceDataStore: DataStore<Preferences> by preferencesDataStore(
    name = "appearance",
    corruptionHandler = ReplaceFileCorruptionHandler { emptyPreferences() },
)

/** Keeps the [AppearanceSetting]; the counterpart of `@AppStorage` on iOS. */
class AppearanceStore(private val dataStore: DataStore<Preferences>) {
    constructor(context: Context) : this(context.applicationContext.appearanceDataStore)

    val appearance: Flow<AppearanceSetting> = dataStore.data
        // An unreadable file must not stop the app from drawing: follow the system.
        .catch { if (it is IOException) emit(emptyPreferences()) else throw it }
        .map { AppearanceSetting.fromStored(it[KEY]) }
        .distinctUntilChanged()
        // DataStore runs its first read in the reader's coroutine context. A reader whose dispatcher stops before
        // the read comes back (a composition of a Compose test that has ended) would leave every later read of
        // this process-wide instance waiting, so the read never depends on the reader's dispatcher.
        .flowOn(Dispatchers.IO)

    suspend fun setAppearance(setting: AppearanceSetting) {
        dataStore.edit { it[KEY] = setting.storedValue }
    }

    private companion object {
        /** The same key as on iOS. */
        val KEY = stringPreferencesKey("fh.appearance")
    }
}
