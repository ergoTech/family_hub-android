package familyhub.app.model

import android.os.Looper
import familyhub.fakehub.FakeHub
import familyhub.fakehub.Scenario
import familyhub.hubkit.client.HubApi
import familyhub.hubkit.client.HubError
import familyhub.hubkit.client.HubErrorCode
import familyhub.hubkit.models.NotifyModule
import familyhub.hubkit.models.NotifySettings
import familyhub.hubkit.push.NotifyKind
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.MainScope
import kotlinx.coroutines.cancel
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows.shadowOf

/**
 * «Notifications and calls»: the services' switches on a `FakeHub`. The cases of `NotifySettingsModelTests`
 * (`fh:ios/FamilyHubTests/Push/NotifySettingsModelTests.swift`, family-hub v1.23.0) that have no device in them
 * (`theServicesAndTheDevicesLoad`, `aSwitchIsKeptOnTheHub`, `aRefusedSwitchFlipsBack`, `aHubThatSendsNoPushesSaysSo`),
 * the devices' cases are in [NotifyDevicesTest];
 * and the cases of the optimistic switch that Android needs: a refusal while the tap is on its way, a newer tap, a
 * read that lands meanwhile.
 */
@RunWith(RobolectricTestRunner::class)
class NotifySettingsModelTest {
    private val scope = MainScope()

    @After
    fun tearDown() = scope.cancel()

    private fun idle() = shadowOf(Looper.getMainLooper()).idle()

    /** A client whose switch writes wait for [gate]: it holds a write on its way, then lets it pass or fail. */
    private class GatedApi(private val fake: FakeHub, private val gate: () -> CompletableDeferred<Throwable?>?) : HubApi by fake {
        /** The writes that reached the hub's client, in order: module, kind, value. */
        val writes = mutableListOf<Triple<String, NotifyKind, Boolean>>()

        /** What the next reads answer instead of the hub's settings, until it is null again. */
        var readError: Throwable? = null

        /** The next read answers what the hub had when it began, but only once this is completed: a read that lands late. */
        var readGate: CompletableDeferred<Unit>? = null

        override suspend fun notifySettings(): NotifySettings {
            readError?.let { throw it }
            val answer = fake.notifySettings()
            readGate?.also { readGate = null }?.await()
            return answer
        }

        override suspend fun setNotify(moduleId: String, kind: NotifyKind, on: Boolean) {
            writes += Triple(moduleId, kind, on)
            gate()?.await()?.let { throw it }
            fake.setNotify(moduleId, kind, on)
        }
    }

    private class Rig(val fake: FakeHub, val hub: ActiveHub, val api: GatedApi, val gates: ArrayDeque<CompletableDeferred<Throwable?>>)

    private fun rig(conditions: FakeHub.Conditions = FakeHub.Conditions()): Rig {
        val fake = FakeHub(Scenario.Default, conditions, stepUpFresh = true)
        // Each write takes the next gate; with none left it passes.
        val gates = ArrayDeque<CompletableDeferred<Throwable?>>()
        val api = GatedApi(fake) { gates.removeFirstOrNull() }
        val model = AppModel(FakeAppEnvironment(listOf(fake), language = { "en" }, client = { api }), scope)
        model.start()
        idle()
        val hub = model.active!!
        assertEquals(HubState.Ready, hub.state)
        return Rig(fake, hub, api, gates)
    }

    private fun NotifySettingsModel.module(id: String): NotifyModule = settings!!.modules.first { it.id == id }

    private val refused = HubError(HubErrorCode.Invalid, 400, "no")

    @Test
    fun theServicesLoadWithTheirKindsAndSwitches() = runBlocking {
        val page = NotifySettingsModel(rig().hub)
        assertNull("nothing is read yet", page.settings)
        page.load()
        val settings = page.settings!!
        assertTrue(settings.push)
        assertEquals(listOf(NotifyKind.ALERT, NotifyKind.CALL), page.module("school").kinds)
        // The seed turned the album's alerts off.
        assertFalse(page.module("photos").alert)
        assertTrue(page.hubSends)
        assertNull(page.loadError)
    }

    @Test
    fun aSwitchIsKeptOnTheHub() = runBlocking {
        val r = rig()
        val page = NotifySettingsModel(r.hub)
        page.load()
        page.set(page.module("school"), NotifyKind.CALL, on = false)
        assertFalse(page.module("school").call)
        val fresh = r.fake.notifySettings().modules.first { it.id == "school" }
        assertFalse(fresh.call)
        assertTrue("the other kind is not touched", fresh.alert)
        assertNull(page.error)
    }

    @Test
    fun aSwitchFlipsAtOnceAndFlipsBackWhenTheHubRefuses() = runBlocking {
        val r = rig()
        val gate = CompletableDeferred<Throwable?>().also { r.gates += it }
        val page = NotifySettingsModel(r.hub)
        page.load()
        val job = launch { page.set(page.module("school"), NotifyKind.ALERT, on = false) }
        while (r.api.writes.isEmpty()) kotlinx.coroutines.yield()
        assertFalse("flipped before the hub answered", page.module("school").alert)
        assertNull(page.error)

        gate.complete(refused)
        job.join()
        assertTrue("flipped back", page.module("school").alert)
        assertEquals(HubErrorCode.Invalid, (page.error as HubError).code)
        assertTrue("the hub kept the switch it had", r.fake.notifySettings().modules.first { it.id == "school" }.alert)
        page.dismissError()
        assertNull(page.error)
    }

