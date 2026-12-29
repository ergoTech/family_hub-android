package familyhub.app.model

import familyhub.fakehub.FakeHub
import familyhub.fakehub.Scenario
import familyhub.hubkit.auth.PasskeyError
import familyhub.hubkit.client.HubApi
import familyhub.hubkit.client.HubError
import familyhub.hubkit.client.HubErrorCode
import familyhub.hubkit.models.Account
import familyhub.hubkit.models.AccountConnection
import familyhub.hubkit.models.BundleCard
import familyhub.hubkit.models.isBundle
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.cancelAndJoin
import kotlinx.coroutines.joinAll
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.yield
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * The "all in one" card on the Services model: what it reads, when the list shows it, how a switch writes, the services
 * that would come twice, the connections to it. The cases of `BundleModelTests`
 * (`fh:ios/FamilyHubTests/Services/BundleModelTests.swift`, family-hub v1.17.1), and a card that changed elsewhere.
 */
class BundleModelTest {
    private var app: FamilyApp? = null

    @After
    fun tearDown() {
        app?.close()
    }

    /** The fake hub, whose bundle's reads and writes a test may hold or fail. */
    private class Gated(private val hub: FakeHub) : HubApi by hub {
        var holdRead: CompletableDeferred<Unit>? = null
        var holdConnections: CompletableDeferred<Unit>? = null
        var holdWrite: CompletableDeferred<Unit>? = null
        var failRead: HubError? = null
        var failConnections: HubError? = null
        var failWrite: HubError? = null
        var reads = 0
        var connectionReads = 0
        var writes = 0

        /** Other names of services: id to name. */
        var names: Map<String, String> = emptyMap()

        /** The connections as the hub lists them, changed. */
        var connected: (AccountConnection) -> AccountConnection = { it }

        override suspend fun account(): Account =
            hub.account().let { a -> a.copy(modules = a.modules.map { m -> names[m.id]?.let { m.copy(name = it) } ?: m }) }

        override suspend fun connections(): List<AccountConnection> {
            connectionReads++
            failConnections?.let { throw it }
            holdConnections?.await()
            return hub.connections().map(connected)
        }

        override suspend fun bundle(): BundleCard {
            reads++
            failRead?.let { throw it }
            val answer = hub.bundle()
            holdRead?.await()
            return answer
        }

        override suspend fun setBundle(modules: List<String>): BundleCard {
            writes++
            holdWrite?.await()
            failWrite?.let { throw it }
            return hub.setBundle(modules)
        }
    }

    private class Rig(val model: ServicesModel, val app: FamilyApp, val api: Gated) {
        val fake: FakeHub get() = app.fake
        fun ticked(id: String): Boolean? = model.bundle?.modules?.firstOrNull { it.id == id }?.selected
    }

    private fun ready(
        scenario: Scenario = Scenario.Default,
        conditions: FakeHub.Conditions = FakeHub.Conditions(),
        before: (Gated) -> Unit = {},
    ): Rig = runBlocking {
        var api: Gated? = null
        val made = FamilyApp.make(scenario, stepUpFresh = true, conditions = conditions, client = { Gated(it).also { g -> api = g } })
        app = made
        before(api!!)
        val model = ServicesModel(made.hub, quoting = { text, _ -> "“$text”" })
        model.load()
        Rig(model, made, api!!)
    }

    @Test
    fun theCardIsReadWithTheServicesAndShowsFromTwoOfThem() {
        val rig = ready()
        val bundle = rig.model.bundle!!
        assertTrue(bundle.mcpUrl.endsWith("/mcp/all"))
        assertTrue(rig.model.showsBundle)
        assertEquals("in the order of the list", rig.model.cards.map { it.id }, rig.model.bundleModules.map { it.id })
        val card = rig.model.bundleServiceCard!!
        assertTrue(card.isBundle)
        assertEquals("Family Hub" to bundle.mcpUrl, card.name("en") to card.mcpUrl)
        assertTrue("no service is the bundle", rig.model.cards.none { it.isBundle })
    }

