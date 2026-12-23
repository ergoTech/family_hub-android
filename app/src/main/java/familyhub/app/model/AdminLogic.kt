package familyhub.app.model

import androidx.annotation.StringRes
import familyhub.app.R
import familyhub.hubkit.models.AdminModule
import familyhub.hubkit.models.DeployerJob
import familyhub.hubkit.models.JobState
import familyhub.hubkit.models.JobStep
import familyhub.hubkit.models.ModuleAlert
import familyhub.hubkit.models.ModuleRelease
import familyhub.hubkit.models.ModuleState
import familyhub.hubkit.models.ReleaseRef
import familyhub.hubkit.models.ReleaseState
import java.net.URI
import java.net.URISyntaxException
import java.util.Locale

// The rules of the Admin screens that are not drawing: the web's `lib/alerts`, `lib/release`, `lib/status` and
// `lib/links`, in one place so they can be tested without a view
// (`fh:ios/FamilyHub/UI/Admin/AdminLogic.swift`, family-hub v1.11.0).

// Alerts

/** One module's active alerts: the module as a whole (it answers no family) and its families, by account id. */
data class ModuleAlerts(val whole: ModuleAlert? = null, val accounts: List<ModuleAlert> = emptyList()) {
    val isEmpty: Boolean get() = whole == null && accounts.isEmpty()

    companion object {
        fun of(alerts: List<ModuleAlert>, module: String): ModuleAlerts {
            val mine = alerts.filter { it.module == module }
            return ModuleAlerts(
                whole = mine.firstOrNull { it.account == null },
                accounts = mine.filter { it.account != null }.sortedBy { it.account },
            )
        }
    }
}

// Releases

private const val ABBREV_LENGTH = 7
private const val SHORT_LENGTH = 12

/** A commit as git abbreviates it, 7 characters: the name of a version without a release tag. */
fun abbrevCommit(commit: String): String = commit.take(ABBREV_LENGTH)

/** The first 12 characters of a commit, as the deployer tags images. */
fun shortCommit(commit: String): String = commit.take(SHORT_LENGTH)

/** A version's name: its release tag, else its commit. */
fun releaseName(ref: ReleaseRef): String = ref.tag?.takeIf { it.isNotEmpty() } ?: abbrevCommit(ref.commit)

/** A module's update row (A6). */
sealed interface UpdateLook {
    /** The deployer is still asked, or cannot tell: the plain «Update». */
    data object Plain : UpdateLook

    /** «Update: from → to», and the release's page when it has one. */
    data class Update(val from: String, val to: String, val url: String?) : UpdateLook

    /** The latest version runs: by its tag, else by its commit. */
    data class Latest(val tag: String?, val commit: String) : UpdateLook

    companion object {
        fun of(release: ModuleRelease?): UpdateLook {
            val latest = release?.latest
            if (release == null || release.state == ReleaseState.Unknown || latest == null) return Plain
            return if (release.update) {
                Update(releaseName(release.installed), releaseName(latest), latest.url?.takeIf { it.isNotEmpty() }?.let(::webUrl))
            } else {
                Latest(release.installed.tag?.takeIf { it.isNotEmpty() }, abbrevCommit(release.installed.commit))
            }
        }
    }
}

/**
 * The ref an update plans by default: the latest release's tag, or for a repo without releases the allowed branch whose
 * head it compared. Null when the deployer cannot tell (the form then starts at `main`).
 */
fun updateRef(release: ModuleRelease?): String? {
    val latest = release?.latest ?: return null
    if (release.state == ReleaseState.Unknown) return null
    latest.tag?.takeIf { it.isNotEmpty() }?.let { return it }
    return latest.branch?.takeIf { it.isNotEmpty() }
}

/**
 * Whether a plan resolves to the version [module] runs: the same commit at the repo's root. Such a plan has nothing to
 * deploy. A module still deployed from a folder moves to the root even at the same commit.
 */
fun planIsInstalled(commit: String, module: AdminModule?): Boolean =
    module != null && commit.isNotEmpty() && commit == module.commit && module.path.isEmpty()

/** An `https` link, or null: a release page comes from the hub, so it is checked before it opens. */
fun webUrl(string: String): String? {
    val uri = try {
        URI(string)
    } catch (_: URISyntaxException) {
        return null
    }
    return string.takeIf { uri.scheme == "https" && !uri.host.isNullOrEmpty() }
}

// Repositories

object RepoInput {
    private val canonical = Regex("github\\.com/[A-Za-z0-9-]+/[A-Za-z0-9._-]+")

    /**
     * Accepts "owner/name", "github.com/owner/name" or an https GitHub URL (with or without `.git`) and returns the
     * deployer's form "github.com/owner/name", or null.
     */
    fun normalize(raw: String): String? {
        var s = raw.trim()
        if (s.endsWith(".git")) s = s.dropLast(".git".length)
        s = s.trimEnd('/')
        if (s.startsWith("https://")) s = s.removePrefix("https://")
        if (!s.startsWith("github.com/")) s = "github.com/$s"
        return s.takeIf { canonical.matches(it) }
    }

    /** A deployer repo ("github.com/owner/name") as a link to its GitHub page, or null for anything else. */
    fun githubUrl(repo: String): String? = repo.trim().takeIf { canonical.matches(it) }?.let { "https://$it" }
}

// Jobs

/** How a step shows in the step list. */
enum class StepLook { Pending, Running, Done, Failed }

data class StepRow(val index: Int, val step: JobStep, val look: StepLook) {
    val id: String get() = "$index-${step.name}"
}

