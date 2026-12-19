package familyhub.fakehub

import familyhub.hubkit.models.JobState
import familyhub.hubkit.models.JobStep
import familyhub.hubkit.models.DeployerJob
import java.time.Duration
import java.time.Instant

// The rules of the fake deployer that need no state (`fh:ios/HubKit/Sources/HubKit/Fakes/FakeHub.swift`, "Superadmin:
// modules" and "Superadmin: alerts", family-hub v1.11.0): release tags, versions, the allowlist's patterns, the steps of
// a job and the shapes the hub accepts for the Telegram settings.
internal object FakeAdminRules {
    /** How long a mock job step takes. */
    val STEP: Duration = Duration.ofMillis(1100)

    /** A job stays `queued` this long before it runs. */
    private val QUEUED: Duration = Duration.ofMillis(300)

    val jobSteps: Map<String, List<String>> = mapOf(
        "deploy" to listOf("fetch", "build", "sandbox", "swap"),
        "rollback" to listOf("rollback", "start"),
        "start" to listOf("start"),
        "stop" to listOf("stop"),
        "remove" to listOf("stop", "remove"),
        "wipe" to listOf("wipe"),
    )

    /** `vMAJOR.MINOR.PATCH`. */
    fun isReleaseTag(s: String): Boolean = s.startsWith("v") && isVersion(s.drop(1))

    fun isVersion(s: String): Boolean {
        val parts = s.split('.')
        return parts.size == 3 && parts.all { p ->
            p.isNotEmpty() && p.all { it in '0'..'9' } && (p == "0" || !p.startsWith("0"))
        }
    }

    /** [a] is a higher version than [b] (both `X.Y.Z`). */
    fun above(a: String, b: String): Boolean {
        val x = a.split('.').map { it.toIntOrNull() ?: 0 }
        val y = b.split('.').map { it.toIntOrNull() ?: 0 }
        for (i in 0 until 3) if (x[i] != y[i]) return x[i] > y[i]
        return false
    }

    /** Whether the allowlist's [entry] lets [repo] at [ref] in. */
    fun matchAllow(entry: String, repo: String, ref: String): Boolean {
        val parts = entry.split('@', limit = 2)
        val pattern = parts[0].lowercase()
        val r = repo.lowercase()
        val repoOk = if (pattern.endsWith("/*")) r.startsWith(pattern.dropLast(1)) else pattern == r
        val refs = if (parts.size > 1) parts[1].split(',') else listOf("main")
        return repoOk && (isReleaseTag(ref) || ref in refs)
    }

    fun isModuleId(s: String): Boolean =
        s.length in 2..31 && s.first() in 'a'..'z' && s.all { it in 'a'..'z' || it in '0'..'9' || it == '-' }

    fun isChatId(s: String): Boolean {
        if (s.startsWith("@")) {
            val rest = s.drop(1)
            return rest.length in 5..32 && rest.all { it.isAsciiLetter() || it in '0'..'9' || it == '_' }
        }
        val digits = if (s.startsWith("-")) s.drop(1) else s
        return digits.length in 1..20 && digits.all { it in '0'..'9' }
    }

    fun isBotToken(s: String): Boolean {
        val parts = s.split(':', limit = 2)
        if (parts.size != 2 || parts[0].length !in 1..20 || !parts[0].all { it in '0'..'9' } || parts[1].length !in 1..100) {
            return false
        }
        return parts[1].all { it.isAsciiLetter() || it in '0'..'9' || it == '_' || it == '-' }
    }

    private fun Char.isAsciiLetter() = this in 'a'..'z' || this in 'A'..'Z'

    /** A secret's name: capitals, digits and underscores, at most 64, starting with a capital. */
    fun isSecretName(s: String): Boolean =
        s.length <= 64 && s.firstOrNull()?.let { it in 'A'..'Z' } == true &&
            s.all { it in 'A'..'Z' || it in '0'..'9' || it == '_' }

    /** What a job looks like at [now], and whether it ended well (then its effect takes place). */
    class JobView(val job: DeployerJob, val succeeded: Boolean)

    fun view(j: MJob, now: Instant): JobView {
        val elapsed = Duration.between(j.started, now).toMillis().coerceAtLeast(0) / 1000.0
        val stepSeconds = STEP.toMillis() / 1000.0
        val failIndex = j.fail?.let { j.steps.indexOf(it) }?.takeIf { it >= 0 }
        val current = (elapsed / stepSeconds).toInt()
        val finished = if (failIndex != null) current > failIndex else current >= j.steps.size
        val failed = finished && failIndex != null
        val steps = j.steps.mapIndexed { i, name ->
            var state: JobState = JobState.Queued
            if (i < current) state = JobState.Succeeded
            if (i == current) state = JobState.Running
            if (failed && failIndex != null) {
                if (i == failIndex) state = JobState.Failed else if (i > failIndex) state = JobState.Queued
            }
            if (finished && !failed) state = JobState.Succeeded
            JobStep(name, state, detail = if (state == JobState.Failed) "tools/list does not match the manifest" else null)
        }
        val lines = mutableListOf(
            "#1 [internal] load build definition from Dockerfile",
            "#2 [internal] load metadata for gcr.io/distroless/static:nonroot",
        )
        if (current >= 2 || finished) {
            lines += listOf("#9 exporting to image", "#9 naming to fh-mod-${j.module}:${FakeData.commitOf(j.module).take(12)} done")
        }
        if (failed) {
            lines += listOf(
                "conformance: tools/list: \"status\" is in the manifest but not served",
                "sandbox: the module failed its checks; the old version keeps running",
            )
        }
        val state: JobState = when {
            finished -> if (failed) JobState.Failed else JobState.Succeeded
            elapsed < QUEUED.toMillis() / 1000.0 -> JobState.Queued
            else -> JobState.Running
        }
        val end = if (finished) j.started.plusMillis((STEP.toMillis() * ((failIndex?.plus(1)) ?: j.steps.size))) else null
        val job = DeployerJob(
            id = j.id, module = j.module, kind = j.kind, state = state, steps = steps,
            logTail = if (j.kind == "deploy") lines.joinToString("\n") else "", startedAt = j.started, finishedAt = end,
        )
        return JobView(job, succeeded = finished && !failed)
    }
}
