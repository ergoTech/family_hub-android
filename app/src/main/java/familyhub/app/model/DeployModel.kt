package familyhub.app.model

import androidx.compose.runtime.Stable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import familyhub.app.R
import familyhub.hubkit.models.AdminModule
import familyhub.hubkit.models.DeployRequest
import familyhub.hubkit.models.JobState
import familyhub.hubkit.models.PlanRequest
import familyhub.hubkit.models.PlanResponse
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Job
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.launch
import java.time.Instant

/**
 * What A5 opens with (`DeployStart` of `fh:ios/FamilyHub/UI/Admin/AdminTab.swift`): [module] for an update of that
 * module, nothing for a new one. [repo] and [ref] name the source at once, for a test or a preview.
 */
data class DeployStart(val module: String? = null, val repo: String? = null, val ref: String? = null)

/**
 * The flow of A5, away from the view so it can be tested: where the module comes from → the deployer's plan → deploy
 * (step-up) → the job (`DeployModel` of `fh:ios/FamilyHub/UI/Admin/AdminDeploy.swift`, family-hub v1.16.0). Read and
 * changed on the main thread; Compose observes its fields.
 *
 * The page keeps it in [ActiveHub.kept], so a rotation loses neither the plan nor the typed secrets; [close], called
 * when the page is left, stops waiting for a plan.
 */
