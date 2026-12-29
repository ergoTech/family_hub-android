package familyhub.app.model

import familyhub.app.R
import familyhub.fakehub.FakeHub
import familyhub.fakehub.Scenario
import familyhub.hubkit.auth.PasskeyError
import familyhub.hubkit.client.HubApi
import familyhub.hubkit.client.HubError
import familyhub.hubkit.client.HubErrorCode
import familyhub.hubkit.models.AdminWorkers
import familyhub.hubkit.models.WorkerState
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * The state of the sessions admin (`WorkersModel` of `fh:ios/FamilyHub/UI/Admin/AdminWorkers.swift`, family-hub
 * v1.23.0). The iPhone app has no tests of it: these are Android's own.
 */
class WorkersModelTest {
    private val apps = mutableListOf<FamilyApp>()
    private val flashes = mutableListOf<Int>()

    /** What the next read, stop or limit ends in instead of the hub's answer. */
    private var refusal: HubError? = null

    /** A stop waits here before the hub sees it. */
    private var gate: CompletableDeferred<Unit>? = null

    /** A read waits here after the hub answered it. */
    private var slowRead: CompletableDeferred<Unit>? = null

    @After
    fun tearDown() = apps.forEach { it.close() }

    private fun app(running: Boolean = true, fresh: Boolean = true): FamilyApp = FamilyApp.make(
        stepUpFresh = fresh,
        client = { fake ->
            object : HubApi by fake {
                override suspend fun adminWorkers(moduleId: String): AdminWorkers {
                    refusal?.let { throw it }
                    val answer = fake.adminWorkers(moduleId)
                    slowRead?.let {
                        slowRead = null
                        it.await()
                    }
                    return answer
                }

                override suspend fun stopWorker(moduleId: String, id: String) {
                    gate?.await()
                    refusal?.let { throw it }
                    fake.stopWorker(moduleId, id)
                }

                override suspend fun setWorkerLimit(moduleId: String, limit: Int): AdminWorkers {
                    refusal?.let { throw it }
                    return fake.setWorkerLimit(moduleId, limit)
                }
            }
        },
    ).also {
        it.fake.offerWorkers(running)
        apps += it
    }

    private fun modelOf(app: FamilyApp, module: String = "school") = WorkersModel(module, app.hub) { flashes += it }

    private fun states(model: WorkersModel) = model.workers?.workers?.map { it.state }

    @Test
    fun anEmptyListKeepsTheLimit() = runBlocking {
        val model = modelOf(app(running = false))
        model.load()
        assertEquals(3, model.workers?.limit)
        assertTrue(model.workers!!.workers.isEmpty())
    }

    @Test
    fun aHubWithoutTheRouteHasNothingToShowAndNoError() = runBlocking {
        val app = app()
        val model = modelOf(app, "photos")
        model.load()
        assertNull(model.workers)
        assertNull(model.error)

        // A section that was up goes away with the route.
        val school = modelOf(app)
        school.load()
        refusal = HubError(HubErrorCode.NotFound, 404, "no such route")
        school.load()
        assertNull(school.workers)
    }

    @Test
    fun aFailedReadKeepsWhatIsOnScreen() = runBlocking {
        val model = modelOf(app())
        model.load()
        refusal = HubError(HubErrorCode.Internal, 500, "broken")
        model.load()
        assertEquals(3, model.workers?.workers?.size)
        assertNull(model.error)
    }

    @Test
    fun aStopStepsUpAndTheListMovesOnlyWhenTheHubAnswered() = runBlocking {
        val app = app(fresh = false)
        val model = modelOf(app)
        model.load()
        val alice = model.workers!!.workers[0]
        model.ask(alice.id)
        assertEquals(alice, model.asked)

        val held = CompletableDeferred<Unit>().also { gate = it }
        val stop = launch(Dispatchers.Unconfined, CoroutineStart.UNDISPATCHED) { model.stop(alice) }
        assertNull(model.asked)
        assertEquals(alice.id, model.stopping)
        assertEquals(WorkerState.Running, states(model)?.first())
        // Nothing else is asked or changed meanwhile.
        model.ask(model.workers!!.workers[1].id)
        model.openLimit()
        assertNull(model.asking)
        assertNull(model.picked)

        held.complete(Unit)
        stop.join()
        assertTrue(app.reasons.single().contains("#${R.string.stepup_action_session_stop}[Alice]"))
        assertEquals(listOf(alice.id), app.fake.stoppedWorkers())
        assertEquals(WorkerState.Stopping, states(model)?.first())
        assertEquals(listOf(R.string.session_stop_toast), flashes)
        assertNull(model.stopping)
    }

