package familyhub.app.ui.family

import android.os.LocaleList
import familyhub.app.ui.AppFormat
import org.junit.Assert.assertEquals
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import java.time.Duration
import java.time.Instant
import java.util.Locale

/** The relative times, and the language the app resolves its texts to. */
@RunWith(RobolectricTestRunner::class)
class AppFormatAndLanguageTest {
    private val now = Instant.parse("2026-12-12T12:00:00Z")
    private val tags = listOf("en", "uk", "pt-BR", "zh-Hans", "zh-Hant")

    @Test
    fun aTimeWithinAMinuteIsNowInBothDirections() {
        for (seconds in listOf(-59L, -1L, 0L, 1L, 59L)) {
            assertEquals("now", AppFormat.relative(now.plusSeconds(seconds), now, Locale.ENGLISH))
        }
    }

    @Test
    fun theLargestUnitThatFitsNamesTheTime() {
        assertEquals("in 20 hr.", AppFormat.relative(now.plus(Duration.ofHours(20)), now, Locale.ENGLISH))
        assertEquals("5 min. ago", AppFormat.relative(now.minus(Duration.ofMinutes(5)), now, Locale.ENGLISH))
        assertEquals("in 3 days", AppFormat.relative(now.plus(Duration.ofDays(3)), now, Locale.ENGLISH))
    }

    @Test
    fun theLanguageIsOneTheAppHas() {
        assertEquals("uk", AppLanguage.resolve(tags, LocaleList.forLanguageTags("uk-UA")).toLanguageTag())
        assertEquals("pt-BR", AppLanguage.resolve(tags, LocaleList.forLanguageTags("pt-BR")).toLanguageTag())
        assertEquals("zh-Hant", AppLanguage.resolve(tags, LocaleList.forLanguageTags("zh-Hant-TW")).toLanguageTag())
    }

    @Test
    fun aSystemLanguageTheAppLacksFallsToTheNextOneOrEnglish() {
        // No Russian folder: never named as the app's language.
        assertEquals("en", AppLanguage.resolve(tags, LocaleList.forLanguageTags("ru-RU")).toLanguageTag())
        assertEquals("en", AppLanguage.resolve(tags, LocaleList.forLanguageTags("cs-CZ")).toLanguageTag())
        assertEquals("uk", AppLanguage.resolve(tags, LocaleList.forLanguageTags("ru-RU,uk-UA")).toLanguageTag())
    }
}