/**
 * The job's steps on the step list's states. The deployer's step words are free-form, so anything that means finished
 * counts as done. A failed job whose steps name no failure failed at its first unfinished step; a running job whose
 * steps name no running step runs its first pending one.
 */
val DeployerJob.stepRows: List<StepRow>
    get() {
        val looks = steps.map { look(it.state) }.toMutableList()
        when (state) {
            JobState.Succeeded -> looks.indices.forEach { looks[it] = StepLook.Done }
            JobState.Failed -> {
                for (i in looks.indices) if (looks[i] == StepLook.Running) looks[i] = StepLook.Failed
                if (StepLook.Failed !in looks) {
                    looks.indexOfFirst { it != StepLook.Done }.takeIf { it >= 0 }?.let { looks[it] = StepLook.Failed }
                }
            }
            JobState.Running -> {
                if (StepLook.Running !in looks) {
                    looks.indexOfFirst { it == StepLook.Pending }.takeIf { it >= 0 }?.let { looks[it] = StepLook.Running }
                }
            }
            else -> Unit
        }
        return steps.mapIndexed { i, step -> StepRow(i, step, looks[i]) }
    }

private fun look(state: JobState): StepLook = when (state) {
    JobState.Succeeded -> StepLook.Done
    JobState.Running -> StepLook.Running
    JobState.Failed -> StepLook.Failed
    is JobState.Other -> if (state.wire in setOf("done", "ok", "skipped")) StepLook.Done else StepLook.Pending
    else -> StepLook.Pending
}

/** A step's name as a person reads it: the app's words, else the name with a capital and spaces. */
fun humanStepName(name: String, text: (Int) -> String): String {
    val known = when (name) {
        "fetch" -> R.string.job_step_fetch
        "resolve" -> R.string.job_step_resolve
        "check" -> R.string.job_step_check
        "build" -> R.string.job_step_build
        "sandbox" -> R.string.job_step_sandbox
        "swap" -> R.string.job_step_swap
        "health" -> R.string.job_step_health
        "start" -> R.string.job_step_start
        "stop" -> R.string.job_step_stop
        "remove" -> R.string.job_step_remove
        "wipe" -> R.string.job_step_wipe
        "rollback" -> R.string.job_step_rollback
        else -> null
    }
    if (known != null) return text(known)
    val spaced = name.replace('_', ' ').replace('-', ' ')
    return spaced.take(1).uppercase() + spaced.drop(1)
}

/** What a job is for, as the web's `job.title.<kind>` / `job.done.<kind>` know it. */
enum class JobKind(val wire: String, @StringRes val title: Int, @StringRes val done: Int) {
    Deploy("deploy", R.string.job_title_deploy, R.string.job_done_deploy),
    Remove("remove", R.string.job_title_remove, R.string.job_done_remove),
    Rollback("rollback", R.string.job_title_rollback, R.string.job_done_rollback),
    Start("start", R.string.job_title_start, R.string.job_done_start),
    Stop("stop", R.string.job_title_stop, R.string.job_done_stop),
    Wipe("wipe", R.string.job_title_wipe, R.string.job_done_wipe),
    ;

    companion object {
        /** The kind of a job; one this app does not know is a deploy. */
        fun of(wire: String): JobKind = entries.firstOrNull { it.wire == wire } ?: Deploy
    }
}

// Module state

/** The words of a module's state; a state the app does not know reads as stopped. */
@get:StringRes
val ModuleState.words: Int
    get() = when (this) {
        ModuleState.Deploying -> R.string.module_state_deploying
        ModuleState.Running -> R.string.module_state_running
        ModuleState.Failed -> R.string.module_state_failed
        ModuleState.Stopped, is ModuleState.Other -> R.string.module_state_stopped
    }

// Allowlist

/** One entry of the deployer's allowlist: `host/owner/name@ref,ref`. */
data class AllowEntry(val repo: String, val refs: List<String>, val wildcard: Boolean) {
    val id: String get() = repo + "@" + refs.joinToString(",")

    companion object {
        operator fun invoke(pattern: String): AllowEntry {
            val at = pattern.indexOf('@')
            val repo = if (at >= 0) pattern.substring(0, at) else pattern
            val refs = if (at >= 0) pattern.substring(at + 1).split(',').map { it.trim() }.filter { it.isNotEmpty() } else emptyList()
            return AllowEntry(repo, refs, wildcard = '*' in repo)
        }
    }
}

// Secrets

/** A secret's name (A8): capitals, digits and underscores, at most 64, never the hub's own. */
object SecretName {
    private val shape = Regex("[A-Z][A-Z0-9_]{0,63}")
    private val reserved = setOf("HUB_KEK", "HUB_DB_URL")

    fun isValid(name: String): Boolean = shape.matches(name) && name !in reserved
}

// Quotes

/** A name in the language's own quotes, as the web's `quote(name, lang)` does. */
fun quoted(name: String, locale: Locale): String = when (locale.language) {
    "uk", "es", "it", "ar" -> "«$name»"
    // Brazil writes “…”, Portugal «…».
    "pt" -> if (locale.country == "BR") "“$name”" else "«$name»"
    "fr" -> "«\u202F$name\u202F»"
    "de" -> "„$name“"
    "pl", "nl" -> "„$name”"
    // Traditional Chinese writes 「…」.
    "zh" -> if (locale.script == "Hant" || locale.country in setOf("TW", "HK", "MO")) "「$name」" else "“$name”"
    else -> "“$name”"
}
