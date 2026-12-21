package familyhub.app.ui

import android.icu.text.DisplayContext
import android.icu.text.MeasureFormat
import android.icu.text.RelativeDateTimeFormatter
import android.icu.text.RelativeDateTimeFormatter.Direction
import android.icu.text.RelativeDateTimeFormatter.RelativeUnit
import android.icu.util.Measure
import android.icu.util.MeasureUnit
import android.icu.util.ULocale
import java.text.DateFormat
import java.time.Duration
import java.time.Instant
import java.util.Date
import java.util.Locale

/**
 * Dates and times as the people read them, in the app's language (`AppFormat` of
 * `fh:ios/FamilyHub/UI/Common/Formatting.swift`, family-hub v1.11.0). The platform's own formatters (ICU), so the
 * words, the order and the digits are the language's.
 */
object AppFormat {
    /** "in 20 hr", "2 min ago": the unit is the largest one that fits at least once, as Foundation picks it. */
    fun relative(time: Instant, now: Instant, locale: Locale): String {
        val formatter = RelativeDateTimeFormatter.getInstance(
            ULocale.forLocale(locale),
            null,
            RelativeDateTimeFormatter.Style.SHORT,
            DisplayContext.CAPITALIZATION_NONE,
        )
        val seconds = Duration.between(now, time).seconds
        val direction = if (seconds < 0) Direction.LAST else Direction.NEXT
        val away = Math.abs(seconds)
        val (count, unit) = when {
            away < MINUTE -> return formatter.format(Direction.PLAIN, RelativeDateTimeFormatter.AbsoluteUnit.NOW)
            away < HOUR -> away / MINUTE to RelativeUnit.MINUTES
            away < DAY -> away / HOUR to RelativeUnit.HOURS
            away < WEEK -> away / DAY to RelativeUnit.DAYS
            away < MONTH -> away / WEEK to RelativeUnit.WEEKS
            away < YEAR -> away / MONTH to RelativeUnit.MONTHS
            else -> away / YEAR to RelativeUnit.YEARS
        }
        return formatter.format(count.toDouble(), direction, unit)
    }

    /** «Dec 10, 2026». */
    fun day(time: Instant, locale: Locale): String =
        DateFormat.getDateInstance(DateFormat.MEDIUM, locale).format(Date.from(time))

    /** «4:30 PM». */
    fun time(time: Instant, locale: Locale): String =
        DateFormat.getTimeInstance(DateFormat.SHORT, locale).format(Date.from(time))

    /** «Dec 10, 2026, 4:30 PM». */
    fun dateTime(time: Instant, locale: Locale): String =
        DateFormat.getDateTimeInstance(DateFormat.MEDIUM, DateFormat.SHORT, locale).format(Date.from(time))

    /** «23 hr 59 min»: the time left, in hours and minutes; never less than a minute (`AppFormat.duration`). */
    fun duration(seconds: Long, locale: Locale): String {
        val minutes = Math.max(MINUTE, seconds).let { (it + MINUTE - 1) / MINUTE }
        val hours = minutes / 60
        val parts = buildList {
            if (hours > 0) add(Measure(hours, MeasureUnit.HOUR))
            if (minutes % 60 > 0 || hours == 0L) add(Measure(minutes % 60, MeasureUnit.MINUTE))
        }
        return MeasureFormat.getInstance(ULocale.forLocale(locale), MeasureFormat.FormatWidth.SHORT)
            .formatMeasures(*parts.toTypedArray())
    }

    /** «1:42»: minutes and seconds left. */
    fun countdown(seconds: Long, locale: Locale): String =
        String.format(locale, "%d:%02d", seconds / MINUTE, seconds % MINUTE)

    /** A joined subtitle: the parts that exist, with the web's middle dot. */
    fun join(vararg parts: String?): String = parts.filterNotNull().filter { it.isNotEmpty() }.joinToString(" · ")

    private const val MINUTE = 60L
    private const val HOUR = 60 * MINUTE
    private const val DAY = 24 * HOUR
    private const val WEEK = 7 * DAY
    private const val MONTH = 30 * DAY
    private const val YEAR = 365 * DAY
}