    @Test
    fun aCancelledStepUpStopsNothingAndSaysNothing() = runBlocking {
        val app = app(fresh = false)
        val model = modelOf(app)
        model.load()
        app.env.verifier.failure = PasskeyError.CANCELLED
        model.stop(model.workers!!.workers[0])
        model.openLimit()
        model.pick(2)
        model.saveLimit()
        assertTrue(app.fake.stoppedWorkers().isEmpty())
        assertEquals(3, model.workers?.limit)
        assertEquals("the sheet stays", 2, model.picked)
        assertNull(model.error)
        assertTrue(flashes.isEmpty())
        assertNull(model.stopping)
    }

    @Test
    fun aSessionThatLeftWhileAskedClosesTheQuestion() = runBlocking {
        val app = app()
        val model = modelOf(app)
        model.load()
        model.ask(model.workers!!.workers[0].id)
        app.fake.dropWorker(model.workers!!.workers[0].id)
        model.load()
        assertNull(model.asked)
    }

    @Test
    fun aStopOfASessionThatIsGoneSaysSoAndReadsTheListAgain() = runBlocking {
        val app = app()
        val model = modelOf(app)
        model.load()
        val alice = model.workers!!.workers[0]
        app.fake.dropWorker(alice.id)
        model.stop(alice)
        assertEquals(HubErrorCode.NotFound, (model.error as HubError).code)
        assertEquals(listOf("Carlos", "Dana"), model.workers?.workers?.map { it.person })
        assertTrue(flashes.isEmpty())
    }

    @Test
    fun aRefusedStopShowsWhyAndLeavesTheSessionRunning() = runBlocking {
        val model = modelOf(app())
        model.load()
        refusal = HubError(HubErrorCode.Forbidden, 403, "no")
        model.stop(model.workers!!.workers[0])
        assertNotNull(model.error)
        assertEquals(WorkerState.Running, states(model)?.first())
        assertNull(model.stopping)
    }

    @Test
    fun aLimitBelowTheRunningSessionsIsSavedAndTheyRunOn() = runBlocking {
        val app = app(fresh = false)
        val model = modelOf(app)
        model.load()
        model.openLimit()
        assertEquals(3, model.picked)
        model.saveLimit()
        assertEquals("the same number is not saved", 3, model.picked)
        assertTrue(app.reasons.isEmpty())

        model.pick(1)
        model.saveLimit()
        assertNull(model.picked)
        assertEquals(1, model.workers?.limit)
        assertEquals(2, model.workers?.runningCount)
        assertTrue(app.reasons.single().contains("#${R.string.stepup_action_session_limit}[]"))
    }

    @Test
    fun aRefusedLimitKeepsTheSheetAndTheOldNumber() = runBlocking {
        val model = modelOf(app())
        model.load()
        model.openLimit()
        model.pick(4)
        refusal = HubError(HubErrorCode.Invalid, 400, "the limit must be 1 to 2")
        model.saveLimit()
        assertEquals(4, model.picked)
        assertEquals(3, model.workers?.limit)
        assertNotNull(model.error)
    }

    @Test
    fun aReadThatStartedBeforeAWriteDoesNotUndoIt() = runBlocking {
        val model = modelOf(app())
        model.load()
        val held = CompletableDeferred<Unit>().also { slowRead = it }
        val read = launch(Dispatchers.Unconfined, CoroutineStart.UNDISPATCHED) { model.load() }
        model.openLimit()
        model.pick(1)
        model.saveLimit()
        held.complete(Unit)
        read.join()
        assertEquals(1, model.workers?.limit)
    }
}
