package familyhub.app.model

import familyhub.app.ui.tabs.TabIconRes
import familyhub.fakehub.FakeHub
import familyhub.hubkit.models.AccountModule
import familyhub.hubkit.models.ModuleVisibility
import familyhub.hubkit.tabs.TabIcons
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import familyhub.hubkit.tabs.ModuleTab as HubModuleTab

/**
 * The module tabs of the bar: which modules have one, their labels and icons, the leftmost-tab rule, where a module opens
 * and the tab pins' effect on the bar. The cases of `ModuleTabListTests` and `TabPinTests`
 * (`fh:ios/FamilyHubTests/ModuleTabs/`, family-hub v1.11.0) that the shell decides; the pin switch and the connect
 * section's summary are in `ServicesModelTest` (T3.2), the pushes' `openNotification` ones come with the notifications.
 */
class ModuleTabListTest {
    private var app: FamilyApp? = null

    @After
    fun tearDown() {
        app?.close()
    }

    private fun module(
        id: String,
        name: String = id.replaceFirstChar { it.uppercase() },
        enabled: Boolean = true,
        tab: HubModuleTab? = null,
    ) = AccountModule(
        id = id, name = name, description = "", enabled = enabled, configured = true, healthy = true,
        mcpUrl = "https://hub.example.org/mcp/$id", tab = tab,
    )

    private fun tab(label: String, icon: String = "list", pinned: Boolean? = null) =
        HubModuleTab(title = mapOf("en" to label), icon = icon, pinned = pinned)

    // The list

    @Test
    fun theTabsFollowTheAccountsOrderAndSkipWhatHasNone() {
        val modules = listOf(
            module("notes", tab = tab("Notes", "list")),
            module("photos"),
            module("diary", tab = tab("Diary", "school")),
            module("garage", enabled = false, tab = tab("Garage", "car")),
        )
        val tabs = moduleTabs(modules, "en", pins = false)
        assertEquals(listOf("notes", "diary"), tabs.map { it.id })
        assertEquals(listOf("Notes", "Diary"), tabs.map { it.label })
        assertEquals(listOf("list", "school"), tabs.map { it.icon })
    }

    @Test
    fun theLabelIsInTheAppsLanguageElseEnglish() {
        val modules = listOf(module("diary", tab = HubModuleTab(mapOf("en" to "Diary", "uk" to "Щоденник", "pt-BR" to "Diário"), "school")))
        fun label(language: String) = moduleTabs(modules, language, pins = false).first().label
        assertEquals("Щоденник", label("uk"))
        assertEquals("Diário", label("pt-BR"))
        assertEquals("Diary", label("de"))
        assertEquals("Diary", label("zh-Hans"))
    }

    @Test
    fun aTabWithoutAnyWordsTakesTheModulesName() {
        val modules = listOf(module("diary", name = "School diary", tab = HubModuleTab(emptyMap(), "school")))
        assertEquals("School diary", moduleTabs(modules, "en", pins = false).first().label)
    }

    @Test
    fun everyIconHasAnImageAndAnUnknownOneAGenericOne() {
        for (name in TabIcons.names) {
            val tabs = moduleTabs(listOf(module("m", tab = tab("M", name))), "en", pins = false)
            assertEquals(name, tabs.first().icon)
            assertTrue("$name", TabIconRes.of(tabs.first().icon) != null)
        }
        val unknown = moduleTabs(listOf(module("m", tab = tab("M", "spaceship"))), "en", pins = false)
        assertEquals(TabIconRes.UNKNOWN, TabIconRes.orNeutral(unknown.first().icon))
    }

    // The pins

    @Test
    fun withoutPinsEveryTabIsInTheBar() {
        val modules = listOf(
            module("notes", tab = tab("Notes")),
            module("diary", tab = tab("Diary", pinned = false)),
            module("photos"),
        )
        val screens = moduleScreens(modules, "en", pins = false)
        assertEquals(listOf("notes", "diary"), screens.map { it.id })
        assertTrue("an older hub's pins mean nothing", screens.all { it.pinned })
        assertEquals(listOf("notes", "diary"), tabBar(screens).map { it.id })
    }