    /** The hub sorts its card by id, the list its services by name. */
    @Test
    fun theServicesStandInTheOrderOfTheList() {
        val rig = ready { it.names = mapOf("school" to "Arithmetic") }
        assertEquals(listOf("photos", "school"), rig.model.bundle!!.modules.map { it.id })
        assertEquals(listOf("school", "photos"), rig.model.cards.map { it.id })
        assertEquals(listOf("school", "photos"), rig.model.bundleModules.map { it.id })
    }

    /** The person opened a service before the slow answers came: the screen's reads ended with it. */
    @Test
    fun aReadThatTheScreenCutShortIsMadeOnTheNextVisit() = runBlocking {
        val gate = CompletableDeferred<Unit>()
        val made = FamilyApp.make(
            stepUpFresh = true,
            client = {
                Gated(it).also { g ->
                    g.holdRead = gate
                    g.holdConnections = gate
                }
            },
        )
        app = made
        val model = ServicesModel(made.hub)
        val visit = launch(start = CoroutineStart.UNDISPATCHED) { model.load() }
        while (model.account == null) yield()
        assertNull(model.bundle)
        assertNull(model.connections)
        visit.cancelAndJoin()

        gate.complete(Unit)
        model.load()

        assertNotNull("the services are fresh, the card is still read", model.bundle)
        assertNotNull(model.connections)
    }

    /** An answer that never gets through is not asked for again by every recovery of the connection. */
    @Test
    fun aReadThatFailedIsNotRepeatedWhileTheServicesAreFresh() = runBlocking {
        val rig = ready {
            it.failRead = HubError(HubErrorCode.Internal, 500, "no")
            it.failConnections = it.failRead
        }
        repeat(2) { rig.model.load() }
        assertEquals("the bundle", 1, rig.api.reads)
        assertEquals("the connections", 1, rig.api.connectionReads)
    }

    /** The hub was updated while the app ran: its discovery is another one, so its bundle is asked about again. */
    @Test
    fun anUpdatedHubIsAskedAgain() = runBlocking {
        val rig = ready(conditions = FakeHub.Conditions(bundle = false))
        assertTrue(rig.model.hasNoBundle)
        rig.fake.setConditions(FakeHub.Conditions(recoveryOff = true))
        rig.app.hub.sceneBecameActive(awayFor = ActiveHub.REVALIDATE_AFTER)
        assertFalse(rig.model.hasNoBundle)
        rig.model.load(force = true)
        assertTrue(rig.model.showsBundle)
    }

    @Test
    fun anOlderHubShowsNoCardAndIsNotAskedAgain() = runBlocking {
        val rig = ready(conditions = FakeHub.Conditions(bundle = false))
        assertNull(rig.model.bundle)
        assertFalse(rig.model.showsBundle)
        assertTrue(rig.model.hasNoBundle)
        rig.model.load(force = true)
        rig.model.load(force = true)
        assertEquals(1, rig.api.reads)
        assertNull("it is not an error", rig.model.error)
        assertNull(rig.model.bundleError)
    }

    @Test
    fun aCardWithOneServiceIsNotShown() = runBlocking {
        val rig = ready()
        rig.fake.setModuleEnabled("photos", enabled = false)
        rig.model.load(force = true)
        assertEquals(1, rig.model.bundle?.modules?.size)
        assertFalse(rig.model.showsBundle)
    }

    @Test
    fun aFailedFirstReadIsKeptForThePageAndGoesWithTheNextOne() = runBlocking {
        val rig = ready { it.failRead = HubError(HubErrorCode.Internal, 500, "no") }
        assertEquals(HubErrorCode.Internal, (rig.model.bundleError as? HubError)?.code)
        assertNull("an extra: no alert", rig.model.error)
        rig.api.failRead = null
        rig.model.load(force = true)
        assertNull(rig.model.bundleError)
        assertTrue(rig.model.showsBundle)
        // Later it only leaves what is drawn.
        rig.api.failRead = HubError(HubErrorCode.Internal, 500, "no")
        rig.model.load(force = true)
        assertTrue(rig.model.showsBundle)
        assertNull(rig.model.bundleError)
        assertNull(rig.model.error)
    }

