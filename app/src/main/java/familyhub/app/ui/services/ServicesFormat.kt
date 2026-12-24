package familyhub.app.ui.services

import android.icu.text.DateFormat
import android.icu.text.RelativeDateTimeFormatter
import android.icu.util.LocaleData
import android.icu.util.ULocale
import familyhub.app.ui.AppFormat
import java.time.Duration
import java.time.Instant
import java.time.ZoneId
import java.time.temporal.ChronoUnit
import java.util.Date
import java.util.Locale

/**
 * Names, dates and times in the app's language, as the web's `lib/format.ts` writes them (`ServicesFormat` of
 * `fh:ios/FamilyHub/UI/Services/ServicesFormat.swift`, family-hub v1.11.0).
 */
object ServicesFormat {
    /** A name in the language's quotation marks: “School” in English, «School» in Ukrainian (the web's `quote`). */
    fun quote(text: String, language: String): String {
        val data = LocaleData.getInstance(ULocale.forLanguageTag(language))
        val open = data.getDelimiter(LocaleData.QUOTATION_START).ifEmpty { "“" }
        val close = data.getDelimiter(LocaleData.QUOTATION_END).ifEmpty { "”" }
        return open + text + close
    }

    /** A day and month, with the year only when it is not this year's ("3 December", "3 December 2025"). */
    fun date(time: Instant, now: Instant = Instant.now(), locale: Locale, zone: ZoneId = ZoneId.systemDefault()): String {
        val sameYear = time.atZone(zone).year == now.atZone(zone).year
        val format = DateFormat.getInstanceForSkeleton(if (sameYear) "MMMMd" else "yMMMMd", ULocale.forLocale(locale))
        format.timeZone = android.icu.util.TimeZone.getTimeZone(zone.id)
        return format.format(Date.from(time))
    }

    /**
     * "now", "2 min. ago", "yesterday", "in 20 hr." within 7 days, then the date (the web's `fmtRelative`).
     */
    fun relative(time: Instant, now: Instant = Instant.now(), locale: Locale, zone: ZoneId = ZoneId.systemDefault()): String {
        val away = Duration.between(now, time).abs()
        if (away >= Duration.ofDays(WEEK_DAYS)) return date(time, now, locale, zone)
        if (away >= Duration.ofHours(DAY_HOURS)) {
            // Whole days between the two calendar days: "yesterday" and "tomorrow" are named.
            val days = ChronoUnit.DAYS.between(now.atZone(zone).toLocalDate(), time.atZone(zone).toLocalDate())
            val formatter = RelativeDateTimeFormatter.getInstance(ULocale.forLocale(locale))
            return when (days) {
                -1L -> formatter.format(RelativeDateTimeFormatter.Direction.LAST, RelativeDateTimeFormatter.AbsoluteUnit.DAY)
                1L -> formatter.format(RelativeDateTimeFormatter.Direction.NEXT, RelativeDateTimeFormatter.AbsoluteUnit.DAY)
                else -> AppFormat.relative(time, now, locale)
            }
        }
        return AppFormat.relative(time, now, locale)
    }

    private const val WEEK_DAYS = 7L
    private const val DAY_HOURS = 24L
}