    @Test
    fun withPinsOnlyThePinnedOnesAreInTheBar() {
        val modules = listOf(
            module("notes", tab = tab("Notes", pinned = true)),
            module("diary", tab = tab("Diary", pinned = false)),
            module("garage", tab = tab("Garage")),
            module("photos"),
            module("old", enabled = false, tab = tab("Old", pinned = true)),
        )
        val screens = moduleScreens(modules, "en", pins = true)
        assertEquals("every module with a tab, pinned or not", listOf("notes", "diary", "garage"), screens.map { it.id })
        assertEquals("a pin the hub did not send is off", listOf(true, false, false), screens.map { it.pinned })
        assertEquals(listOf("notes"), tabBar(screens).map { it.id })
    }

    @Test
    fun aModuleOpensInItsTabItsScreenOrItsServicePage() {
        val screens = moduleScreens(
            listOf(module("notes", tab = tab("Notes", pinned = true)), module("diary", tab = tab("Diary", pinned = false))),
            "en", pins = true,
        )
        assertEquals(ModuleDestination.Tab("notes"), moduleDestination("notes", screens))
        assertEquals(ModuleDestination.Screen("diary"), moduleDestination("diary", screens))
        assertEquals("no tab at all", ModuleDestination.Service("photos"), moduleDestination("photos", screens))
        assertEquals("the account is not read yet", ModuleDestination.Service("notes"), moduleDestination("notes", null))
    }

    // On a fake hub

    private fun ready(conditions: FakeHub.Conditions = FakeHub.Conditions()): FamilyApp = runBlocking {
        FamilyApp.make(stepUpFresh = true, conditions = conditions).also { app = it }
    }

    /** The default hub has one tab (`school`); this adds the `hello` module's, behind it. */
    private suspend fun addSecondTab(fake: FakeHub) {
        fake.setVisibility("hello", ModuleVisibility(all = true))
        fake.setModuleEnabled("hello", true)
    }

    @Test
    fun theAppOpensOnTheLeftmostTabOnceItKnowsThem() {
        val app = ready()
        val tabs = app.hub.moduleTabs!!
        assertTrue(tabs.isNotEmpty())
        assertEquals(AppTab.Module(tabs[0].id), app.model.tab)
        assertEquals(AppTab.Module(tabs[0].id), app.model.leftmostTab)
    }

    @Test
    fun thePinsFollowTheHubWhenTheAccountIsReadAgain() = runBlocking {
        val app = ready(FakeHub.Conditions(tabPins = FakeHub.TabPinMode.StartsOff))
        assertEquals(emptyList<ModuleTab>(), app.hub.moduleTabs)

        app.fake.setTabPin("school", true)
        app.hub.refreshBadges()
        assertEquals(listOf("school"), app.hub.moduleTabs?.map { it.id })

        app.fake.setTabPin("school", false)
        app.hub.refreshBadges()
        assertEquals(emptyList<ModuleTab>(), app.hub.moduleTabs)
        assertEquals(listOf("school"), app.hub.moduleScreens?.map { it.id })
    }

    @Test
    fun aTabThePersonChoseStaysWhenTheTabsAreReadAgain() = runBlocking {
        val app = ready()
        app.model.tab = AppTab.Family
        app.hub.refreshBadges()
        assertEquals(AppTab.Family, app.model.tab)
    }

    @Test
    fun withoutModuleTabsTheLeftmostIsServices() = runBlocking {
        val app = ready()
        app.fake.setModuleEnabled("school", false)
        app.hub.refreshBadges()
        assertEquals(emptyList<ModuleTab>(), app.hub.moduleTabs)
        assertEquals(AppTab.Services, app.model.tab)
        assertEquals(AppTab.Services, app.model.leftmostTab)
    }

    @Test
    fun aTabWhoseModuleWentAwayDisappearsAndTheSelectionMovesToTheLeftmost() = runBlocking {
        val app = ready()
        addSecondTab(app.fake)
        app.hub.refreshBadges()
        val tabs = app.hub.moduleTabs!!
        assertTrue(tabs.size >= 2)
        val last = tabs.last()
        app.model.tab = AppTab.Module(last.id)
        app.fake.setModuleEnabled(last.id, false)
        app.hub.refreshBadges()
        assertFalse(app.hub.moduleTabs!!.any { it.id == last.id })
        assertEquals(AppTab.Module(tabs[0].id), app.model.tab)
    }

