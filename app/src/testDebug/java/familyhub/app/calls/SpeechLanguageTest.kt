package familyhub.app.calls

import org.junit.Assert.assertEquals
import org.junit.Test
import java.util.Locale

/**
 * The voice's language: the text's own, among the voices; else the app's; else English. The cases of
 * `SpeechLanguageTests` in `fh:ios/FamilyHubTests/Push/CallCoordinatorTests.swift` (family-hub v1.23.0); the guess itself
 * is the system's here, checked on a device (`CallScenarios`).
 */
class SpeechLanguageTest {
    private val voices = listOf("en-US", "en-GB", "ru-RU", "pl-PL", "uk-UA").map(Locale::forLanguageTag)

    private fun choose(
        written: String?,
        preferred: List<String> = emptyList(),
        app: String = "en",
        available: List<Locale> = voices,
    ) = SpeechLanguage.choose(
        written?.let(Locale::forLanguageTag), available, preferred.map(Locale::forLanguageTag), Locale.forLanguageTag(app),
    ).toLanguageTag()

    @Test
    fun theTextsLanguageWins() {
        assertEquals("ru-RU", choose("ru", preferred = listOf("en-US")))
        assertEquals("pl-PL", choose("pl"))
    }

    @Test
    fun aRegionOfThePersonWins() {
        assertEquals("en-GB", choose("en", preferred = listOf("en-GB")))
        assertEquals("without one, the American voice", "en-US", choose("en"))
    }

    @Test
    fun anUndeterminedTextUsesTheAppsLanguage() {
        assertEquals("uk-UA", choose(null, app = "uk"))
        assertEquals("a language without a voice too", "uk-UA", choose("fr", app = "uk"))
    }

    @Test
    fun noVoiceAtAllIsEnglish() = assertEquals("en-US", choose("fr", app = "fr", available = emptyList()))

    /** Some engines name their voices by three letters. */
    @Test
    fun aVoiceNamedByThreeLettersIsFound() {
        val ukrainian = Locale("ukr", "UKR")
        assertEquals(ukrainian, SpeechLanguage.choose(Locale.forLanguageTag("uk"), listOf(ukrainian), emptyList(), Locale.US))
    }
}
