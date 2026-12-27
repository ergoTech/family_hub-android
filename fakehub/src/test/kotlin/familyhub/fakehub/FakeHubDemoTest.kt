package familyhub.fakehub

import familyhub.hubkit.client.HubError
import familyhub.hubkit.client.HubErrorCode
import familyhub.hubkit.icons.PngCheck
import familyhub.hubkit.models.PlanRequest
import familyhub.hubkit.tabs.FormRequest
import familyhub.hubkit.tabs.TabActionRequest
import familyhub.hubkit.tabs.TabDocument
import familyhub.hubkit.tabs.TabLead
import familyhub.hubkit.tabs.TabTone
import kotlinx.coroutines.runBlocking
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Assert.fail
import org.junit.Test
import java.io.File
import java.time.Instant
import java.time.ZoneId
import java.time.format.DateTimeFormatter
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
        assertEquals(13, modules.size)
        // The notebook is personal: Alice has not signed in to hers.
        assertEquals(listOf("notes"), modules.filterNot { it.enabled && it.configured && it.healthy }.map { it.id })
        assertEquals(listOf("reminders", "school"), modules.filter { it.tab?.pinned == true }.map { it.id })
    }

    @Test
    fun everyModuleTabLoadsWithUniqueRows() = runBlocking {
        val documents = demo().tabsOfEveryModule()
        assertEquals(11, documents.size)
        for ((module, document) in documents) {
            assertFalse(module, document.isEmpty)
            assertEquals(module, if (module == "reminders") listOf("task") else emptyList<String>(), document.actions.map { it.form })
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
                    // Pairing a computer needs a device's keys, which the demo has none of: refused in words.
                    // What the app runs itself never reaches the module.
                    for (action in row.actions.filter { it.kind == null && (module != "passwords" || it.id != "pair") }) {
                        // A hub of its own: a delete takes the row with it.
                        val hub = demo()
                        hub.tab(module, "en")
                        val result = hub.tabAction(module, "en", TabActionRequest(section.id, row.id, action.id))
                        // The browser's screen opens in place of a toast, and its code shows as a row.
                        val shows = result.toast ?: result.live ?: result.document?.sections?.last()?.rows?.firstOrNull { it.page }?.title
                        assertNotNull("$module ${row.id} ${action.id}", shows)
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
    fun everyRowThatSaysPageHasOneAndTheVaultShowsEveryKindOfLead() = runBlocking {
        val hub = demo()
        val documents = hub.tabsOfEveryModule()
        for ((module, document) in documents) {
            for (section in document.sections) {
                for (row in section.rows.filter { it.page }) {
                    val page = hub.tabPage(module, "en", section.id, row.id)
                    if (module != "browser") assertEquals("$module ${row.id}", row.title, page.title)
                    assertTrue("$module ${row.id}", page.blocks.isNotEmpty() && page.blocks.all { it.isDrawable })
                }
            }
        }
        val vault = documents.getValue("passwords").sections
        assertEquals(listOf(0, 4, 3), vault.map { it.preview })
        assertEquals("pair", vault[0].rows.last().tap)
        assertEquals(TabLead.Drawable.Monogram("G", "greenmarket.example"), vault[1].rows.first().lead?.drawable)
        assertEquals(TabLead.Drawable.Symbol("done", TabTone.Success, status = true), vault[2].rows.first().lead?.drawable)
        val family = documents.getValue("reminders").sections.first { it.id == "later" }.rows.first { it.id == "t5" }.people
        assertEquals(listOf("You", "Sam", "Bella", "Dana"), family.map { it.name })
        // The same colours as on the Family tab.
        val colors = hub.account().peopleColors!!
        assertEquals(listOf("per_alice", "per_sam", "per_bella", "per_dana").map { colors[it] }, family.map { it.color })
    }

    @Test
    fun aReminderAddedAfterAnotherWasDoneHasAnIdOfItsOwnAndStandsOnItsDay() = runBlocking {
        val hub = demo()
        val add = TabActionRequest.document("add")
        val offered = hub.form("reminders", "task", "en", add).fields.associate { it.key to it.value.orEmpty() } + ("title" to "New one")
        // The demo's days are the machine's: noon in UTC is already the next one east of UTC+12.
        val tomorrow = now.atZone(ZoneId.systemDefault()).toLocalDate().plusDays(1)
        assertTrue(offered.getValue("when"), offered.getValue("when").startsWith("${tomorrow}T09:00:00"))
        hub.submitForm("reminders", "task", "en", FormRequest(offered, add))
        hub.tabAction("reminders", "en", TabActionRequest("today", "t3", "done"))
        val sections = hub.submitForm("reminders", "task", "en", FormRequest(offered, add)).document!!.sections
        val ids = sections.flatMap { s -> s.rows.map { it.id } }
        assertEquals(ids.toString(), ids.size, ids.toSet().size)
        val added = sections.first { it.id == "later" }.rows.filter { it.title == "New one" }
        val day = DateTimeFormatter.ofPattern("EEE, d MMM", Locale.ENGLISH).format(tomorrow)
        assertEquals(listOf("$day, 09:00", "$day, 09:00"), added.map { it.detail })
        // One of today stays with today's.
        val soon = offered + ("when" to "2026-12-23T12:30:00Z")
        val saved = hub.submitForm("reminders", "task", "en", FormRequest(soon, add)).document!!
        assertTrue(saved.sections.first { it.id == "today" }.rows.any { it.title == "New one" })
    }

    @Test
    fun aGoneLoginHasNoPage() = runBlocking {
        val hub = demo()
        hub.tabAction("passwords", "en", TabActionRequest("logins", "l1", "delete"))
        try {
            hub.tabPage("passwords", "en", "logins", "l1")
            fail("gone")
        } catch (e: HubError) {
            assertTrue(e.isGone)
        }
    }

    @Test
    fun setupFormsAndTheAdminsModulesWork() = runBlocking {
        val hub = demo()
        assertEquals(listOf("login", "password"), hub.setup("school").fields.map { it.key })
        val notes = hub.putSetup("notes", mapOf("login" to "alice@example.com"))
        assertEquals("code", notes.step)
        assertNotNull(notes.key)
        assertEquals(13, hub.adminModules().size)
        val plan = hub.plan(PlanRequest(repo = "github.com/example/recipes-module", ref = "main", path = ""))
        assertTrue(plan.allowed)
        assertEquals("Recipes", plan.manifest.name)
    }

    @Test
    fun everyModuleHasAnIconThatPassesTheCheck() = runBlocking {
        val hub = demo()
        val hashes = hub.moduleIcons()
        assertEquals(13, hashes.size)
        for ((module, hash) in hashes) assertEquals(module, hash, PngCheck.hash(hub.moduleIcon(module, hash)))
        assertArrayEquals(DEMO_ICONS.getValue("school").png, hub.moduleIcon("school", hashes.getValue("school")))
    }

    @Test
    fun theWordsAreTranslatedAndEveryKeyIsInTheIPhonesCatalogueOrTheAppsOwn() = runBlocking {
        val asked = mutableSetOf<String>()
        val hub = demo(DemoWords(translate = { asked += it; "«$it»" }, locale = Locale.forLanguageTag("uk")))
        assertEquals("«Our Family»", hub.viewerFamilyName())
        val documents = hub.tabsOfEveryModule()
        val rows = documents.values.flatMap { d -> d.sections.flatMap { it.rows } }
        assertFalse(rows.any { "%@" in it.title || "%@" in it.subtitle.orEmpty() })
        val paid = documents.getValue("car").sections.last().rows.single().title
        assertTrue(paid, paid.startsWith("«Paid until ") && paid.endsWith("»"))
        hub.setup("notes")
        hub.form("reminders", "task", "en", TabActionRequest.document("add"))
        for ((module, document) in documents) {
            val section = document.sections.first { s -> s.rows.any { it.actions.isNotEmpty() } || s == document.sections.last() }
            for (each in document.sections) for (row in each.rows.filter { it.page }) hub.tabPage(module, "en", each.id, row.id)
            val row = section.rows.firstOrNull { it.actions.isNotEmpty() } ?: continue
            hub.tabAction(module, "en", TabActionRequest(section.id, row.id, row.actions.first().id))
        }

        // The browser's code, after its connection, and a hub that never ran it.
        val taps = listOf("paired" to "unpair", "pair" to "pair")
        for ((row, action) in taps) hub.tabAction("browser", "en", TabActionRequest("vault", row, action))
        hub.tabPage("browser", "en", "vault", "pairing")
        hub.tabAction("browser", "en", TabActionRequest("session", "state", "end"))
        hub.tabAction("browser", "en", TabActionRequest("reset", "reset", "reset"))

        val text = javaClass.getResource("/demo-content-keys.json")!!.readText()
        val keys = Json.parseToJsonElement(text).jsonArray.map { it.jsonPrimitive.content }.toSet()
        // The browser module is this app's own: its words are in the app's resources, one file for each language.
        val own = Json.parseToJsonElement(File("../app/src/main/res/raw-uk/demo_browser.json").readText()).jsonObject.keys
        assertEquals(emptySet<String>(), asked - keys - own)
    }
}