    @Test
    fun aTabThatStaysIsNotLeftWhenOthersChange() = runBlocking {
        val app = ready()
        addSecondTab(app.fake)
        app.hub.refreshBadges()
        val tabs = app.hub.moduleTabs!!
        assertTrue(tabs.size >= 2)
        app.model.tab = AppTab.Module(tabs[1].id)
        app.fake.setModuleEnabled(tabs[0].id, false)
        app.hub.refreshBadges()
        assertEquals(AppTab.Module(tabs[1].id), app.model.tab)
    }

    @Test
    fun aTabWhoseModuleWentAwayWhileSelectedFallsBackToServicesWhenNoTabIsLeft() = runBlocking {
        val app = ready()
        val tabs = app.hub.moduleTabs!!
        app.model.tab = AppTab.Module(tabs[0].id)
        for (t in tabs) app.fake.setModuleEnabled(t.id, false)
        app.hub.refreshBadges()
        assertEquals(AppTab.Services, app.model.tab)
    }

    // openModule

    @Test
    fun openModuleSelectsTheModulesTab() = runBlocking {
        val app = ready()
        addSecondTab(app.fake)
        app.hub.refreshBadges()
        val id = app.hub.moduleTabs!!.last().id
        app.model.tab = AppTab.Family
        app.model.openModule(id)
        assertEquals(AppTab.Module(id), app.model.tab)
        assertNull(app.model.opensService)
        assertNull(app.model.opensScreen)
    }

    @Test
    fun openModuleForAModuleWithoutATabOpensItsPageInServices() {
        val app = ready()
        app.model.tab = AppTab.Family
        app.model.openModule("photos")
        assertEquals(AppTab.Services, app.model.tab)
        assertEquals("photos", app.model.opensService)
        assertNull(app.model.opensScreen)
        app.model.consumeOpensService("photos")
        assertNull(app.model.opensService)
    }

    @Test
    fun aHubWithPinsStartsWithAnEmptyBarWhenNothingIsPinned() {
        val app = ready(FakeHub.Conditions(tabPins = FakeHub.TabPinMode.StartsOff))
        assertTrue(app.hub.hasTabPins)
        assertEquals(emptyList<ModuleTab>(), app.hub.moduleTabs)
        assertEquals(listOf("school"), app.hub.moduleScreens?.map { it.id })
        assertTrue(app.model.tab == AppTab.Services && app.model.leftmostTab == AppTab.Services)
    }

    @Test
    fun aHubWithoutPinsKeepsEveryTabInTheBar() {
        val app = ready(FakeHub.Conditions(tabPins = FakeHub.TabPinMode.Unsupported))
        assertFalse(app.hub.hasTabPins)
        assertEquals(listOf("school"), app.hub.moduleTabs?.map { it.id })
        assertEquals(AppTab.Module("school"), app.model.tab)
    }

    @Test
    fun aPinnedTabIsInTheBarAndOpensAsATab() {
        val app = ready(FakeHub.Conditions(tabPins = FakeHub.TabPinMode.StartsOn))
        assertEquals(listOf("school"), app.hub.moduleTabs?.map { it.id })
        app.model.tab = AppTab.Family
        app.model.openModule("school")
        assertEquals(AppTab.Module("school"), app.model.tab)
        assertTrue(app.model.opensScreen == null && app.model.opensService == null)
    }

    @Test
    fun anUnpinnedTabOpensItsScreenInServices() {
        val app = ready(FakeHub.Conditions(tabPins = FakeHub.TabPinMode.StartsOff))
        app.model.tab = AppTab.Family
        app.model.openModule("school")
        assertEquals(AppTab.Services, app.model.tab)
        assertEquals("school", app.model.opensScreen)
        assertNull(app.model.opensService)
        app.model.consumeOpensScreen("school")
        assertNull(app.model.opensScreen)
    }

    @Test
    fun aModuleWithoutATabStillOpensItsServicePage() {
        val app = ready(FakeHub.Conditions(tabPins = FakeHub.TabPinMode.StartsOff))
        app.model.openModule("photos")
        assertEquals(AppTab.Services, app.model.tab)
        assertTrue(app.model.opensService == "photos" && app.model.opensScreen == null)
    }
}
