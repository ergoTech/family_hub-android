package familyhub.hubkit.models

import familyhub.hubkit.icons.PeoplePalette
import kotlinx.serialization.json.JsonElement
import java.time.Instant

// The superadmin's sessions of a module that declares workers
// (`fh:ios/HubKit/Sources/HubKit/Models/WorkerModels.swift`, family-hub v1.23.0).

/**
 * `GET /api/admin/modules/{id}/workers`: the limit of the module's first kind of worker, the manifest's most, and the
 * workers that run, of every family.
 */
data class AdminWorkers(
    /** How many run at once (1..[max]). */
    val limit: Int,
    /** The most the module allows. */
    val max: Int,
    val workers: List<AdminWorker> = emptyList(),
) {
    /** The workers that run (a stopping or starting one does not count). */
    val runningCount: Int get() = workers.count { it.state == WorkerState.Running }
}

enum class WorkerState {
    Starting,
    Running,
    Stopping,

    /** A state of a newer hub. */
    Other,
}

/** One worker: the family's and the person's names (never their ids). */
data class AdminWorker(
    val id: String,
    val family: String = "",
    val person: String = "",
    /** The person's [PeoplePalette] index in their family's order; null when the person is gone. */
    val color: Int? = null,
    val since: Instant? = null,
    val state: WorkerState = WorkerState.Running,
    /** The module keeps the session open until then (display only); null: no hold. */
    val holdUntil: Instant? = null,
)

internal object AdminWorkersJson : WireStrategy<AdminWorkers>("familyhub.AdminWorkers") {
    override fun read(root: JsonElement): AdminWorkers {
        val o = root.obj()
        return AdminWorkers(
            limit = o.optional("limit")?.int() ?: 0,
            max = o.optional("max")?.int() ?: 0,
            workers = o.list("workers", ::worker),
        )
    }

    private fun worker(e: JsonElement): AdminWorker {
        val o = e.obj()
        return AdminWorker(
            id = o.string("id"),
            family = o.optional("family")?.str() ?: "",
            person = o.optional("person")?.str() ?: "",
            color = orNull { o.optional("color")?.int() }?.takeIf { it in PeoplePalette.entries.indices },
            since = orNull { o.optional("since")?.time() },
            state = when (orNull { o.optional("state")?.str() }) {
                "starting" -> WorkerState.Starting
                "running" -> WorkerState.Running
                "stopping" -> WorkerState.Stopping
                else -> WorkerState.Other
            },
            holdUntil = orNull { o.optional("hold_until")?.time() },
        )
    }
}
