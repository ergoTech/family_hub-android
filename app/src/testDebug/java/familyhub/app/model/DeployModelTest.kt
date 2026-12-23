package familyhub.app.model

import familyhub.app.R
import familyhub.fakehub.FakeHub
import familyhub.fakehub.Scenario
import familyhub.hubkit.auth.PasskeyError
import familyhub.hubkit.client.HubApi
import familyhub.hubkit.client.HubError
import familyhub.hubkit.models.DeployRequest
import familyhub.hubkit.models.DeployerJob
import familyhub.hubkit.models.JobState
import familyhub.hubkit.models.ModuleManifest
import familyhub.hubkit.models.ModuleState
import familyhub.hubkit.models.PlanProblem
import familyhub.hubkit.models.PlanRequest
import familyhub.hubkit.models.PlanResponse
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.cancelAndJoin
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.time.Instant
import kotlin.time.Duration.Companion.milliseconds

/**
 * A5 on a fake hub: where the module comes from → the plan → deploy → the job. The cases of `DeployModelTests` of
 * `fh:ios/FamilyHubTests/Admin/DeployModelTests.swift` (family-hub v1.16.0), under the same names, and after them the
 * Android app's own.
 */
class DeployModelTest {
    /** A clock a test moves by hand, so the fake hub's jobs finish when the test says. */
    private class TestClock {
        @Volatile var time: Instant = Instant.now()

        fun advance(seconds: Long) {
            time = time.plusSeconds(seconds)
        }
    }

    private val clock = TestClock()
    private val apps = mutableListOf<FamilyApp>()

    @After
    fun tearDown() = apps.forEach { it.close() }

    private fun app(fresh: Boolean = true, client: (FakeHub) -> HubApi = { it }): FamilyApp =
        FamilyApp.make(Scenario.Default, stepUpFresh = fresh, now = { clock.time }, client = client).also { apps += it }

    private fun FamilyApp.store(): AdminStore = AdminStore(hub).also { runBlocking { it.refreshModules() } }

    private fun FamilyApp.model(start: DeployStart = DeployStart(), store: AdminStore = store()) = DeployModel(start, hub, store)

    private val DeployModel.plan: PlanResponse
        get() = checkNotNull(phase as? DeployModel.Phase.Plan) { "expected a plan, not $phase" }.plan

    @Test
    fun aNewModuleStartsOnTheSourceForm() = runBlocking {
        val model = app().model()
        model.begin()
        assertEquals(DeployModel.Phase.Form, model.phase)
        assertEquals("main", model.ref)
    }

    @Test
    fun theRepoIsJudgedOnlyWhenCheckIsPressed() = runBlocking {
        val model = app().model()
        model.begin()
        model.repo = "not a repo"
        assertFalse(model.repoError)
        model.submitSource()
        assertTrue(model.repoError)
        assertEquals("a bad repo must stay on the form", DeployModel.Phase.Form, model.phase)
        model.repoEdited()
        assertFalse(model.repoError)
    }

    @Test
    fun anAllowedRepoIsPlannedAtItsRef() = runBlocking {
        val model = app().model()
        model.begin()
        model.repo = "https://github.com/example/hello.git"
        model.submitSource()
        val plan = model.plan
        assertTrue(plan.allowed && plan.manifest.id == "hello")
        assertEquals(DeployModel.Source("github.com/example/hello", "main"), model.source)
        assertFalse(model.isBlocked(plan))
    }

    @Test
    fun aRepoThatIsNotAllowedGetsTheNotAllowedPlan() = runBlocking {
        val model = app().model()
        model.begin()
        model.repo = "example/unknown-thing"
        model.submitSource()
        assertFalse(model.plan.allowed)
        assertTrue(model.isBlocked(model.plan))
    }

    @Test
    fun aFatalFindingBlocksTheInstallButAWarningDoesNot() {
        val model = app().model()
        val manifest = ModuleManifest(id = "x", name = "X", description = "", version = "1.0.0")
        fun plan(vararg problems: PlanProblem) =
            PlanResponse(allowed = true, commit = "a".repeat(40), manifest = manifest, problems = problems.toList())
        assertTrue(model.isBlocked(plan(PlanProblem("manifest.tools", "m", fatal = true))))
        assertFalse(model.isBlocked(plan(PlanProblem("egress.host", "m", fatal = false))))
        assertFalse(model.isBlocked(plan()))
    }

    @Test
    fun editingTheSourceComesBackToTheFormWithItsValues() = runBlocking {
        val model = app().model(DeployStart(repo = "github.com/example/hello", ref = "main"))
        model.begin()
        model.editSource()
        assertEquals(DeployModel.Phase.Form, model.phase)
        assertEquals("github.com/example/hello", model.repo)
    }