    @Test
    fun takingAServiceOutWritesAtOnceAndAsksNothing() = runBlocking {
        val rig = ready()
        rig.fake.expireStepUp()
        rig.model.setBundle("photos", false)
        assertEquals(false, rig.ticked("photos"))
        assertEquals(listOf("school"), rig.fake.bundle().selectedIds)
        assertTrue(rig.app.reasons.isEmpty())
        assertNull(rig.model.error)
        assertTrue(rig.model.bundlePending.isEmpty())
    }

    @Test
    fun addingAServiceAsksForTheStepUpWithItsNameThenWrites() = runBlocking {
        val rig = ready()
        rig.model.setBundle("photos", false)
        rig.fake.expireStepUp()
        rig.model.setBundle("photos", true)
        assertEquals(true, rig.ticked("photos"))
        assertEquals(listOf("photos", "school"), rig.fake.bundle().selectedIds)
        assertTrue(rig.app.reasons.single().contains("“${rig.model.card("photos")!!.name("en")}”"))
    }

    @Test
    fun aCancelledStepUpChangesNothingAndSaysNothing() = runBlocking {
        val rig = ready()
        rig.model.setBundle("photos", false)
        rig.fake.expireStepUp()
        rig.app.env.verifier.failure = PasskeyError.CANCELLED
        rig.model.setBundle("photos", true)
        assertEquals(false, rig.ticked("photos"))
        assertEquals(listOf("school"), rig.fake.bundle().selectedIds)
        assertNull(rig.model.error)
        assertTrue(rig.model.bundlePending.isEmpty())
    }

    @Test
    fun theRowWaitsForTheHubAndKeepsItsOldValueMeanwhile() = runBlocking {
        val rig = ready()
        val gate = CompletableDeferred<Unit>().also { rig.api.holdWrite = it }
        val write = launch(start = CoroutineStart.UNDISPATCHED) { rig.model.setBundle("photos", false) }
        assertEquals(listOf("photos"), rig.model.bundlePending)
        assertEquals("not changed before the hub answers", true, rig.ticked("photos"))
        gate.complete(Unit)
        write.join()
        assertTrue(rig.model.bundlePending.isEmpty())
        assertEquals(false, rig.ticked("photos"))
    }

    @Test
    fun twoQuickSwitchesWriteOneAfterTheOtherAndKeepBoth() = runBlocking {
        val rig = ready()
        val gate = CompletableDeferred<Unit>().also { rig.api.holdWrite = it }
        val writes = listOf("photos", "school").map { launch(start = CoroutineStart.UNDISPATCHED) { rig.model.setBundle(it, false) } }
        assertEquals(listOf("photos", "school"), rig.model.bundlePending)
        assertEquals("the second waits for the first", 1, rig.api.writes)
        gate.complete(Unit)
        writes.joinAll()
        assertTrue(rig.fake.bundle().selectedIds.isEmpty())
        assertTrue(rig.model.bundle!!.selectedIds.isEmpty())
        assertEquals(listOf("school", ""), rig.fake.receivedBundleWrites())
    }

    @Test
    fun aRefusedWriteShowsTheErrorAndTheCardAsItIs() = runBlocking {
        val rig = ready()
        rig.api.failWrite = HubError(HubErrorCode.Invalid, 400, "not a service you can put in the bundle")
        rig.fake.setModuleEnabled("photos", enabled = false)
        rig.model.setBundle("school", false)
        assertEquals(HubErrorCode.Invalid, (rig.model.error as? HubError)?.code)
        assertEquals("the card was read again", listOf("school"), rig.model.bundle!!.modules.map { it.id })
        assertEquals(true, rig.ticked("school"))
        assertTrue(rig.model.bundlePending.isEmpty())
    }

