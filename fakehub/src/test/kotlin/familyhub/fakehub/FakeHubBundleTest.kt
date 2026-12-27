package familyhub.fakehub

import familyhub.hubkit.client.HubError
import familyhub.hubkit.client.HubErrorCode
import familyhub.hubkit.models.BundleCard
import familyhub.hubkit.models.ModuleState
import familyhub.hubkit.models.isBundle
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.time.Instant

/**
 * The "all in one" card on FakeHub, by the hub's rules (`fh:internal/bundle/selection.go`, `fh:internal/admin/bundle.go`):
 * a step-up only for a change that adds a service, ids that are not on the card refused, what is new since the last save.
 * The FakeHub cases of `BundleTests` (`fh:ios/HubKit/Tests/HubKitTests/Models/BundleTests.swift`, family-hub v1.17.1), and
 * the ticks the hub keeps.
 */
class FakeHubBundleTest {
    private fun code(block: suspend () -> Unit): HubErrorCode? = runBlocking {
        try {
            block()
            null
        } catch (e: HubError) {
            e.code
        }
    }

    @Test
    fun aCardThatWasNeverSavedHasEverythingThatIsSetUpTicked() = runBlocking {
        val card = FakeHub().bundle()
        assertFalse(card.saved)
        assertTrue(card.mcpUrl.endsWith("/mcp/all"))
        assertEquals(listOf("photos", "school"), card.modules.map { it.id })
        assertTrue(card.modules.all { it.selected && !it.new && !it.needsSetup })
    }

    /** The hub offers only what runs (`candidates` of `fh:internal/bundle/selection.go`). */
    @Test
    fun aServiceThatDoesNotRunIsNotOnTheCard() = runBlocking {
        var now = Instant.parse("2026-12-24T12:00:00Z")
        val hub = FakeHub(now = { now }, stepUpFresh = true)
        hub.stop("photos")
        now = now.plusSeconds(300)
        assertEquals("the job is over", ModuleState.Stopped, hub.adminModules().first { it.id == "photos" }.state)
        assertEquals(listOf("school"), hub.bundle().modules.map { it.id })
        assertEquals(HubErrorCode.Invalid, code { hub.setBundle(listOf("photos", "school")) })
    }

    @Test
    fun takingAServiceOutNeedsNoStepUpAndAddingItDoes() = runBlocking {
        val hub = FakeHub()
        val removed = hub.setBundle(listOf("school"))
        assertTrue(removed.saved)
        assertEquals(listOf("school"), removed.selectedIds)
        assertEquals(HubErrorCode.StepUpRequired, code { hub.setBundle(listOf("photos", "school")) })
        assertEquals("nothing was saved by the refused write", removed, hub.bundle())
        hub.grantStepUp()
        assertEquals(listOf("photos", "school"), hub.setBundle(listOf("photos", "school")).selectedIds)
        assertEquals(listOf("school", "photos,school"), hub.receivedBundleWrites())
    }

    @Test
    fun savingTheSameTicksAsksNothingAndIsNotAudited() = runBlocking {
        val hub = FakeHub()
        val again = hub.setBundle(listOf("photos", "school"))
        assertTrue(again.saved)
        assertEquals(listOf("photos", "school"), again.selectedIds)
        assertTrue(hub.accountAudit(null, 50).none { it.action == "bundle.update" })
    }

    @Test
    fun anIdThatIsNotOnTheCardIsInvalidEvenWithAStepUp() = runBlocking {
        val hub = FakeHub(stepUpFresh = true)
        assertEquals(HubErrorCode.Invalid, code { hub.setBundle(listOf("ghost")) })
        assertFalse("nothing was saved", hub.bundle().saved)
    }

    @Test
    fun aServiceThatCameLaterIsNewAndUntickedUntilItIsTickedIn() = runBlocking {
        val hub = FakeHub(stepUpFresh = true)
        hub.saveBundle(ticked = listOf("photos"), new = listOf("school"))
        val row = hub.bundle().modules.first { it.id == "school" }
        assertTrue(row.new && !row.selected)
        val after = hub.setBundle(listOf("photos", "school")).modules.first { it.id == "school" }
        assertTrue(after.selected && !after.new)
    }

    @Test
    fun aTickOfAServiceThatIsOffStaysAndComesBackWithIt() = runBlocking {
        val hub = FakeHub(stepUpFresh = true)
        hub.setBundle(listOf("photos", "school"))
        hub.setModuleEnabled("photos", enabled = false)
        assertEquals(listOf("school"), hub.bundle().modules.map { it.id })
        hub.setBundle(emptyList())
        hub.setModuleEnabled("photos", enabled = true)
        val back = hub.bundle().modules.first { it.id == "photos" }
        assertTrue("it was not on the card, so the person did not untick it", back.selected)
        assertFalse(back.new)
    }

    @Test
    fun anOlderHubHasNeitherRoute() {
        val older = FakeHub(conditions = FakeHub.Conditions(bundle = false))
        assertEquals(HubErrorCode.NotFound, code { older.bundle() })
        assertEquals(HubErrorCode.NotFound, code { older.setBundle(emptyList()) })
    }

    @Test
    fun aSavedChangeIsAuditedWithWhatWasAddedAndRemoved() = runBlocking {
        val hub = FakeHub(stepUpFresh = true)
        hub.setBundle(listOf("school"))
        hub.setBundle(listOf("school"))
        hub.setBundle(listOf("photos", "school"))
        val entries = hub.accountAudit(null, 50).filter { it.action == "bundle.update" }
        assertEquals(listOf(mapOf("added" to "photos"), mapOf("removed" to "photos")), entries.map { it.detail })
    }

    @Test
    fun theDemoCardHasANewServiceAndOneThatNeedsItsSetup() = runBlocking {
        val hub = FakeHub(Scenario.Demo)
        val card = hub.bundle()
        assertTrue(card.saved)
        assertEquals(13, card.modules.size)
        assertEquals(listOf("weather"), card.modules.filter { it.new }.map { it.id })
        assertEquals(listOf("notes"), card.modules.filter { it.needsSetup }.map { it.id })
        hub.addConnection(BundleCard.RESOURCE_ID, "claude")
        assertNull("the hub gives the bundle's connection no name", hub.connections().single { it.resource.isBundle }.resource.name)
    }
}
