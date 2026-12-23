package familyhub.app.appearance

import androidx.datastore.core.DataStore
import androidx.datastore.preferences.core.PreferenceDataStoreFactory
import androidx.datastore.preferences.core.Preferences
import androidx.datastore.preferences.core.edit
import androidx.datastore.preferences.core.stringPreferencesKey
import java.io.File
import java.util.concurrent.LinkedBlockingQueue
import java.util.concurrent.TimeUnit
import kotlin.coroutines.CoroutineContext
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.cancelAndJoin
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeoutOrNull
import org.junit.Assert.assertEquals
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder

class AppearanceStoreTest {
    @get:Rule
    val folder = TemporaryFolder()

    @Test
    fun followsTheSystemByDefault() = withStore(file()) { store, _ ->
        assertEquals(AppearanceSetting.SYSTEM, store.appearance.first())
    }

    @Test
    fun keepsTheChoiceAcrossRestarts() {
        val file = file()
        withStore(file) { store, _ -> store.setAppearance(AppearanceSetting.DARK) }
        withStore(file) { store, _ -> assertEquals(AppearanceSetting.DARK, store.appearance.first()) }
    }

    @Test
    fun unknownStoredValueFollowsTheSystem() = withStore(file()) { store, dataStore ->
        dataStore.edit { it[stringPreferencesKey("fh.appearance")] = "sepia" }
        assertEquals(AppearanceSetting.SYSTEM, store.appearance.first())
    }

    @Test
    fun aReaderThatStopsMidReadLeavesTheStoreReadable() {
        // DataStore comes back to its reader more than once on the way: the reader stops at each of the first steps.
        for (steps in 1..4) {
            withStore(file("stopped-after-$steps")) { store, _ ->
                // The dispatcher of a composition that has ended: its queue fills and nobody runs it any more.
                val queued = LinkedBlockingQueue<Runnable>()
                val stopping = object : CoroutineDispatcher() {
                    override fun dispatch(context: CoroutineContext, block: Runnable) {
                        queued.add(block)
                    }
                }
                CoroutineScope(stopping).launch { store.appearance.first() }
                repeat(steps) { queued.poll(1, TimeUnit.SECONDS)?.run() }

                assertEquals(
                    "stopped after $steps steps",
                    AppearanceSetting.SYSTEM,
                    withTimeoutOrNull(5_000) { store.appearance.first() },
                )
            }
        }
    }

    @Test
    fun onlyTheSystemChoiceFollowsTheSystemTheme() {
        for (systemDark in listOf(false, true)) {
            assertEquals(systemDark, AppearanceSetting.SYSTEM.isDark(systemDark))
            assertEquals(false, AppearanceSetting.LIGHT.isDark(systemDark))
            assertEquals(true, AppearanceSetting.DARK.isDark(systemDark))
        }
    }

    private fun file(name: String = "appearance") = File(folder.root, "$name.preferences_pb")

    /** DataStore allows one instance per file, so the scope ends before the next one opens it. */
    private fun withStore(
        file: File,
        block: suspend (AppearanceStore, DataStore<Preferences>) -> Unit,
    ) = runBlocking {
        val job = Job()
        val dataStore = PreferenceDataStoreFactory.create(scope = CoroutineScope(Dispatchers.IO + job)) { file }
        try {
            block(AppearanceStore(dataStore), dataStore)
        } finally {
            job.cancelAndJoin()
        }
    }
}
