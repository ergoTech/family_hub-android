package familyhub.app.model

import androidx.compose.runtime.Stable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import familyhub.app.R
import familyhub.hubkit.client.HubError
import familyhub.hubkit.client.HubErrorCode
import familyhub.hubkit.models.SessionInfo
import kotlinx.coroutines.CancellationException

/**
 * F8's logic: the person's own sessions (browsers and apps), signing one out, signing out every other
 * (`SessionsModel` of `fh:ios/FamilyHub/UI/Family/SessionsView.swift`, family-hub v1.11.0). Read and changed on the main
 * thread; Compose observes its fields.
 *
 * Unlike iOS, it does not start from the hub's snapshot (the Android snapshot does not hold the sessions yet): the page
 * draws placeholders until the first read.
 */
@Stable
class SessionsModel(private val hub: ActiveHub) {
    /** The sessions, this device's first, then the others by recent use; null until the first read. */
    var sessions: List<SessionInfo>? by mutableStateOf(null)
        private set

    /** The read failed and there is nothing to show yet. */
    var loadError: Throwable? by mutableStateOf(null)
        private set

    /** There is a session besides this one to sign out. */
    val hasOthers: Boolean get() = sessions?.any { !it.current } ?: false

    /** Reads the sessions. A failed read leaves what is shown; its error shows only while there is nothing yet. */
    suspend fun load() {
        try {
            val fresh = hub.call { it.sessions() }
            if (fresh != sessions) sessions = fresh
            loadError = null
        } catch (_: ActionDroppedException) {
            // The answer is not for this session or hub any more: nothing to show or say.
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            if (sessions == null) loadError = e
        }
    }

    /**
     * Signs out another session (always a step-up). `404`: it ended meanwhile, so the list is read again and the error
     * is thrown for the page to ignore.
     *
     * @throws ActionDroppedException when the prompt was cancelled or the answer is no longer wanted: say nothing.
     */
    suspend fun signOut(session: SessionInfo) {
        try {
            hub.call(stepUp = hub.text(R.string.stepup_action_session_revoke)) { it.deleteSession(session.id) }
            sessions = sessions?.filterNot { it.id == session.id }
        } catch (e: HubError) {
            if (e.code == HubErrorCode.NotFound) load()
            throw e
        }
    }

    /**
     * «Sign out other devices»: the hub ends every other session and answers this one's new token, which HubKit stores;
     * the list is read again.
     *
     * @throws ActionDroppedException when the prompt was cancelled or the answer is no longer wanted: say nothing.
     */
    suspend fun signOutOthers() {
        hub.call(stepUp = hub.text(R.string.stepup_action_sessions_revoke)) { it.revokeOtherSessions() }
        load()
    }
}