    @Test
    fun anUpdatePlansTheLatestReleaseAtOnce() = runBlocking {
        val model = app().model(DeployStart(module = "school"))
        model.begin()
        val plan = model.plan
        assertEquals("v1.5.0", model.source?.ref)
        assertEquals("v1.5.0", plan.tag)
        assertEquals("school", model.target(plan)?.id)
        assertFalse(model.isInstalled(plan))
        assertEquals("school", model.current?.id)
    }

    @Test
    fun aPlanOfTheRunningVersionOffersNothingToDeploy() = runBlocking {
        val model = app().model(DeployStart(module = "photos"))
        model.begin()
        assertTrue(model.isInstalled(model.plan))
        assertTrue(model.secretNames(model.plan).isEmpty())
    }

    @Test
    fun aModuleThatIsNotInstalledStartsOnTheForm() = runBlocking {
        val model = app().model(DeployStart(module = "weather"))
        model.begin()
        assertEquals(DeployModel.Phase.Form, model.phase)
        assertNull(model.current)
    }

    @Test
    fun installingSendsOnlyTheSecretsThatWereFilledAndFollowsTheJob() = runBlocking {
        var sent: DeployRequest? = null
        val app = app(client = { fake ->
            object : HubApi by fake {
                override suspend fun deploy(moduleId: String, request: DeployRequest): DeployerJob {
                    sent = request
                    return fake.deploy(moduleId, request)
                }
            }
        })
        val store = app.store()
        val model = app.model(DeployStart(repo = "github.com/example/weather-mcp", ref = "main"), store)
        model.begin()
        assertEquals(listOf("API_TOKEN"), model.secretNames(model.plan))
        model.secrets = mapOf("API_TOKEN" to "", "OTHER" to "x")
        model.deploy(model.plan)
        assertEquals(mapOf("OTHER" to "x"), sent?.secrets)
        assertEquals(DeployModel.Phase.Deploying, model.phase)
        assertTrue("no secret is kept once it was sent", model.secrets.isEmpty())
        val job = model.jobModel!!
        assertEquals("deploy", job.job?.kind)
        clock.advance(60)
        job.run(app.hub)
        assertEquals(JobState.Succeeded, model.jobEnd)
        assertEquals(ModuleState.Running, store.module("weather-mcp")?.state)
    }

    @Test
    fun deployAsksForFaceIDWithTheModulesNameAndStaysQuietWhenCancelled() = runBlocking {
        val app = app(fresh = false)
        val model = app.model(DeployStart(repo = "github.com/example/hello", ref = "main"))
        model.begin()
        app.env.verifier.failure = PasskeyError.CANCELLED
        model.deploy(model.plan)
        assertTrue("a cancelled prompt stays on the plan", model.phase is DeployModel.Phase.Plan)
        assertNull(model.error)
        assertFalse(model.busy)
        app.env.verifier.failure = null
        model.deploy(model.plan)
        assertEquals(DeployModel.Phase.Deploying, model.phase)
        val name = quoted(app.fake.adminModules().first { it.id == "hello" }.name, app.hub.locale)
        assertEquals(
            app.hub.text(R.string.stepup_text, app.hub.text(R.string.stepup_action_update, name)),
            app.reasons.last(),
        )
    }

    @Test
    fun aFailedJobCanBePlannedAgain() = runBlocking {
        val app = app()
        val model = app.model(DeployStart(repo = "github.com/example/broken-module", ref = "main"))
        model.begin()
        model.deploy(model.plan)
        val job = model.jobModel!!
        clock.advance(60)
        job.run(app.hub)
        assertEquals(JobState.Failed, model.jobEnd)
        assertTrue(job.job!!.stepRows.any { it.look == StepLook.Failed })
        model.retryAfterFailure()
        assertNull(model.jobModel)
        assertTrue(model.phase is DeployModel.Phase.Plan)
    }

    @Test
    fun aPlanErrorOffersRetry() = runBlocking {
        var failing = true
        val app = app(client = { fake ->
            object : HubApi by fake {
                override suspend fun plan(request: PlanRequest): PlanResponse {
                    if (failing) throw HubError.unreachable()
                    return fake.plan(request)
                }
            }
        })
        val model = app.model(DeployStart(repo = "github.com/example/hello", ref = "main"))
        model.begin()
        assertTrue(model.phase is DeployModel.Phase.PlanFailed)
        failing = false
        model.retryPlan()
        assertTrue(model.plan.allowed)
    }

    // Android's own

