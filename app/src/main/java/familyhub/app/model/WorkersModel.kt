package familyhub.app.model

import androidx.compose.runtime.Stable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import familyhub.app.R
import familyhub.hubkit.client.HubError
import familyhub.hubkit.client.HubErrorCode
import familyhub.hubkit.models.AdminWorker
import familyhub.hubkit.models.AdminWorkers
import familyhub.hubkit.models.WorkerState
import kotlinx.coroutines.CancellationException

/**
 * The sessions of a module that declares workers, on its page (`WorkersModel` in
 * `fh:ios/FamilyHub/UI/Admin/AdminWorkers.swift`, family-hub v1.23.0). Read and changed on the main thread. Nothing it
 * shows moves before the hub answered.
 *
 * @param stopped says the words of a stop the hub accepted.
 */
@Stable
class WorkersModel(private val moduleId: String, private val hub: ActiveHub, private val stopped: (Int) -> Unit) {
    /** Null before the first answer and on a hub without the route: the section is not drawn. */
    var workers: AdminWorkers? by mutableStateOf(null)
        private set

    /** The session whose stop is being asked. */
    var asking: String? by mutableStateOf(null)
        private set

    /** The stop that waits for the step-up and the hub. */
    var stopping: String? by mutableStateOf(null)
        private set

    /** The limit ticked in the open sheet; null: the sheet is closed. */
    var picked: Int? by mutableStateOf(null)
        private set

    var saving: Boolean by mutableStateOf(false)
        private set

    /** A write the hub refused. */
    var error: Throwable? by mutableStateOf(null)

    val busy: Boolean get() = stopping != null || saving

    /** The session the question is about: none once it left the list or is on its way out. */
    val asked: AdminWorker? get() = workers?.workers?.firstOrNull { it.id == asking && it.state != WorkerState.Stopping }

    /** An answer older than the last read or write is dropped. */
    private var version = 0

    /** A failed read keeps what is on screen; a 404 takes the section away. */
    suspend fun load() {
        val mine = ++version
        try {
            val fresh = hub.call { it.adminWorkers(moduleId) }
            if (mine == version) workers = fresh
        } catch (e: CancellationException) {
            if (e !is ActionDroppedException) throw e
        } catch (e: HubError) {
            if (e.code == HubErrorCode.NotFound && mine == version) workers = null
        } catch (_: Exception) {
        }
    }

    fun ask(id: String) {
        if (!busy) asking = id
    }

    fun dismissQuestion() {
        asking = null
    }

    /** The question's «Stop session»: the step-up, the stop, then the list again, after a refusal too. */
    suspend fun stop(worker: AdminWorker) {
        asking = null
        if (busy) return
        stopping = worker.id
        try {
            try {
                hub.call(stepUp = hub.text(R.string.stepup_action_session_stop, worker.person)) {
                    it.stopWorker(moduleId, worker.id)
                }
                stopped(R.string.session_stop_toast)
            } catch (e: CancellationException) {
                if (e !is ActionDroppedException) throw e
                return
            } catch (e: Exception) {
                error = e
            }
            load()
        } finally {
            stopping = null
        }
    }

    fun openLimit() {
        if (!busy) picked = workers?.limit
    }

    fun pick(limit: Int) {
        if (!saving) picked = limit
    }

    fun dismissLimit() {
        if (!saving) picked = null
    }

    /** The sheet's «Save»: the step-up, then the hub's answer replaces the view. A refusal keeps the sheet. */
    suspend fun saveLimit() {
        val limit = picked ?: return
        if (busy || limit == workers?.limit) return
        saving = true
        try {
            val fresh = hub.call(stepUp = hub.text(R.string.stepup_action_session_limit)) {
                it.setWorkerLimit(moduleId, limit)
            }
            version++
            workers = fresh
            picked = null
        } catch (e: CancellationException) {
            if (e !is ActionDroppedException) throw e
        } catch (e: Exception) {
            error = e
            // The module may allow another most by now.
            load()
        } finally {
            saving = false
        }
    }
}
