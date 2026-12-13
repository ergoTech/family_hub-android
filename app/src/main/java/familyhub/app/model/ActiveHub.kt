package familyhub.app.model

import androidx.compose.runtime.Stable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import kotlinx.coroutines.CancellationException

/** What the app can do with the active hub right now (`ActiveHub.State`). */
sealed interface HubState {
    /** Nothing is read yet: the background only. */
    data object Starting : HubState

    /** Discovery and the first read are running. */
    data object Connecting : HubState

    /** The hub cannot be used: no answer, refused, or the first read failed. */
    data class Problem(val problem: HubProblem) : HubState

    /** No session: the hub's sign-in screen (O7). [expired] when a session ended. */
    data class SignedOut(val expired: Boolean) : HubState

    /** Signed in: the tabs. */
    data object Ready : HubState
}

/**
 * The hub in use: its state, the signed-in person, the module tabs and the badges
 * (`fh:ios/FamilyHub/Model/ActiveHub.swift`). Read from the main thread; Compose observes its fields.
 *
 * @param changed called after the person or the module tabs were read, so the app can fix the selected tab.
 */
@Stable
class ActiveHub(
    val saved: SavedHub,
    private val connector: HubConnector,
    private val changed: (ActiveHub) -> Unit = {},
) {
    var state: HubState by mutableStateOf(HubState.Starting)
        private set

    /** The signed-in person; null until read. */
    var person: Person? by mutableStateOf(null)
        private set

    /** The tab bar's module tabs; null until the account was read. */
    var moduleTabs: List<ModuleTab>? by mutableStateOf(null)
        private set

    var badges: Badges by mutableStateOf(Badges())
        private set

    /** The person is the hub's superadmin. */
    val isSuperadmin: Boolean get() = person?.superadmin == true

    private var session: HubSession? = null

    /**
     * Discovery, then the first read of the person. Ends in [HubState.Ready], [HubState.SignedOut] or
     * [HubState.Problem].
     *
     * @param quiet a retry of the problem screen: it stays until there is an answer.
     */
    suspend fun connect(quiet: Boolean = false) {
        if (!quiet) state = HubState.Connecting
        val connection = try {
            connector.connect(saved)
        } catch (e: CancellationException) {
            throw e
        } catch (_: Exception) {
            // No answer that could be read: as the hub not answering.
            state = HubState.Problem(HubProblem.Unreachable)
            return
        }
        when (connection) {
            is Connection.SignedOut -> state = HubState.SignedOut(expired = false)
            is Connection.Failed -> state = HubState.Problem(connection.problem)
            is Connection.SignedIn -> {
                session = connection.session
                try {
                    apply(connection.session.shell())
                    state = HubState.Ready
                } catch (e: CancellationException) {
                    throw e
                } catch (e: HubCallException) {
                    state = HubState.Problem(e.problem)
                } catch (_: Exception) {
                    state = HubState.Problem(HubProblem.Failed)
                }
            }
        }
    }

    /** This device's session here ended (it signed out before a link replaced its person): the sign-in (G5). */
    fun signedOut() {
        session = null
        state = HubState.SignedOut(expired = false)
    }

    /**
     * Reads the person, the module tabs and the badges again ([AppModel.shellStarted] calls it). A failed read keeps
     * what the tabs show.
     */
    suspend fun refresh() {
        val session = session ?: return
        if (state != HubState.Ready) return
        try {
            apply(session.shell())
        } catch (e: CancellationException) {
            throw e
        } catch (_: Exception) {
            // The connection banner (G2, G3) reports it; it comes with the hub client.
        }
    }

    private fun apply(info: ShellInfo) {
        person = info.person
        // Only the superadmin has the Admin tab, so only they get its badge.
        badges = if (info.person.superadmin) info.badges else info.badges.copy(admin = 0)
        moduleTabs = info.moduleTabs
        changed(this)
    }
}
