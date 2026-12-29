package familyhub.hubkit.models

import familyhub.hubkit.tabs.moduleDisplayName
import java.time.Instant

// The superadmin's models: the answers and requests of `/api/admin/...`
// (`fh:ios/HubKit/Sources/HubKit/Models/AdminModels.swift`, `AccountModels.swift`, family-hub v1.11.0). Read and written
// by [AdminJson], by the rules of the Swift `Codable` models. Renamed where the iOS name would clash with a Kotlin or an
// app type: `Visibility` is [ModuleVisibility], `Job` is [DeployerJob], `Manifest` is [ModuleManifest], `Problem` is
// [PlanProblem].

/** A module's state in the deployer. A state of a newer deployer reads as [Other]. */
sealed interface ModuleState {
    /** The state as the deployer writes it. */
    val wire: String

    data object Deploying : ModuleState { override val wire = "deploying" }

    data object Running : ModuleState { override val wire = "running" }

    data object Stopped : ModuleState { override val wire = "stopped" }

    data object Failed : ModuleState { override val wire = "failed" }

    /** A state this app does not know, as the deployer wrote it. */
    data class Other(override val wire: String) : ModuleState

    /** The module runs, or is on its way to: the web's «running» tone. */
    val isRunning: Boolean get() = this == Running || this == Deploying

    companion object {
        fun fromWire(wire: String): ModuleState = when (wire) {
            "deploying" -> Deploying
            "running" -> Running
            "stopped" -> Stopped
            "failed" -> Failed
            else -> Other(wire)
        }
    }
}

/** Which families see a module: all, or the listed account ids (`Visibility`). */
data class ModuleVisibility(val all: Boolean, val accounts: List<String> = emptyList())

/** `GET /api/admin/modules`: an installed module. */
data class AdminModule(
    val id: String,
    val name: String,
    val version: String,
    val repo: String,
    val path: String = "",
    val commit: String,
    /** The release tag `vX.Y.Z` the running version was deployed by. */
    val tag: String? = null,
    val state: ModuleState,
    val deployedAt: Instant,
    val visibility: ModuleVisibility,
    /** How many families have it on. */
    val enabledIn: Int,
    /** The secret names its manifest declares, never the values. */
    val secrets: List<String> = emptyList(),
    /** The manifest's tab title per language; empty for a module without a tab. */
    val title: Map<String, String> = emptyMap(),
    /** Its manifest declares workers: only then are its sessions asked for. */
    val workers: Boolean = false,
) {
    /** The name the screens show ([moduleDisplayName]). */
    fun displayName(language: String): String = moduleDisplayName(name, title, language)
}

/** `GET /api/admin/modules/kept`: a module removed with its data kept, and how many families still hold it. */
data class KeptModule(val id: String, val keptIn: Int)

/** A release check's verdict. */
sealed interface ReleaseState {
    /** A newer release exists. */
    data object Update : ReleaseState

    /** The running version is the latest release. */
    data object Latest : ReleaseState

    /** The repo has no release tags. */
    data object NoReleases : ReleaseState

    /** The deployer could not read the repo. */
    data object Unknown : ReleaseState

    /** A verdict this app does not know, as the deployer wrote it. */
    data class Other(val wire: String) : ReleaseState

    /** The verdict as the deployer writes it. */
    val wireName: String
        get() = when (this) {
            Update -> "update"
            Latest -> "latest"
            NoReleases -> "no_releases"
            Unknown -> "unknown"
            is Other -> wire
        }

    companion object {
        fun fromWire(wire: String): ReleaseState = when (wire) {
            "update" -> Update
            "latest" -> Latest
            "no_releases" -> NoReleases
            "unknown" -> Unknown
            else -> Other(wire)
        }
    }
}

/** One version of a module in a release check. */
data class ReleaseRef(
    val commit: String,
    val tag: String? = null,
    /** The installed manifest's version, or `X.Y.Z` of a release. */
    val version: String? = null,
    /** For a repo without release tags: the allowed branch whose head the commit is. */
    val branch: String? = null,
    /** The release's page. */
    val url: String? = null,
)

/** `GET /api/admin/modules/{id}/release`. */
data class ModuleRelease(
    val module: String,
    val state: ReleaseState,
    val update: Boolean,
    val installed: ReleaseRef,
    val latest: ReleaseRef? = null,
    /** Why the state is unknown. */
    val message: String? = null,
    val checkedAt: Instant? = null,
)

/** A job's, or a job step's, state. A state of a newer deployer reads as [Other]. */
sealed interface JobState {
    /** The state as the deployer writes it. */
    val wire: String

    data object Queued : JobState { override val wire = "queued" }

    data object Running : JobState { override val wire = "running" }

    data object Succeeded : JobState { override val wire = "succeeded" }

    data object Failed : JobState { override val wire = "failed" }

    /** A state this app does not know, as the deployer wrote it. */
    data class Other(override val wire: String) : JobState

    /** The job ended, well or not. */
    val isDone: Boolean get() = this == Succeeded || this == Failed

    companion object {
        fun fromWire(wire: String): JobState = when (wire) {
            "queued" -> Queued
            "running" -> Running
            "succeeded" -> Succeeded
            "failed" -> Failed
            else -> Other(wire)
        }
    }
}

/** A step of a deployer job. */
data class JobStep(
    val name: String,
    /** The step's state, in the job's words. */
    val state: JobState,
    val detail: String? = null,
)

/** A deployer job (`GET /api/admin/jobs/{id}`, and the answer of every deployer write). */
data class DeployerJob(
    val id: String,
    val module: String,
    /** "deploy", "rollback", "start", "stop", "remove", "wipe". */
    val kind: String,
    val state: JobState,
    val steps: List<JobStep>,
    /** The build and check output, secrets redacted. */
    val logTail: String = "",
    val startedAt: Instant,
    val finishedAt: Instant? = null,
) {
    /** The job ended, well or not. */
    val isDone: Boolean get() = state.isDone
}

