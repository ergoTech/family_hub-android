package familyhub.app.model

import androidx.compose.runtime.Stable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import familyhub.hubkit.models.DeployerJob
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.delay
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.withContext
import kotlin.time.Duration
import kotlin.time.Duration.Companion.seconds

/**
 * A running deployer job, read every second until it ends (`JobModel` of
 * `fh:ios/FamilyHub/UI/Admin/AdminJobs.swift`, family-hub v1.16.0; the web's `useJob`). Read and changed on the main
 * thread; Compose observes its fields.
 *
 * @param initial the job as the write that started it answered.
 * @param interval how long to wait between reads.
 */
@Stable
class JobModel(val id: String, initial: DeployerJob? = null, private val interval: Duration = 1.seconds) {
    constructor(job: DeployerJob) : this(job.id, job)

    var job: DeployerJob? by mutableStateOf(initial)
        private set

    /** Why the reading stopped; [retry] starts it again. */
    var error: Throwable? by mutableStateOf(null)
        private set

    /** Grows with every [retry]: the screen runs [run] again when it changes. */
    var attempt: Int by mutableIntStateOf(0)
        private set

    private var ended = false

    /** Called once, when the job ends, well or not. */
    var onEnd: (suspend (DeployerJob) -> Unit)? = null

    fun retry() {
        error = null
        attempt++
    }

    /** Reads the job until it ends; stops on an error (the screen offers «Retry») and when its coroutine is cancelled. */
    suspend fun run(hub: ActiveHub) {
        error = null
        while (true) {
            currentCoroutineContext().ensureActive()
            job?.takeIf { it.isDone }?.let {
                finish(it)
                return
            }
            try {
                val read = hub.call { it.job(id) }
                job = read
                if (read.isDone) {
                    finish(read)
                    return
                }
            } catch (_: ActionDroppedException) {
                return
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                error = e
                return
            }
            delay(interval)
        }
    }

    private suspend fun finish(job: DeployerJob) {
        if (ended) return
        ended = true
        // Leaving the screen right now must not stop halfway through what the end of a job changes.
        withContext(NonCancellable) { onEnd?.invoke(job) }
    }
}
