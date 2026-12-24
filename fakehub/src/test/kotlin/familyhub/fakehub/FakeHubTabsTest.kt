package familyhub.fakehub

import familyhub.hubkit.client.HubError
import familyhub.hubkit.client.HubErrorCode
import familyhub.hubkit.tabs.TabAction
import familyhub.hubkit.tabs.TabActionRequest
import familyhub.hubkit.tabs.TabDocument
import familyhub.hubkit.tabs.TabTone
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Assert.fail
import org.junit.Test

/**
 * What FakeHub answers for a module's tab and the tab pins: the tab tests of `FakeHubPushTests.swift`
 * (`fh:ios/HubKit/Tests/HubKitTests/Fakes/FakeHubPushTests.swift`, family-hub v1.11.0).
 */
class FakeHubTabsTest {
    private fun code(block: suspend () -> Any?): HubErrorCode? = runBlocking {
        try {
            block()
            null
        } catch (e: HubError) {
            e.code
        }
    }

    @Test
    fun theAccountNamesTheTabsOfTheModulesThatHaveOne() = runBlocking {
        val modules = FakeHub().account().modules
        val school = modules.first { it.id == "school" }.tab!!
        assertEquals(mapOf("en" to "Diary", "uk" to "Щоденник"), school.title)
        assertEquals("school", school.icon)
        assertEquals("Щоденник", school.label("uk"))
        assertNull(modules.first { it.id == "photos" }.tab)
    }

    @Test
    fun thePinsListTheModulesWithATabAndAPutChangesTheAccount() = runBlocking {
        val hub = FakeHub(conditions = FakeHub.Conditions(tabPins = FakeHub.TabPinMode.StartsOff))
        val before = hub.tabPins()
        assertEquals(listOf("school"), before.map { it.id })
        assertTrue(before.none { it.pinned })
        hub.setTabPin("school", true)
        assertEquals(true, hub.tabPins().first().pinned)
        assertEquals(true, hub.account().modules.first { it.id == "school" }.tab?.pinned)
        hub.setTabPin("school", false)
        assertEquals(false, hub.account().modules.first { it.id == "school" }.tab?.pinned)
    }

    @Test
    fun aPinNeedsAModuleWithATabThePersonSeesAndAHubWithPins() {
        val hub = FakeHub(conditions = FakeHub.Conditions(tabPins = FakeHub.TabPinMode.StartsOff))
        assertEquals("no tab", HubErrorCode.NotFound, code { hub.setTabPin("photos", true) })
        assertEquals(HubErrorCode.NotFound, code { hub.setTabPin("ghost", true) })
        val old = FakeHub(conditions = FakeHub.Conditions(tabPins = FakeHub.TabPinMode.Unsupported))
        assertEquals(HubErrorCode.NotFound, code { old.tabPins() })
        hub.endSession()
        assertEquals(HubErrorCode.NoSession, code { hub.tabPins() })
    }

    @Test
    fun theSampleTabHasSectionsBadgesActionsAndALink() = runBlocking {
        val doc = FakeHub().tab("school", "uk")
        assertTrue(doc.version == 1 && doc.refreshAfter == 300 && !doc.isEmpty && doc.empty != null)
        assertEquals(listOf("today", "grades", "messages"), doc.sections.map { it.id })
        val rows = doc.sections.flatMap { it.rows }
        assertEquals(TabTone.entries.toSet(), rows.mapNotNull { it.badge?.tone }.toSet())
        assertTrue(rows.any { r -> r.actions.any { it.style.wire == "destructive" && it.confirm != null } })
        assertTrue(rows.any { it.httpsUrl != null })
        assertTrue(doc.sections.any { it.footer != null })
        // The mock's own header actions: two, both open a form.
        assertEquals(listOf("add_note", "portal_login"), doc.actions.map { it.id })
        assertTrue(doc.actions.all { it.form != null && it.confirm == null })
    }