    /** The complete list is written: from the card this device read earlier it would put the other one back in. */
    @Test
    fun aServiceTakenOutOnAnotherDeviceStaysOut() = runBlocking {
        val rig = ready(Scenario.Demo)
        assertEquals(true, rig.ticked("bank"))
        rig.fake.setBundle(rig.fake.bundle().selectedIds - "bank")
        rig.fake.expireStepUp()
        rig.model.setBundle("car", false)
        assertTrue("nothing was added, so nothing was asked", rig.app.reasons.isEmpty())
        val ticked = rig.fake.bundle().selectedIds
        assertFalse("bank" in ticked)
        assertFalse("car" in ticked)
        assertEquals(ticked, rig.model.bundle!!.selectedIds)
    }

    /** The same, while the person looks at the prompt of the step-up: it named one service, and only that one is added. */
    @Test
    fun aServiceTakenOutWhileThePromptIsOpenStaysOut() = runBlocking {
        val rig = ready()
        rig.model.setBundle("photos", false)
        rig.fake.expireStepUp()
        val answer = CompletableDeferred<Unit>().also { rig.app.env.verifier.hold = it }
        val write = launch(start = CoroutineStart.UNDISPATCHED) { rig.model.setBundle("photos", true) }
        while (rig.app.reasons.isEmpty()) yield()
        rig.fake.setBundle(emptyList())

        answer.complete(Unit)
        write.join()

        assertEquals(listOf("photos"), rig.fake.bundle().selectedIds)
        assertEquals(listOf("photos"), rig.model.bundle!!.selectedIds)
        assertEquals("one prompt", 1, rig.app.reasons.size)
    }

    @Test
    fun aReadThatWasOnItsWayDoesNotUndoAWrite() = runBlocking {
        val rig = ready()
        val before = rig.api.reads
        val gate = CompletableDeferred<Unit>().also { rig.api.holdRead = it }
        val read = launch(start = CoroutineStart.UNDISPATCHED) { rig.model.load(force = true) }
        while (rig.api.reads == before) yield()
        assertFalse("the old card is still on its way", read.isCompleted)
        rig.api.holdRead = null
        rig.model.setBundle("photos", false)
        gate.complete(Unit)
        read.join()
        assertEquals(false, rig.ticked("photos"))
    }

    @Test
    fun theDuplicatesAreTheTickedServicesTheViewerAlsoConnectedOnTheirOwn() = runBlocking {
        val rig = ready()
        // Alice has her own connections to both, Bob one to the school.
        assertEquals("in the order of the list", rig.model.cards.map { it.name("en") }, rig.model.bundleDuplicates)
        rig.api.connected = { if (it.resource.id == "school") it.copy(assistant = "site") else it }
        rig.model.load(force = true)
        assertEquals("a site's key brings no tools to a chat", listOf(rig.model.card("photos")!!.name("en")), rig.model.bundleDuplicates)
        rig.api.connected = { it }
        rig.model.load(force = true)
        rig.model.setBundle("school", false)
        assertEquals("not in the bundle: nothing doubles", listOf(rig.model.card("photos")!!.name("en")), rig.model.bundleDuplicates)
        rig.model.setBundle("school", true)
        rig.fake.removeSeparateConnections()
        rig.model.load(force = true)
        assertTrue("Bob's is still there", rig.model.connections.orEmpty().any { it.resource.id == "school" })
        assertTrue("no connection of their own: nothing doubles", rig.model.bundleDuplicates.isEmpty())
    }

    @Test
    fun aConnectionToTheBundleIsTheBundlesAndNotAServices() = runBlocking {
        val rig = ready()
        rig.fake.addConnection(BundleCard.RESOURCE_ID, "claude")
        rig.model.load(force = true)
        val card = rig.model.bundleServiceCard!!
        assertEquals(1, rig.model.connections(card)?.size)
        assertEquals(ConnectSummary.Some(listOf("Claude")), rig.model.connectSummary(card))
        for (service in rig.model.cards) assertTrue(rig.model.connections(service)!!.none { it.resource.isBundle })
    }

    @Test
    fun theNoticeAfterARecoveryNamesTheBundleAsTheAssistantsDo() = runBlocking {
        val rig = ready()
        rig.fake.addConnection(BundleCard.RESOURCE_ID, "chatgpt")
        assertNotNull(rig.app.hub.ownConnections().singleOrNull { it.service("en") == "Family Hub" && it.assistantName == "ChatGPT" })
    }
}
