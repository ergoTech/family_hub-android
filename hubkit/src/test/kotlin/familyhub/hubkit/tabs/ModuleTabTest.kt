package familyhub.hubkit.tabs

import org.junit.Assert.assertEquals
import org.junit.Test

class ModuleTabTest {
    private val tab = ModuleTab(title = mapOf("en" to "Diary", "ru" to "Дневник", "pt-BR" to "Diário"), icon = "school")

    @Test
    fun theLanguageItselfWins() {
        assertEquals("Дневник", tab.label("ru"))
        assertEquals("Diário", tab.label("pt-BR"))
    }

    @Test
    fun aRegionFallsBackToItsPrimaryLanguage() {
        assertEquals("Дневник", tab.label("ru-UA"))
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
        assertEquals("Дневник", ModuleTab(title = mapOf("ru" to "Дневник", "uk" to "Щоденник"), icon = "").label("de"))
    }

    @Test
    fun noTitleIsEmpty() {
        assertEquals("", ModuleTab(title = emptyMap(), icon = "").label("en"))
    }
}