@Stable
class DeployModel(
    val start: DeployStart,
    private val hub: ActiveHub,
    private val store: AdminStore,
    private val now: () -> Instant = Instant::now,
) : AutoCloseable {
    data class Source(val repo: String, val ref: String)

    sealed interface Phase {
        /** An update asks the deployer which release is the latest. */
        data object Waiting : Phase

        /** The repository and the branch, tag or commit. */
        data object Form : Phase

        /** The deployer reads the repo; it can take minutes. */
        data object Planning : Phase

        data class Plan(val plan: PlanResponse) : Phase

        data class PlanFailed(val error: Throwable) : Phase

        /** The job of [jobModel] runs, or ran. */
        data object Deploying : Phase
    }

    var phase: Phase by mutableStateOf(Phase.Waiting)
        private set

    /** What was planned last. */
    var source: Source? by mutableStateOf(null)
        private set

    var planStartedAt: Instant by mutableStateOf(now())
        private set

    var busy: Boolean by mutableStateOf(false)
        private set

    /** A deploy the hub refused. */
    var error: Throwable? by mutableStateOf(null)

    // The source form.

    var repo: String by mutableStateOf("")

    var ref: String by mutableStateOf(DEFAULT_REF)

    /** The repo is judged when «Check» is pressed, never while it is typed. */
    var repoJudged: Boolean by mutableStateOf(false)
        private set

    /** The secrets typed for the module's manifest names. Never saved, never logged. */
    var secrets: Map<String, String> by mutableStateOf(emptyMap())

    // The job.

    var jobModel: JobModel? by mutableStateOf(null)
        private set

    var jobModuleId: String by mutableStateOf("")
        private set

    var jobModuleName: String by mutableStateOf("")
        private set

    var jobEnd: JobState? by mutableStateOf(null)
        private set

    private var opening: Job? = null
    private var planTask: Job? = null

    /** The module this page updates (null for a new one, or one that is not installed). */
    val current: AdminModule? get() = start.module?.let(store::module)

    /** The module the plan would replace. */
    fun target(plan: PlanResponse): AdminModule? = store.module(plan.manifest.id)

    val repoValid: Boolean get() = RepoInput.normalize(repo) != null

    /** The repo field's error: only after «Check» judged it. */
    val repoError: Boolean get() = repoJudged && !repoValid

    // Steps

    /** [begin], once, in the app's scope: a rotation must not start it again. */
    fun open() {
        if (opening == null) opening = hub.launch { begin() }
    }

    /**
     * The first step: an update plans the latest release at once, or shows the form at `main` when the deployer cannot
     * tell.
     */
    suspend fun begin() {
        start.repo?.let { named ->
            repo = named
            ref = start.ref ?: DEFAULT_REF
            val normalized = RepoInput.normalize(named)
            if (normalized != null) plan(Source(normalized, ref)) else phase = Phase.Form
            return
        }
        val id = start.module
        if (id == null) {
            phase = Phase.Form
            return
        }
        if (store.modules == null) store.refreshModules()
        val module = store.module(id)
        if (module == null) {
            phase = Phase.Form
            return
        }
        phase = Phase.Waiting
        store.loadRelease(id)
        val latest = updateRef(store.releases[id])
        if (latest != null) {
            plan(Source(module.repo, latest))
        } else {
            repo = module.repo
            ref = DEFAULT_REF
            phase = Phase.Form
        }
    }

    /** «Check». */
    suspend fun submitSource() {
        if (repo.isBlank()) return
        repoJudged = true
        val normalized = RepoInput.normalize(repo) ?: return
        plan(Source(normalized, ref.trim().ifEmpty { DEFAULT_REF }))
    }

    /** Typing again clears the verdict on the repo. */
    fun repoEdited() {
        repoJudged = false
    }

    fun editSource() {
        // A deploy on its way ends on the job's steps: a plan started meanwhile would take that page away.
        if (busy) return
        planTask?.cancel()
        source?.let {
            repo = it.repo
            ref = it.ref
        }
        phase = Phase.Form
    }

    /** Reads the repo. Leaving the page ([close]) stops waiting for the answer. */
    suspend fun plan(source: Source) {
        planTask?.cancel()
        this.source = source
        planStartedAt = now()
        phase = Phase.Planning
        coroutineScope {
            planTask = launch {
                try {
                    val plan = hub.call { it.plan(PlanRequest(source.repo, source.ref)) }
                    ensureActive()
                    store.module(plan.manifest.id)?.let { store.loadRelease(it.id) }
                    ensureActive()
                    secrets = emptyMap()
                    phase = Phase.Plan(plan)
                } catch (_: ActionDroppedException) {
                    // The session ended or another hub took over: the page goes away with it.
                } catch (e: CancellationException) {
                    throw e
                } catch (e: Exception) {
                    ensureActive()
                    phase = Phase.PlanFailed(e)
                }
            }
        }
    }

    suspend fun retryPlan() {
        source?.let { plan(it) }
    }

    override fun close() {
        opening?.cancel()
        planTask?.cancel()
    }

    // The plan

    /** Whether the plan is the version that runs. */
    fun isInstalled(plan: PlanResponse): Boolean = planIsInstalled(plan.commit, target(plan))

    /** A finding marked red, or a repo that is not allowed, blocks the install. */
    fun isBlocked(plan: PlanResponse): Boolean = !plan.allowed || plan.problems.any { it.fatal }

    /** The secrets the manifest names, when there is something to deploy. */
    fun secretNames(plan: PlanResponse): List<String> = if (isInstalled(plan)) emptyList() else plan.manifest.secrets

    /** «Install» / «Update»: step-up, then the job. */
    suspend fun deploy(plan: PlanResponse) {
        val source = source ?: return
        if (busy) return
        busy = true
        error = null
        try {
            val manifest = plan.manifest
            val name = manifest.name.ifEmpty { manifest.id }
            val words = hub.text(
                if (target(plan) != null) R.string.stepup_action_update else R.string.stepup_action_install,
                quoted(name, hub.locale),
            )
            val values = secrets.filterValues { it.isNotEmpty() }
            val request = DeployRequest(
                repo = source.repo,
                commit = plan.commit,
                tag = plan.tag?.takeIf { it.isNotEmpty() },
                secrets = values.ifEmpty { null },
            )
            val job = hub.call(stepUp = words) { it.deploy(manifest.id, request) }
            secrets = emptyMap()
            jobModel = JobModel(job).also { model ->
                model.onEnd = { ended ->
                    store.jobEnded()
                    jobEnd = ended.state
                }
            }
            jobModuleId = manifest.id
            jobModuleName = name
            jobEnd = null
            phase = Phase.Deploying
        } catch (_: ActionDroppedException) {
            // A cancelled prompt: the page stays on the plan and says nothing.
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            error = e
        } finally {
            busy = false
        }
    }

    /** «Retry» after a failed job: back to the plan, read again. */
    suspend fun retryAfterFailure() {
        jobModel = null
        retryPlan()
    }

    private companion object {
        const val DEFAULT_REF = "main"
    }
}
