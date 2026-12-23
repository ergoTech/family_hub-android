package familyhub.app.model

import androidx.annotation.StringRes
import androidx.compose.runtime.Stable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import familyhub.app.R
import kotlinx.coroutines.CancellationException

// The state of A11 and its Telegram form (`AlertsView` and `TelegramSheet` of
// `fh:ios/FamilyHub/UI/Admin/AdminSystem.swift`, family-hub v1.16.0). Both are kept by [ActiveHub.kept], so what was
// typed and what runs outlive a rotation, and they write on the hub's scope, so leaving the page does not cancel a
// write half-way. The models hold no [AdminStore]: every call takes the one the page reads.

/** A11: the test message and the watch switches. */
@Stable
class AlertsModel(private val hub: ActiveHub) {
    /** A write failed: the page shows it once ([dismissError]). */
    var error: Throwable? by mutableStateOf(null)
        private set

    /** The test message is on its way. */
    var sending: Boolean by mutableStateOf(false)
        private set

    /** A watch switch is being saved: the switches wait, so one refusal cannot undo another's answer. */
    var watching: Boolean by mutableStateOf(false)
        private set

    /** The words of the page's snackbar; [consumeFlash] takes them. */
    @get:StringRes
    var flash: Int? by mutableStateOf(null)
        private set

    fun dismissError() {
        error = null
    }

    fun consumeFlash() {
        flash = null
    }

    fun telegramSaved() {
        flash = R.string.telegram_saved
    }

    fun sendTest(store: AdminStore) {
        if (sending) return
        sending = true
        hub.launch {
            try {
                attempt {
                    store.sendTelegramTest()
                    flash = R.string.alerts_telegram_test_sent
                }
            } finally {
                sending = false
            }
        }
    }

    fun watch(store: AdminStore, module: String, on: Boolean) {
        if (watching) return
        watching = true
        hub.launch {
            try {
                attempt { store.setWatched(module, on) }
            } finally {
                watching = false
            }
        }
    }

    private suspend fun attempt(write: suspend () -> Unit) {
        try {
            write()
        } catch (_: ActionDroppedException) {
            // Cancelled, or no longer wanted: nothing to say.
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            error = e
        }
    }
}

/** The Telegram form: the chat id and a new bot token. The token stays in memory only, never in the saved state. */
@Stable
class TelegramForm(private val hub: ActiveHub) {
    private var typedChat: String? by mutableStateOf(null)

    /** The chat id: what was typed, else the hub's (which may arrive after the form opens). */
    fun chat(store: AdminStore): String = typedChat ?: store.telegram?.chatId.orEmpty()

    fun typeChat(value: String) {
        typedChat = value
    }

    var token: String by mutableStateOf("")

    var busy: Boolean by mutableStateOf(false)
        private set

    /** The last save failed: it stays in the form. */
    var error: Throwable? by mutableStateOf(null)
        private set

    /** The hub took the settings: the form closes. */
    var saved: Boolean by mutableStateOf(false)
        private set

    /**
     * The settings were read. Until then nothing is sent: an empty chat field would clear the hub's chat id, and the
     * person has not seen it yet.
     */
    fun canSave(store: AdminStore): Boolean = store.telegram != null

    fun save(store: AdminStore) {
        if (busy || !canSave(store)) return
        busy = true
        error = null
        val chatId = chat(store).trim()
        val newToken = token.trim()
        hub.launch {
            try {
                store.saveTelegram(chatId, newToken)
                saved = true
            } catch (_: ActionDroppedException) {
                // Cancelled, or no longer wanted: nothing to say.
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                error = e
            } finally {
                busy = false
            }
        }
    }
}