    @Test
    fun actionsChangeTheTabOrAreRefusedWithTheModulesSentence() = runBlocking {
        val hub = FakeHub()
        val read = hub.tabAction("school", "uk", TabActionRequest("messages", "m1", "read"))
        assertNotNull(read.toast)
        val m1 = read.document!!.sections.first { it.id == "messages" }.rows.first { it.id == "m1" }
        assertTrue(m1.badge == null && m1.actions.none { it.id == "read" })

        val deleted = hub.tabAction("school", "uk", TabActionRequest("messages", "m2", "delete"))
        assertEquals(listOf("m1"), deleted.document!!.sections.first { it.id == "messages" }.rows.map { it.id })
        assertEquals("the change stays", deleted.document, hub.tab("school", "en"))

        for (request in listOf(TabActionRequest("messages", "m2", "delete"), TabActionRequest("today", "l1", "read"))) {
            try {
                hub.tabAction("school", "uk", request)
                fail("$request went through")
            } catch (e: HubError) {
                assertTrue(e.code == HubErrorCode.ActionRefused && e.status == 422 && !e.refusal.isNullOrEmpty())
            }
        }
        assertEquals(
            "every action that reached the hub is on its record, refused ones too",
            listOf("read", "delete", "delete", "read"),
            hub.receivedTabActions().map { it.action },
        )
    }

    @Test
    fun aModuleThatRefusesAnActionSaysWhy() = runBlocking {
        val hub = FakeHub()
        val m2 = hub.tab("school", "uk").sections.first { it.id == "messages" }.rows.first { it.id == "m2" }
        assertTrue(m2.actions.any { it.id == "archive" })
        try {
            hub.tabAction("school", "uk", TabActionRequest("messages", "m2", "archive"))
            fail("the demo archived")
        } catch (e: HubError) {
            assertNotNull(e.refusal)
        }
    }

    @Test
    fun theDocumentsOwnActionsArePostedWithNoSectionAndNoRowOrOpenAForm() = runBlocking {
        val hub = FakeHub()
        // An action with a form is opened by the app, never posted: a post is refused with a word to update.
        assertEquals(
            HubErrorCode.ActionRefused,
            code { hub.tabAction("school", "uk", TabActionRequest.document("add_note")) },
        )
        hub.setDocActions("school", listOf(TabAction("read_all", "Read all")))
        val all = hub.tabAction("school", "uk", TabActionRequest.document("read_all"))
        assertEquals("All read", all.toast)
        assertTrue(all.document!!.sections.flatMap { it.rows }.none { r -> r.actions.any { it.id == "read" } })
        assertEquals(listOf(TabAction("read_all", "Read all")), all.document!!.actions)
        // An action the document does not offer is refused too.
        assertEquals(HubErrorCode.ActionRefused, code { hub.tabAction("school", "uk", TabActionRequest.document("ghost")) })
        assertEquals(TabDocument.MAX_ACTIONS, 2)
        try {
            hub.setDocActions("school", List(3) { TabAction("a$it", "A") })
            fail("three document actions")
        } catch (_: IllegalArgumentException) {
        }
    }

    @Test
    fun aTabIsOnlyWhereTheHubWouldShowIt() = runBlocking {
        val hub = FakeHub(stepUpFresh = true)
        assertEquals("no tab", HubErrorCode.NotFound, code { hub.tab("photos", "en") })
        hub.setModuleEnabled("school", false)
        assertEquals(HubErrorCode.ModuleOff, code { hub.tab("school", "en") })
        assertNull(hub.account().modules.first { it.id == "school" }.tab)
        assertFalse(hub.tabPins().any { it.id == "school" })

        val trouble = FakeHub(Scenario.Trouble)
        try {
            trouble.tab("school", "en")
            fail("a module in trouble has no tab")
        } catch (e: HubError) {
            assertEquals(HubErrorCode.Upstream, e.code)
            assertEquals(502, e.status)
            assertEquals("school", e.module)
        }
    }

    @Test
    fun aTabIsTheViewersOwn() = runBlocking {
        val hub = FakeHub(stepUpFresh = true)
        hub.tabAction("school", "uk", TabActionRequest("messages", "m2", "delete"))
        hub.signInAs("per_bob")
        assertEquals(
            "the document is about the person who looks: Alice's delete is not Bob's",
            2,
            hub.tab("school", "uk").sections.last().rows.size,
        )
    }
}
