package familyhub.app.ui.live

import android.content.Context
import androidx.datastore.core.DataStore
import androidx.datastore.core.handlers.ReplaceFileCorruptionHandler
import androidx.datastore.preferences.core.Preferences
import androidx.datastore.preferences.core.edit
import androidx.datastore.preferences.core.emptyPreferences
import androidx.datastore.preferences.core.stringPreferencesKey
import androidx.datastore.preferences.preferencesDataStore
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.catch
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.flowOn
import kotlinx.coroutines.flow.map
import java.io.IOException

private val Context.liveDataStore: DataStore<Preferences> by preferencesDataStore(
    name = "live",
    corruptionHandler = ReplaceFileCorruptionHandler { emptyPreferences() },
)

/**
 * How the person likes the viewer, kept on this phone (`@AppStorage` of the iPhone app, under its keys). Nothing of a
 * screen itself is here.
 */
internal data class LiveSettings(
    /** «Dark screen»; null until the person taps it: the app's theme decides. */
    val dark: Boolean? = null,
    /** The scroll stick's corner. */
    val corner: LiveCorner = LiveCorner.BottomRight,
)

internal class LiveSettingsStore(context: Context) {
    private val store = context.applicationContext.liveDataStore

    val settings: Flow<LiveSettings> = store.data
        .catch { if (it is IOException) emit(emptyPreferences()) else throw it }
        .map { LiveSettings(dark = it[DARK]?.let { on -> on == ON }, corner = LiveCorner.of(it[CORNER])) }
        .distinctUntilChanged()
        // As in AppearanceStore: the first read never depends on the reader's dispatcher.
        .flowOn(Dispatchers.IO)

    suspend fun setDark(on: Boolean) = write { it[DARK] = if (on) ON else "off" }

    suspend fun setCorner(corner: LiveCorner) = write { it[CORNER] = corner.stored }

    private suspend fun write(change: (androidx.datastore.preferences.core.MutablePreferences) -> Unit) {
        try {
            store.edit { change(it) }
        } catch (_: IOException) {
            // A full disk: the choice lasts as long as the screen.
        }
    }

    private companion object {
        const val ON = "on"
        val DARK = stringPreferencesKey("fh.live.darkScreen")
        val CORNER = stringPreferencesKey("fh.live.stickCorner")
    }
}
