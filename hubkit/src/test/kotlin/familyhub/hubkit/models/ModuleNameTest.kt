package familyhub.hubkit.models

import familyhub.hubkit.tabs.ModuleTab
import org.junit.Assert.assertEquals
import org.junit.Test
import java.time.Instant

/** The one name of a module for the person: the family's module and the superadmin's (family-hub v1.18.0). */
class ModuleNameTest {
    private val title = mapOf("en" to "Diary", "uk" to "Щоденник")

    private fun family(tab: Map<String, String>?) = AccountModule(
        "school", "School Diary", description = "", enabled = true, configured = true, healthy = true, mcpUrl = "",
        tab = tab?.let { ModuleTab(it, "school") },
    )

    private fun admin(tab: Map<String, String>?) = AdminModule(
        "school", "School Diary", version = "1.0.0", repo = "github.com/example/school", commit = "a".repeat(40),
        state = ModuleState.Running, deployedAt = Instant.EPOCH, visibility = ModuleVisibility(all = true), enabledIn = 1,
        title = tab.orEmpty(),
    )

    private fun names(tab: Map<String, String>?, language: String) =
        listOf(family(tab).displayName(language), admin(tab).displayName(language))

    @Test
    fun theTabInThePersonsLanguage() {
        assertEquals(listOf("Щоденник", "Щоденник"), names(title, "uk"))
        assertEquals(listOf("Щоденник", "Щоденник"), names(title, "uk-UA"))
    }

    @Test
    fun aLanguageTheTabLacksFallsBackToEnglish() {
        assertEquals(listOf("Diary", "Diary"), names(title, "de"))
    }

    @Test
    fun anEmptyLabelIsTheManifestsName() {
        assertEquals(listOf("School Diary", "School Diary"), names(mapOf("en" to "Diary", "uk" to ""), "uk"))
        assertEquals(listOf("School Diary", "School Diary"), names(emptyMap(), "uk"))
    }

    @Test
    fun aModuleWithoutATabKeepsTheManifestsName() {
        assertEquals(listOf("School Diary", "School Diary"), names(null, "uk"))
    }

    @Test
    fun theAdminsTitleIsReadAndKept() {
        for (module in listOf(admin(title), admin(null))) {
            assertEquals(module, AdminJson.module(AdminJson.writeModule(module)))
        }
    }
}
