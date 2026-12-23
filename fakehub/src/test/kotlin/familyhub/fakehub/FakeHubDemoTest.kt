package familyhub.fakehub

import familyhub.hubkit.client.HubError
import familyhub.hubkit.client.HubErrorCode
import familyhub.hubkit.icons.PngCheck
import familyhub.hubkit.models.PlanRequest
import familyhub.hubkit.tabs.TabActionRequest
import familyhub.hubkit.tabs.TabDocument
import kotlinx.coroutines.runBlocking
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonPrimitive
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Assert.fail
import org.junit.Test
import java.time.Instant
import java.util.Locale

class FakeHubDemoTest {
    private val now = Instant.parse("2026-12-23T12:00:00Z")

    private fun demo(words: DemoWords = DemoWords()) =
        FakeHub(Scenario.Demo, origin = FakeHub.DEMO_ORIGIN, now = { now }, stepUpFresh = true, demo = words)

    private suspend fun FakeHub.tabsOfEveryModule(): Map<String, TabDocument> =
        account().modules.filter { it.tab != null }.associate { it.id to tab(it.id, "en") }

    @Test
    fun theDemoNeverAsksForAStepUp() = runBlocking {
        val hub = demo()
        hub.expireStepUp()
        hub.createDeviceLink()
        Unit
    }

    @Test
    fun theViewerIsSignedInAsTheOwnerWithTwoTabsInTheBar() = runBlocking {
        val hub = demo()
        assertEquals("Our Family", hub.viewerFamilyName())
        assertEquals("per_alice", hub.viewerId())
        assertEquals("Alice", hub.viewerName())
        assertTrue(hub.me().person.superadmin)
        val modules = hub.account().modules
        assertEquals(12, modules.size)
        // The notebook is personal: Alice has not signed in to hers.
        assertEquals(listOf("notes"), modules.filterNot { it.enabled && it.configured && it.healthy }.map { it.id })
        assertEquals(listOf("reminders", "school"), modules.filter { it.tab?.pinned == true }.map { it.id })
    }

    @Test
    fun everyModuleTabLoadsWithUniqueRows() = runBlocking {
        val documents = demo().tabsOfEveryModule()
        assertEquals(10, documents.size)
        for ((module, document) in documents) {
            assertFalse(module, document.isEmpty)
            assertTrue(module, document.actions.isEmpty())
            for (section in document.sections) {
                assertEquals(module, section.rows.size, section.rows.map { it.id }.toSet().size)
                assertTrue(module, section.rows.flatMap { it.actions }.all { it.form == null })
            }
        }
    }

    @Test
    fun everyActionTheDemoOffersIsTaken() = runBlocking {
        for ((module, document) in demo().tabsOfEveryModule()) {
            for (section in document.sections) {
                for (row in section.rows) {
                    for (action in row.actions) {
                        // A hub of its own: a delete takes the row with it.
                        val hub = demo()
                        hub.tab(module, "en")
                        val result = hub.tabAction(module, "en", TabActionRequest(section.id, row.id, action.id))
                        assertNotNull("$module ${row.id} ${action.id}", result.toast)
                    }
                }
            }
        }
    }

    @Test
    fun aGoneRowIsRefusedWithTheDemosWords() = runBlocking {
        try {
            demo().tabAction("shopping", "en", TabActionRequest("list", "nothing", "done"))
            fail("refused")
        } catch (e: HubError) {
            assertEquals(HubErrorCode.ActionRefused, e.code)
            assertEquals("This is gone: reload the tab.", e.refusal)
        }
    }

    @Test
    fun setupFormsAndTheAdminsModulesWork() = runBlocking {
        val hub = demo()
        assertEquals(listOf("login", "password"), hub.setup("school").fields.map { it.key })
        val notes = hub.putSetup("notes", mapOf("login" to "alice@example.com"))
        assertEquals("code", notes.step)
        assertNotNull(notes.key)
        assertEquals(12, hub.adminModules().size)
        val plan = hub.plan(PlanRequest(repo = "github.com/example/recipes-module", ref = "main", path = ""))
        assertTrue(plan.allowed)
        assertEquals("Recipes", plan.manifest.name)
    }

    @Test
    fun everyModuleHasAnIconThatPassesTheCheck() = runBlocking {
        val hub = demo()
        val hashes = hub.moduleIcons()
        assertEquals(12, hashes.size)
        for ((module, hash) in hashes) assertEquals(module, hash, PngCheck.hash(hub.moduleIcon(module, hash)))
        assertArrayEquals(DEMO_ICONS.getValue("school").png, hub.moduleIcon("school", hashes.getValue("school")))
    }

    @Test
    fun theWordsAreTranslatedAndEveryKeyIsInTheIPhonesCatalogue() = runBlocking {
        val asked = mutableSetOf<String>()
        val hub = demo(DemoWords(translate = { asked += it; "«$it»" }, locale = Locale.forLanguageTag("uk")))
        assertEquals("«Our Family»", hub.viewerFamilyName())
        val documents = hub.tabsOfEveryModule()
        val rows = documents.values.flatMap { d -> d.sections.flatMap { it.rows } }
        assertFalse(rows.any { "%@" in it.title || "%@" in it.subtitle.orEmpty() })
        val paid = documents.getValue("car").sections.last().rows.single().title
        assertTrue(paid, paid.startsWith("«Paid until ") && paid.endsWith("»"))
        hub.setup("notes")
        for ((module, document) in documents) {
            val section = document.sections.first { s -> s.rows.any { it.actions.isNotEmpty() } || s == document.sections.last() }
            val row = section.rows.firstOrNull { it.actions.isNotEmpty() } ?: continue
            hub.tabAction(module, "en", TabActionRequest(section.id, row.id, row.actions.first().id))
        }

        val text = javaClass.getResource("/demo-content-keys.json")!!.readText()
        val keys = Json.parseToJsonElement(text).jsonArray.map { it.jsonPrimitive.content }.toSet()
        assertEquals(emptySet<String>(), asked - keys)
    }
}