    @Test
    fun aRefusedWriteOfOneKindLeavesTheOtherKindOnItsWay() = runBlocking {
        val r = rig()
        val alertGate = CompletableDeferred<Throwable?>().also { r.gates += it }
        val callGate = CompletableDeferred<Throwable?>().also { r.gates += it }
        val page = NotifySettingsModel(r.hub)
        page.load()
        val alert = launch { page.set(page.module("school"), NotifyKind.ALERT, on = false) }
        while (r.api.writes.size < 1) kotlinx.coroutines.yield()
        val call = launch { page.set(page.module("school"), NotifyKind.CALL, on = false) }
        while (r.api.writes.size < 2) kotlinx.coroutines.yield()
        // The page is read again after a refusal: this hub does not answer, so only the rollback decides.
        r.api.readError = HubError.unreachable()
        callGate.complete(HubError(HubErrorCode.Unreachable, 502, "down"))
        call.join()
        assertTrue("the refused kind went back", page.module("school").call)
        assertFalse("the other kind, still on its way, is not touched", page.module("school").alert)
        alertGate.complete(null)
        alert.join()
        assertFalse(page.module("school").alert)
        val hub = r.fake.notifySettings().modules.first { it.id == "school" }
        assertFalse(hub.alert)
        assertTrue(hub.call)
    }

    @Test
    fun anOlderRefusalOfOneKindDoesNotTouchANewerTapOfAnother() = runBlocking {
        val r = rig()
        val alertGate = CompletableDeferred<Throwable?>().also { r.gates += it }
        val page = NotifySettingsModel(r.hub)
        page.load()
        val alert = launch { page.set(page.module("school"), NotifyKind.ALERT, on = false) }
        while (r.api.writes.size < 1) kotlinx.coroutines.yield()
        page.set(page.module("school"), NotifyKind.CALL, on = false)
        r.api.readError = HubError.unreachable()
        alertGate.complete(refused)
        alert.join()
        assertTrue("the refused alert went back", page.module("school").alert)
        assertFalse("the call switch, accepted, stays off", page.module("school").call)
    }

    @Test
    fun aNewerTapIsNotUndoneByTheOlderOnesRefusal() = runBlocking {
        val r = rig()
        val first = CompletableDeferred<Throwable?>().also { r.gates += it }
        val second = CompletableDeferred<Throwable?>().also { r.gates += it }
        val page = NotifySettingsModel(r.hub)
        page.load()
        val school = page.module("school")
        val a = launch { page.set(school, NotifyKind.ALERT, on = false) }
        while (r.api.writes.size < 1) kotlinx.coroutines.yield()
        val b = launch { page.set(page.module("school"), NotifyKind.ALERT, on = true) }
        while (r.api.writes.size < 2) kotlinx.coroutines.yield()
        // The first tap is refused after the second was made: the page shows the second.
        first.complete(refused)
        a.join()
        assertTrue(page.module("school").alert)
        second.complete(null)
        b.join()
        assertTrue(page.module("school").alert)
        assertTrue(r.fake.notifySettings().modules.first { it.id == "school" }.alert)
    }

    @Test
    fun twoRefusedTapsOfOneSwitchEndOnWhatTheHubHas() = runBlocking {
        val r = rig()
        val first = CompletableDeferred<Throwable?>().also { r.gates += it }
        val second = CompletableDeferred<Throwable?>().also { r.gates += it }
        val page = NotifySettingsModel(r.hub)
        page.load()
        val a = launch { page.set(page.module("school"), NotifyKind.ALERT, on = false) }
        while (r.api.writes.size < 1) kotlinx.coroutines.yield()
        val b = launch { page.set(page.module("school"), NotifyKind.ALERT, on = true) }
        while (r.api.writes.size < 2) kotlinx.coroutines.yield()
        // Off, then on again, and the hub takes neither, the older one failing first; it does not answer a read either.
        r.api.readError = HubError.unreachable()
        first.complete(HubError(HubErrorCode.Unreachable, 502, "down"))
        a.join()
        second.complete(HubError(HubErrorCode.Unreachable, 502, "down"))
        b.join()
        r.api.readError = null
        assertTrue("the hub still has it on", r.fake.notifySettings().modules.first { it.id == "school" }.alert)
        assertTrue("and so does the page", page.module("school").alert)
    }

    @Test
    fun anOlderRefusalBetweenTwoAcceptedTapsLeavesTheLastOne() = runBlocking {
        val r = rig()
        val first = CompletableDeferred<Throwable?>().also { r.gates += it }
        val page = NotifySettingsModel(r.hub)
        page.load()
        val a = launch { page.set(page.module("school"), NotifyKind.ALERT, on = false) }
        while (r.api.writes.size < 1) kotlinx.coroutines.yield()
        page.set(page.module("school"), NotifyKind.ALERT, on = true)
        page.set(page.module("school"), NotifyKind.ALERT, on = false)
        r.api.readError = HubError.unreachable()
        first.complete(refused)
        a.join()
        assertFalse(page.module("school").alert)
        r.api.readError = null
        assertFalse(r.fake.notifySettings().modules.first { it.id == "school" }.alert)
    }

