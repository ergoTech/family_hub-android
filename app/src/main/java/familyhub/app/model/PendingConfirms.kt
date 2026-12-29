package familyhub.app.model

import androidx.compose.runtime.Stable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import familyhub.hubkit.confirm.PendingConfirm
import kotlinx.coroutines.CancellationException
import java.time.Instant

/**
 * The active hub's open confirmations for the signed-in person, newest first: what the banner over the tabs shows, and
 * the sheet of the one being decided
 * (`fh:ios/FamilyHub/Confirm/ConfirmCenter.swift`, `pending` and `refreshPending`, family-hub v1.11.0; `fh:docs/PUSH.md`,
 * "Session routes"). One per [ActiveHub], so a list always belongs to the hub that read it. Read and changed on the main
 * thread; Compose observes [items].
 *
 * [AppModel.shellStarted] reads it every [AppModel.CONFIRMS_INTERVAL_MS] while the shell is in front, and again when the
 * hub answers after a problem.
 */
@Stable
class PendingConfirms internal constructor(private val hub: ActiveHub, private val now: () -> Instant) {
    /** The open ones, newest first; empty until read, and on a hub without confirmations. */
    var items: List<PendingConfirm> by mutableStateOf(emptyList())
        private set

    /** The confirmation on screen, over the tabs; null when none is. Kept here, it outlives a rotation. */
    var sheet: ConfirmSheetModel? by mutableStateOf(null)
        private set

    /**
     * How many sheets were closed, decided or not: the module screens read their documents again when it grows, as the
     * module may have learned the decision by then (`ConfirmCenter.closedCount`).
     */
    var closedCount: Int by mutableIntStateOf(0)
        private set

    /** The ones that ended here: a read that left before the answer may still list them. */
    private val settled = HashSet<String>()

    /** A read is on its way: another trigger meanwhile has nothing to add, so it does not start a second one. */
    private var reading = false

    /**
     * Reads the list. A hub that does not send confirmations (its discovery does not say `confirm`) has none; a hub
     * from before them answers `404`, which [familyhub.hubkit.client.HubApi.pendingConfirms] reads as none. Any other
     * failure keeps what is shown and says nothing: the connection banner already tells a hub that does not answer, and
     * the next read tries again. A confirmation past its `expires_at` is dropped at once; the hub drops it a little
     * later.
     */
    suspend fun refresh() {
        if (hub.document?.confirm != true || hub.state != HubState.Ready) {
            if (items.isNotEmpty()) items = emptyList()
            return
        }
        if (reading) return
        reading = true
        try {
            val list = hub.call { it.pendingConfirms() }
            val at = now()
            val open = list.filter { it.expires?.isAfter(at) != false && it.id !in settled }
            if (open != items) items = open
        } catch (_: ActionDroppedException) {
            // The session or the hub is gone, or the person cancelled a prompt: nothing to show, and the next read decides.
        } catch (e: CancellationException) {
            // The shell left the front.
            throw e
        } catch (_: Exception) {
        } finally {
            reading = false
        }
    }

    /** Opens [request]'s sheet (a tap on the banner). One at a time: it does not replace the one on screen. */
    fun open(request: PendingConfirm) {
        if (sheet != null) return
        sheet = ConfirmSheetModel(request, hub, now) { id ->
            settled += id
            items = items.filter { it.id != id }
        }
    }

    /**
     * The sheet of a tapped notification's confirmation, when the person's list still has it open; it is read now, as the
     * one kept may be from before the push. Throws as [ActiveHub.call] does.
     */
    suspend fun openNotified(id: String) {
        if (hub.document?.confirm != true) return
        val list = hub.call { it.pendingConfirms() }
        val at = now()
        list.firstOrNull { it.id == id && it.id !in settled && it.expires?.isAfter(at) != false }?.let(::open)
    }

    /** Closes the sheet. A request nobody decided stays open, and the banner keeps it. */
    fun closeSheet() {
        if (sheet == null) return
        sheet = null
        closedCount += 1
    }
}
