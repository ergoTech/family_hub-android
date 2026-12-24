package familyhub.hubkit.tabs

import org.junit.Assert.assertEquals
import org.junit.Test

class ModuleTabTest {
    private val tab = ModuleTab(title = mapOf("en" to "Diary", "uk" to "Щоденник", "pt-BR" to "Diário"), icon = "school")

    @Test
    fun theLanguageItselfWins() {
        assertEquals("Щоденник", tab.label("uk"))
        assertEquals("Diário", tab.label("pt-BR"))
    }

    @Test
    fun aRegionFallsBackToItsPrimaryLanguage() {
        assertEquals("Щоденник", tab.label("uk-UA"))
    }

    @Test
    fun aPrimaryLanguageFindsItsRegion() {
        assertEquals("Diário", tab.label("pt"))
    }

    @Test
    fun anUnknownLanguageFallsBackToEnglish() {
        assertEquals("Diary", tab.label("de"))
    }

    @Test
    fun withoutEnglishTheFirstByKeyIsUsed() {
        assertEquals("Dziennik", ModuleTab(title = mapOf("uk" to "Щоденник", "pl" to "Dziennik"), icon = "").label("de"))
    }

    @Test
    fun noTitleIsEmpty() {
        assertEquals("", ModuleTab(title = emptyMap(), icon = "").label("en"))
    }
}
