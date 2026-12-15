package familyhub.app.model

import familyhub.fakehub.FakeHub
import familyhub.hubkit.client.HubError
import familyhub.hubkit.client.HubErrorCode
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.cancel
import kotlinx.coroutines.delay
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Assert.fail
import org.junit.Test
import kotlin.time.Duration.Companion.seconds

/**
 * The active hub and its connection: the cases of `ActiveHubConnectionTests` of
 * `fh:ios/FamilyHubTests/Connection/HubConnectionTests.swift` (family-hub v1.11.0) on `FakeHub`, and the foreground
 * (`ActiveHub.sceneBecameActive`, `AppModel.appStarted`).
 */
class ActiveHubConnectionTest {
    private val scope = CoroutineScope(Job() + Dispatchers.Unconfined)
    private val fake = FakeHub()
    private val env = FakeAppEnvironment(listOf(fake), language = { "en" })

    @After
    fun tearDown() = scope.cancel()

    private fun started(elapsed: () -> Long = { 0L }): Pair<AppModel, ActiveHub> = runBlocking {
        val model = AppModel(env, scope, elapsed)
        model.start().join()
        model to model.active!!
    }

    private fun eventually(condition: () -> Boolean): Boolean = runBlocking {
        repeat(200) {
            if (condition()) return@runBlocking true
            delay(10)
        }
        condition()
    }

    @Test
    fun aFailedCallRaisesTheBannerAndAnAnswerClearsIt() {
        val (_, hub) = started()
        assertNull(hub.connection.problem)
        fake.setConditions(FakeHub.Conditions(unreachable = true))

        try {
            runBlocking { hub.call { it.account() } }
            fail("the call must fail")
        } catch (_: HubError) {
        }

        assertEquals(HubConnection.Problem.HubUnreachable, hub.connection.problem)
        fake.setConditions(FakeHub.Conditions())
        val epoch = hub.refreshEpoch
        hub.connection.retryNow()
        assertTrue(eventually { hub.connection.problem == null })
        assertTrue("the screens read again", hub.refreshEpoch > epoch)
    }

    @Test
    fun noNetworkRaisesTheDeviceBanner() {
        val (_, hub) = started()
        fake.setConditions(FakeHub.Conditions(offline = true))

        try {
            runBlocking { hub.call { it.account() } }
            fail("the call must fail")
        } catch (e: HubError) {
            assertEquals(HubErrorCode.Offline, e.code)
        }

        assertEquals(HubConnection.Problem.DeviceOffline, hub.connection.problem)
    }

    @Test
    fun comingBackToTheForegroundReadsEverythingAgain() {
        val (_, hub) = started()
        val epoch = hub.refreshEpoch

        runBlocking { hub.sceneBecameActive() }

        assertEquals(epoch + 1, hub.refreshEpoch)
    }

    @Test
    fun aLongTimeAwayReadsDiscoveryAgain() {
        val (_, hub) = started()
        fake.setConditions(FakeHub.Conditions(discovery = FakeHub.DiscoveryMode.Missing))

        runBlocking { hub.sceneBecameActive(awayFor = 60.seconds) }
        assertEquals("a short time away does not ask", HubState.Ready, hub.state)

        runBlocking { hub.sceneBecameActive(awayFor = ActiveHub.REVALIDATE_AFTER) }
        // Hub too old; on iOS `blocked(.hubTooOld)`.
        assertEquals(HubState.Problem(HubProblem.Blocked), hub.state)
    }

    @Test
    fun aQuietRetryKeepsTheOfflineScreenUntilThereIsAnAnswer() {
        fake.setConditions(FakeHub.Conditions(unreachable = true))
        val (_, hub) = started()
        assertEquals(HubState.Problem(HubProblem.Unreachable), hub.state)

        runBlocking { hub.connect(quiet = true) }
        assertEquals("a quiet retry must not flash the spinner", HubState.Problem(HubProblem.Unreachable), hub.state)

        fake.setConditions(FakeHub.Conditions())
        runBlocking { hub.connect(quiet = true) }
        assertEquals(HubState.Ready, hub.state)
    }

    @Test
    fun callsBeforeTheTabsShowLeaveTheBannerAlone() {
        fake.setConditions(FakeHub.Conditions(unreachable = true))
        val (_, hub) = started()

        assertEquals(HubState.Problem(HubProblem.Unreachable), hub.state)
        assertNull("the full screen says it", hub.connection.problem)
    }

    // What the port adds to the iOS cases.

    @Test
    fun aFailedReadOfTheShellRaisesTheBannerToo() {
        val (_, hub) = started()
        fake.setConditions(FakeHub.Conditions(unreachable = true))

        runBlocking { hub.refresh() }

        assertEquals(HubConnection.Problem.HubUnreachable, hub.connection.problem)
        assertEquals("the tabs keep what they show", HubState.Ready, hub.state)
    }

    @Test
    fun anAnswerToTheShellReadEndsTheProblem() {
        val (_, hub) = started()
        hub.connection.failed(HubError.unreachable())

        runBlocking { hub.refresh() }

        assertNull(hub.connection.problem)
    }

    @Test
    fun aRecoveryReadsTheShellAgain() {
        val (_, hub) = started()
        fake.setConditions(FakeHub.Conditions(unreachable = true))
        runBlocking { hub.refresh() }
        fake.setConditions(FakeHub.Conditions())
        val epoch = hub.refreshEpoch

        hub.connection.retryNow()

        assertTrue(eventually { hub.connection.problem == null })
        assertTrue(hub.refreshEpoch > epoch)
    }

    @Test
    fun theFirstStartOfTheAppReadsNothingAndAReturnDoes() {
        var now = 0L
        val (model, hub) = started { now }
        val epoch = hub.refreshEpoch

        assertNull("no stop came before", model.appStarted())
        assertEquals(epoch, hub.refreshEpoch)

        model.appStopped()
        now = 10_000
        assertNotNull(model.appStarted())
        assertEquals(epoch + 1, hub.refreshEpoch)
    }

    @Test
    fun aReturnAfterFiveMinutesReadsDiscoveryAgain() {
        var now = 0L
        val (model, hub) = started { now }
        fake.setConditions(FakeHub.Conditions(discovery = FakeHub.DiscoveryMode.Missing))

        model.appStopped()
        now = 299_000
        model.appStarted()
        assertEquals(HubState.Ready, hub.state)

        model.appStopped()
        now += 300_000
        model.appStarted()
        assertEquals(HubState.Problem(HubProblem.Blocked), hub.state)
    }

    @Test
    fun aReturnWhileTheHubIsDownRetriesAtOnce() {
        val (model, hub) = started()
        fake.setConditions(FakeHub.Conditions(unreachable = true))
        runBlocking { hub.refresh() }
        assertEquals(HubConnection.Problem.HubUnreachable, hub.connection.problem)
        fake.setConditions(FakeHub.Conditions())

        model.appStopped()
        model.appStarted()

        assertTrue(eventually { hub.connection.problem == null })
    }

    @Test
    fun aShellReadThatFindsNoNetworkIsTheDevicesBanner() {
        val (_, hub) = started()
        fake.setConditions(FakeHub.Conditions(offline = true))

        runBlocking { hub.refresh() }

        assertEquals(HubConnection.Problem.DeviceOffline, hub.connection.problem)
    }
}
