package io.github.natank25.ui

import io.github.natank25.MyMessageBundle
import java.time.Clock
import java.time.Duration
import java.time.Instant
import java.time.LocalDate
import java.time.ZoneId
import java.time.format.DateTimeFormatter
import java.time.format.FormatStyle
import java.time.temporal.ChronoUnit
import java.util.Locale

/**
 * Dates and times for display, in [locale]'s format (from CLDR skeletons, so the order and separators follow
 * the locale) but with an explicit 12- or 24-hour clock. Get the configured one from [DateFormats.texts].
 */
class DateTexts(
    val locale: Locale,
    val use24Hour: Boolean,
    private val clock: Clock = Clock.systemDefaultZone(),
) {
    private val zone: ZoneId get() = clock.zone
    private val dateFormat = DateTimeFormatter.ofLocalizedDate(FormatStyle.MEDIUM).withLocale(locale)
    private val timeFormat = DateTimeFormatter.ofLocalizedPattern(if (use24Hour) "Hm" else "hm").withLocale(locale)
    private val dateTimeFormat = DateTimeFormatter.ofLocalizedPattern(if (use24Hour) "yMMMdHm" else "yMMMdhm").withLocale(locale)

    /** "Dec 10, 2026" */
    fun date(instant: Instant): String = dateFormat.format(instant.atZone(zone))

    /** "Dec 10, 2026", for a day without a time (project date fields). */
    fun date(date: LocalDate): String = dateFormat.format(date)

    /** "14:05" or "2:05 PM" */
    fun time(instant: Instant): String = timeFormat.format(instant.atZone(zone))

    /** "Dec 10, 2026, 14:05" */
    fun dateTime(instant: Instant): String = dateTimeFormat.format(instant.atZone(zone))

    /** "today", "yesterday", or the date. */
    fun prettyDate(instant: Instant): String = when (daysAgo(instant)) {
        0L -> MyMessageBundle.message("date.today")
        1L -> MyMessageBundle.message("date.yesterday")
        else -> date(instant)
    }

    /** "just now", "5 minutes ago", "today at 14:05", "yesterday at 09:30", or the date and time. */
    fun prettyDateTime(instant: Instant): String {
        val ago = Duration.between(instant, clock.instant())
        return when {
            !ago.isNegative && ago < Duration.ofMinutes(1) -> MyMessageBundle.message("date.just.now")
            !ago.isNegative && ago < Duration.ofHours(1) -> MyMessageBundle.message("date.minutes.ago", ago.toMinutes())
            daysAgo(instant) == 0L -> MyMessageBundle.message("date.today.at", time(instant))
            daysAgo(instant) == 1L -> MyMessageBundle.message("date.yesterday.at", time(instant))
            else -> dateTime(instant)
        }
    }

    private fun daysAgo(instant: Instant): Long =
        ChronoUnit.DAYS.between(instant.atZone(zone).toLocalDate(), clock.instant().atZone(zone).toLocalDate())
}
