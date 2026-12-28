package familyhub.fakehub

import familyhub.hubkit.client.HubError
import familyhub.hubkit.client.HubErrorCode
import familyhub.hubkit.client.HubOrigin
import familyhub.hubkit.discovery.DiscoveryFetch
import familyhub.hubkit.tabs.TabAction
import familyhub.hubkit.tabs.TabActionRequest
import familyhub.hubkit.tabs.TabBlock
import familyhub.hubkit.tabs.TabLinks
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Test

/** The browser sample on the school module's tab ([FakeElements]): it shows every element, and its actions change it. */
class FakeElementsTest {
    private fun hub(sample: FakeHub.ElementsSample) = FakeHub().apply { offerTabElements(sample) }

    private suspend fun FakeHub.act(section: String, row: String, action: String) =
        tabAction("school", "en", TabActionRequest(section, row, action))

    private suspend fun FakeHub.section(id: String) = tab("school", "en").sections.first { it.id == id }

    @Test
    fun theSampleHasEveryElementAndTheModulesNameAndIcon() = runBlocking {
        val hub = hub(FakeHub.ElementsSample.Handoff)
        val tab = hub.account().modules.first { it.id == "school" }.tab!!
        assertEquals("Browser" to "globe", tab.title["en"] to tab.icon)
        val doc = hub.tab("school", "en")
        assertEquals(TabAction.Kind.Live(FakeElements.HANDOFF), doc.attention?.action?.kind)
        val shared = hub.section("files").rows.first()
        val link = (shared.actions[0].kind as TabAction.Kind.Link).url
        assertEquals(TabAction.Kind.Copy(link), shared.actions[1].kind)
        assertTrue(TabLinks.opensAtOnce(link, HubOrigin.parse(hub.origin)!!, "school"))
        assertTrue((hub.discovery() as DiscoveryFetch.Document).document.live)
        val old = FakeHub(conditions = FakeHub.Conditions(live = false))
        assertFalse((old.discovery() as DiscoveryFetch.Document).document.live)
    }

    @Test
    fun aRunningSessionWaitsForNobodyAndAFreshOneHasNothing() = runBlocking {
        assertNull(hub(FakeHub.ElementsSample.Running).tab("school", "en").attention)
        val fresh = hub(FakeHub.ElementsSample.Empty).tab("school", "en")
        assertNull(fresh.attention)
        assertEquals(listOf("session", "files", "sites", "vault"), fresh.sections.map { it.id })
        assertNull("nothing to search", fresh.sections[1].search)
    }

    @Test
    fun theVaultIsConnectedByACodeAndItsPagesShowTheNewBlocks() = runBlocking {
        val hub = hub(FakeHub.ElementsSample.Running)
        assertEquals(listOf(false, true, true, false), hub.tabPage("school", "en", "vault", "paired").blocks.single().facts.map { it.mono })
        hub.act("vault", "paired", "unpair")
        hub.act("vault", "pair", "pair")
        val section = hub.section("vault")
        assertTrue(section.rows.single().page)
        assertEquals(section.phoneFooter, section.shownFooter)
        val blocks = hub.tabPage("school", "en", "vault", "pairing").blocks
        assertEquals(listOf(TabBlock.Kind.Qr, TabBlock.Kind.Steps), blocks.map { it.kind })
        assertEquals(3, blocks[1].shownSteps.size)
        // The connection's page went with it.
        assertTrue(assertThrows(HubError::class.java) { runBlocking { hub.tabPage("school", "en", "vault", "paired") } }.isGone)
    }

    @Test
    fun itsActionsChangeIt() = runBlocking {
        val hub = hub(FakeHub.ElementsSample.Handoff)
        assertEquals(FakeElements.WATCH, hub.act("session", "state", "open").live)
        hub.act("files", "f1", "unpublish")
        assertFalse(hub.section("files").rows.first().actions.any { it.id == "copy-link" })
        assertEquals(6, hub.act("files", "f1", "delete").document!!.sections[1].rows.size)
        assertNull("the session ended", hub.act("session", "state", "end").document!!.attention)
    }

    @Test
    fun anActionTheAppRunsIsRefusedWhenItIsPosted() = runBlocking {
        val hub = hub(FakeHub.ElementsSample.Handoff)
        val refused = assertThrows(HubError::class.java) { runBlocking { hub.act("files", "f1", "download") } }
        assertEquals(HubErrorCode.ActionRefused, refused.code)
        assertThrows(HubError::class.java) { runBlocking { hub.act("files", "nothing", "delete") } }
        Unit
    }
}