/** A tool a module serves. */
data class ManifestTool(
    val name: String,
    val title: String,
    val description: String? = null,
    /** "read" or "write". */
    val access: String,
)

/** A setup field as the manifest declares it. */
data class ManifestSetupField(
    val key: String,
    val label: LocalizedText,
    val type: SetupFieldType,
    val required: Boolean = false,
    val step: String? = null,
)

/** A module's manifest (`contract.Manifest`) as the deployer's plan shows it. */
data class ModuleManifest(
    val contract: Int = 1,
    val id: String,
    val name: String,
    val description: String,
    val version: String,
    val http: Http = Http(port = 8080, health = "/healthz", mcp = "/mcp"),
    val tools: List<ManifestTool> = emptyList(),
    val processes: Map<String, ProcessSpec> = emptyMap(),
    val storage: Storage = Storage(volume = false),
    val egress: List<String> = emptyList(),
    val setup: List<ManifestSetupField> = emptyList(),
    val setupScope: SetupScope = SetupScope.Account,
    val setupSteps: List<SetupStep> = emptyList(),
    val setupErrors: Map<String, LocalizedText> = emptyMap(),
    val personDelete: Boolean = false,
    val secrets: List<String> = emptyList(),
    val limits: Limits? = null,
) {
    data class Http(val port: Int, val health: String, val mcp: String)

    data class Storage(val volume: Boolean, val database: String? = null)

    data class ProcessSpec(val command: List<String>)

    data class Limits(val memory: String? = null, val cpus: Double? = null, val pids: Int? = null)
}

/** A finding of the deployer's check of a module. */
data class PlanProblem(
    val code: String,
    val message: String,
    /** The module cannot be deployed. */
    val fatal: Boolean,
)

/** `POST /api/admin/modules/plan`: the request. */
data class PlanRequest(
    /** "github.com/owner/name". */
    val repo: String,
    /** A branch, a tag or a 40-character commit. */
    val ref: String,
    /** The module's directory: always "" (a module is its repo's root). */
    val path: String = "",
)

/** `POST /api/admin/modules/plan`: what the deployer found. */
data class PlanResponse(
    /** The repo matches the allowlist. */
    val allowed: Boolean,
    val commit: String,
    /** The ref, when it is a release tag. */
    val tag: String? = null,
    val manifest: ModuleManifest,
    val problems: List<PlanProblem>,
)

/**
 * `POST /api/admin/modules/{id}/deploy`. [secrets] are never returned by the hub, so [toString] leaves them out.
 */
data class DeployRequest(
    val repo: String,
    /** The 40-character commit the plan answered. */
    val commit: String,
    /** The release tag, when the plan named one. */
    val tag: String? = null,
    val path: String = "",
    /** Manifest secrets to set or replace. Never log them. */
    val secrets: Map<String, String>? = null,
) {
    override fun toString(): String = "DeployRequest(repo=$repo, commit=$commit, tag=$tag, path=$path)"
}

/** What `DELETE /api/admin/modules/{id}` does with the families' data. */
enum class ModuleDataChoice(val wire: String) {
    /** Keep it: the module can come back to it. */
    Keep("keep"),

    /** Erase it. */
    Wipe("wipe"),
}

/** `GET /api/admin/allowlist`: the repos the deployer may install, as `host/owner/name[@ref,ref]`. */
data class Allowlist(val patterns: List<String>)

/** `GET /api/admin/alerts`: a module unhealthy for a family or, without [account], not answering at all. */
data class ModuleAlert(val module: String, val account: String? = null, val since: Instant)

/** `GET` and `PUT /api/admin/alerts/telegram`: never the token, only whether one is set. */
data class TelegramSettings(
    val chatId: String,
    val tokenSet: Boolean,
    /** The module ids the hub watches, sorted. */
    val watched: List<String>,
)

/**
 * `PUT /api/admin/alerts/telegram`: a null field stays; for [chatId] and [token] "" clears and a value replaces;
 * [watched] replaces the list. [toString] leaves the [token] out.
 */
data class TelegramUpdate(
    val chatId: String? = null,
    /** The bot token. Never log it. */
    val token: String? = null,
    val watched: List<String>? = null,
) {
    override fun toString(): String = "TelegramUpdate(chatId=$chatId, token=${if (token == null) "null" else "…"}, watched=$watched)"
}

/** An owner of an account, as the superadmin's account list shows it with recovery on. */
data class AdminOwner(
    val id: String,
    val name: String,
    /** Whether the viewer may recover this owner, and their live recovery link if there is one. */
    val recovery: RecoveryState = RecoveryState.NotAllowed,
)

/** `GET /api/admin/accounts`: an account as the superadmin sees it (counts only, never its data). */
data class AdminAccount(
    val id: String,
    val name: String,
    /** How many people. */
    val members: Int,
    /** How many modules it has switched on. */
    val modules: Int,
    val createdAt: Instant,
    /** Its owners who are not superadmins, oldest first; only with recovery on. */
    val owners: List<AdminOwner>? = null,
)

/**
 * `POST /api/admin/accounts`: the new account and its owner's invite. The invite's URL is a secret until redeemed:
 * [toString] leaves it out.
 */
data class AdminAccountCreated(val account: AccountRef, val invite: Invite) {
    data class Invite(
        /** Secret until redeemed. Never log it. */
        val url: String,
        val expiresAt: Instant,
    ) {
        override fun toString(): String = "Invite(expiresAt=$expiresAt)"
    }
}