    @Test
    fun leavingThePageStopsWaitingForThePlan() = runBlocking {
        val asked = CompletableDeferred<Unit>()
        val answer = CompletableDeferred<Unit>()
        var cancelled = false
        val app = app(client = { fake ->
            object : HubApi by fake {
                override suspend fun plan(request: PlanRequest): PlanResponse {
                    asked.complete(Unit)
                    try {
                        answer.await()
                    } finally {
                        cancelled = !answer.isCompleted
                    }
                    return fake.plan(request)
                }
            }
        })
        val model = app.model(DeployStart(repo = "github.com/example/hello", ref = "main"))
        // The app keeps the page's model and forgets it when the page is left.
        app.hub.kept("deploy/") { model }
        val waiting = CoroutineScope(Dispatchers.Unconfined).launch { model.begin() }
        withTimeout(5_000) { asked.await() }
        app.hub.forget("deploy/")
        withTimeout(5_000) { waiting.join() }
        assertTrue("the call was cancelled", cancelled)
        assertEquals(DeployModel.Phase.Planning, model.phase)
    }

    @Test
    fun aRefusedDeployStaysOnThePlanAndSaysWhy() = runBlocking {
        val app = app(client = { fake ->
            object : HubApi by fake {
                override suspend fun deploy(moduleId: String, request: DeployRequest): DeployerJob =
                    throw HubError.unreachable()
            }
        })
        val model = app.model(DeployStart(repo = "github.com/example/hello", ref = "main"))
        model.begin()
        model.deploy(model.plan)
        assertTrue(model.phase is DeployModel.Phase.Plan)
        assertNotNull(model.error)
        assertFalse(model.busy)
    }

    @Test
    fun anEndedUpdateForgetsTheReleaseCheckOfTheOldVersion() = runBlocking {
        val app = app()
        val store = app.store()
        val model = app.model(DeployStart(module = "school"), store)
        model.begin()
        assertEquals("v1.4.0", store.releases["school"]?.installed?.tag)
        model.deploy(model.plan)
        clock.advance(60)
        model.jobModel!!.run(app.hub)
        assertNull(store.releases["school"])
        store.loadRelease("school")
        assertEquals("v1.5.0", store.releases["school"]?.installed?.tag)
    }

    @Test
    fun theSourceCannotBeChangedWhileADeployIsOnItsWay() = runBlocking {
        val answer = CompletableDeferred<Unit>()
        val app = app(client = { fake ->
            object : HubApi by fake {
                override suspend fun deploy(moduleId: String, request: DeployRequest): DeployerJob {
                    answer.await()
                    return fake.deploy(moduleId, request)
                }
            }
        })
        val model = app.model(DeployStart(repo = "github.com/example/hello", ref = "main"))
        model.begin()
        val deploying = CoroutineScope(Dispatchers.Unconfined).launch { model.deploy(model.plan) }
        model.editSource()
        assertTrue("still on the plan", model.phase is DeployModel.Phase.Plan)
        answer.complete(Unit)
        withTimeout(5_000) { deploying.join() }
        assertEquals(DeployModel.Phase.Deploying, model.phase)
    }

    @Test
    fun aJobIsReadUntilItEndsAndTheEndIsToldOnce() = runBlocking {
        var reads = 0
        val app = app(client = { fake ->
            object : HubApi by fake {
                override suspend fun job(id: String): DeployerJob {
                    reads++
                    // The third read comes after the job's time.
                    if (reads == 3) clock.advance(60)
                    return fake.job(id)
                }
            }
        })
        var ends = 0
        val job = JobModel(app.fake.stop("school").id, interval = 1.milliseconds)
        job.onEnd = { ends++ }
        withTimeout(5_000) { job.run(app.hub) }
        assertEquals(3, reads)
        assertEquals(JobState.Succeeded, job.job?.state)
        job.run(app.hub)
        assertEquals("an ended job is not read again", 3, reads)
        assertEquals(1, ends)
    }

    @Test
    fun aReadThatFailsStopsTheJobUntilRetry() = runBlocking {
        var failing = true
        val app = app(client = { fake ->
            object : HubApi by fake {
                override suspend fun job(id: String): DeployerJob {
                    if (failing) throw HubError.unreachable()
                    return fake.job(id)
                }
            }
        })
        val job = JobModel(app.fake.stop("school"))
        withTimeout(5_000) { job.run(app.hub) }
        assertNotNull(job.error)
        val before = job.attempt
        failing = false
        clock.advance(60)
        job.retry()
        assertNull(job.error)
        assertEquals(before + 1, job.attempt)
        withTimeout(5_000) { job.run(app.hub) }
        assertEquals(JobState.Succeeded, job.job?.state)
    }

    @Test
    fun cancellingTheReadingEndsItQuietly() = runBlocking {
        val app = app()
        val job = JobModel(app.fake.stop("school").id, interval = 1.milliseconds)
        val reading = launch { job.run(app.hub) }
        kotlinx.coroutines.delay(20)
        withTimeout(5_000) { reading.cancelAndJoin() }
        assertNull(job.error)
    }
}
