package familyhub.app.model

import familyhub.fakehub.Scenario
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner

/** A module with a tab goes by its tab in the app's language, and follows the language without a restart. */
@RunWith(RobolectricTestRunner::class)
class ModuleNamesTest {
    private var language = "en"
    private var app: FamilyApp? = null

    @After
    fun tearDown() {
        app?.close()
    }

    @Test
    fun aNewLanguageRenamesTheTabsAndTheServices() = runBlocking {
        val made = FamilyApp.make(Scenario.Default, language = { language }).also { app = it }
        val hub = made.hub
        fun tab() = hub.moduleScreens?.firstOrNull { it.id == "school" }?.label
        assertEquals("Diary", tab())
        assertEquals("Diary", hub.moduleName("school", fallback = "?"))

        language = "uk"
        hub.languageMayHaveChanged()

        assertEquals("Щоденник", tab())
        assertEquals("Щоденник", hub.moduleTabs?.firstOrNull { it.id == "school" }?.label)
        assertEquals("Щоденник", hub.moduleName("school", fallback = "?"))
    }

    @Test
    fun theAdminsModulesAreNamedByTheirTabs() = runBlocking {
        val made = FamilyApp.make(Scenario.Default, language = { language }).also { app = it }
        language = "uk"
        val modules = made.fake.adminModules().associateBy { it.id }
        assertEquals("Щоденник", modules.getValue("school").displayName(language))
        // No tab: the manifest's name.
        assertEquals("Photo Album", modules.getValue("photos").displayName(language))
    }
}
