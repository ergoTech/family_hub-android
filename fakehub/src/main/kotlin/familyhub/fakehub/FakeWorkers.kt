package familyhub.fakehub

import familyhub.hubkit.icons.PeoplePalette
import familyhub.hubkit.models.AdminWorker
import familyhub.hubkit.models.AdminWorkers
import familyhub.hubkit.models.WorkerState
import java.time.Duration
import java.time.Instant

/** The workers of the one module of the fake hub that declares them. */
internal data class MWorkers(
    val module: String,
    val limit: Int,
    val max: Int,
    val workers: List<AdminWorker>,
) {
    fun view() = AdminWorkers(limit, max, workers)

    companion object {
        /** The iOS FakeHub's sample: three sessions of two families (one held, one stopping), or none. */
        fun sample(module: String, running: Boolean, now: Instant) = MWorkers(
            module, limit = 3, max = 4,
            workers = if (!running) emptyList() else listOf(
                session("w-0123456789abcdef", "Our Family", "Alice", 1, now, minutes = 10, holdMinutes = 40),
                session("w-1123456789abcdef", "Kowalski Family", "Carlos", 1, now, minutes = 4),
                session("w-2123456789abcdef", "Kowalski Family", "Dana", 4, now, minutes = 22, state = WorkerState.Stopping),
            ),
        )

        /** The demo's browser: a session of the person's own family and one of another, in the demo's words. */
        fun demo(module: String, family: String, other: String, now: Instant) = MWorkers(
            module, limit = 2, max = 4,
            workers = listOf(
                session("w-3123456789abcdef", family, "Alice", PeoplePalette.familyOrder[0], now, minutes = 12, holdMinutes = 30),
                session("w-4123456789abcdef", other, "Morgan", PeoplePalette.familyOrder[0], now, minutes = 3),
            ),
        )

        private fun session(
            id: String, family: String, person: String, color: Int, now: Instant, minutes: Long,
            holdMinutes: Long? = null, state: WorkerState = WorkerState.Running,
        ) = AdminWorker(
            id, family, person, color, now.minus(Duration.ofMinutes(minutes)), state,
            holdMinutes?.let { now.plus(Duration.ofMinutes(it)) },
        )
    }
}