    @Test
    fun aReadThatBeganBeforeATapAndLandsAfterItDoesNotShowTheOldSwitch() = runBlocking {
        val r = rig()
        val page = NotifySettingsModel(r.hub)
        page.load()
        val late = CompletableDeferred<Unit>().also { r.api.readGate = it }
        val read = launch { page.load() }
        // The read has the hub's answer from before the tap and waits.
        while (r.api.readGate != null) kotlinx.coroutines.yield()
        page.set(page.module("school"), NotifyKind.ALERT, on = false)
        late.complete(Unit)
        read.join()
        assertFalse("the page shows the tap, not the older answer", page.module("school").alert)
        assertFalse(r.fake.notifySettings().modules.first { it.id == "school" }.alert)
    }

    @Test
    fun aReadThatBeganWhileATapWasOnItsWayAndLandsAfterItEndedDoesNotShowTheOldSwitch() = runBlocking {
        val r = rig()
        val gate = CompletableDeferred<Throwable?>().also { r.gates += it }
        val page = NotifySettingsModel(r.hub)
        page.load()
        val tap = launch { page.set(page.module("school"), NotifyKind.ALERT, on = false) }
        while (r.api.writes.isEmpty()) kotlinx.coroutines.yield()
        // The read has the hub's answer from before the write was accepted, and waits.
        val late = CompletableDeferred<Unit>().also { r.api.readGate = it }
        val read = launch { page.load() }
        while (r.api.readGate != null) kotlinx.coroutines.yield()
        gate.complete(null)
        tap.join()
        late.complete(Unit)
        read.join()
        assertFalse("the page shows the accepted tap, not the older answer", page.module("school").alert)
        assertFalse(r.fake.notifySettings().modules.first { it.id == "school" }.alert)
    }

    @Test
    fun aReadThatLandsWhileATapIsOnItsWayDoesNotShowTheOldSwitch() = runBlocking {
        val r = rig()
        val gate = CompletableDeferred<Throwable?>().also { r.gates += it }
        val page = NotifySettingsModel(r.hub)
        page.load()
        val job = launch { page.set(page.module("school"), NotifyKind.ALERT, on = false) }
        while (r.api.writes.isEmpty()) kotlinx.coroutines.yield()
        page.load()
        assertFalse("the person's tap stays on the page", page.module("school").alert)
        gate.complete(null)
        job.join()
        page.load()
        assertFalse(page.module("school").alert)
    }

    @Test
    fun aHubThatSendsNoPushesSaysSo() = runBlocking {
        val page = NotifySettingsModel(rig(FakeHub.Conditions(pushOff = true)).hub)
        // Before the first read the hub's own word (discovery) is what there is.
        assertFalse(page.hubSends)
        page.load()
        assertFalse(page.settings!!.push)
        assertFalse(page.hubSends)
    }

    @Test
    fun aFailedFirstReadIsAnErrorAndARetryClearsIt() = runBlocking {
        val r = rig()
        val page = NotifySettingsModel(r.hub)
        r.fake.update { it.copy(unreachable = true) }
        page.load()
        assertNotNull(page.loadError)
        assertNull(page.settings)
        r.fake.update { it.copy(unreachable = false) }
        page.load()
        assertNull(page.loadError)
        assertNotNull(page.settings)
    }

    @Test
    fun aFailedReadAgainKeepsThePageAndSaysItOnce() = runBlocking {
        val r = rig()
        val page = NotifySettingsModel(r.hub)
        page.load()
        r.api.readError = HubError(HubErrorCode.Internal, 500, "broken")
        page.load()
        assertNotNull("the page stays", page.settings)
        assertNull(page.loadError)
        assertEquals(HubErrorCode.Internal, (page.error as HubError).code)
        page.dismissError()
        page.load()
        assertNull("said once, until a read succeeds", page.error)
        r.api.readError = null
        page.load()
        r.api.readError = HubError(HubErrorCode.Internal, 500, "broken")
        page.load()
        assertNotNull("said again after a read succeeded", page.error)
    }

    @Test
    fun aConnectivityProblemOfAReadAgainIsLeftToTheBanner() = runBlocking {
        val r = rig()
        val page = NotifySettingsModel(r.hub)
        page.load()
        r.api.readError = HubError.offline()
        page.load()
        assertNotNull(page.settings)
        assertNull(page.error)
    }

    @Test
    fun aKindTheModuleDoesNotDeclareIsNeverSent() = runBlocking {
        val r = rig()
        val page = NotifySettingsModel(r.hub)
        page.load()
        page.set(page.module("photos"), NotifyKind.CALL, on = false)
        assertTrue(r.api.writes.isEmpty())
        assertNull(page.error)
    }
}
