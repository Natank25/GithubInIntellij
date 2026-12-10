package io.github.natank25.ui

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.time.Clock
import java.time.Instant
import java.time.ZoneId
import java.util.Locale

class DateTextsTest {
    private val now = Instant.parse("2026-12-10T14:05:00Z")
    private val clock = Clock.fixed(now, ZoneId.of("UTC"))
    private fun texts(locale: Locale, use24Hour: Boolean) = DateTexts(locale, use24Hour, clock)

    /** CLDR puts a narrow no-break space before AM/PM; compare with plain spaces. */
    private fun String.plain() = replace(' ', ' ').replace(' ', ' ')

    @Test
    fun `US English with a 24-hour clock`() {
        val t = texts(Locale.US, use24Hour = true)
        assertEquals("14:05", t.time(now))
        assertEquals("Dec 10, 2026", t.date(now))
        assertEquals("Dec 10, 2026, 14:05", t.dateTime(now).plain())
    }

    @Test
    fun `12-hour clock and other locales`() {
        assertEquals("2:05 PM", texts(Locale.US, use24Hour = false).time(now).plain())
        assertEquals("10.12.2026", texts(Locale.GERMANY, use24Hour = true).date(now))
        assertEquals("14:05", texts(Locale.FRANCE, use24Hour = true).time(now))
        assertTrue(texts(Locale.FRANCE, use24Hour = true).dateTime(now).plain().startsWith("10 déc. 2026"))
    }

    @Test
    fun `relative dates`() {
        val t = texts(Locale.US, use24Hour = true)
        assertEquals("just now", t.prettyDateTime(now.minusSeconds(20)))
        assertEquals("1 minute ago", t.prettyDateTime(now.minusSeconds(90)))
        assertEquals("42 minutes ago", t.prettyDateTime(now.minusSeconds(42 * 60)))
        assertEquals("today at 09:30", t.prettyDateTime(Instant.parse("2026-12-10T09:30:00Z")))
        assertEquals("yesterday at 23:59", t.prettyDateTime(Instant.parse("2026-12-09T23:59:00Z")))
        assertEquals("Dec 1, 2026, 08:00", t.prettyDateTime(Instant.parse("2026-12-01T08:00:00Z")).plain())
        assertEquals("today", t.prettyDate(now))
        assertEquals("yesterday", t.prettyDate(Instant.parse("2026-12-09T01:00:00Z")))
        assertEquals("Dec 8, 2026", t.prettyDate(Instant.parse("2026-12-08T01:00:00Z")))
    }

    @Test
    fun `days follow the clock's time zone`() {
        val tokyo = DateTexts(Locale.US, true, Clock.fixed(now, ZoneId.of("Asia/Tokyo")))
        // 14:05 UTC is 23:05 in Tokyo; 16:00 UTC the day before is 01:00 Tokyo time today.
        assertEquals("today at 01:00", tokyo.prettyDateTime(Instant.parse("2026-12-09T16:00:00Z")))
    }

    @Test
    fun `system locale comes from POSIX variables`() {
        val env = mapOf("LANG" to "en_US.UTF-8", "LC_TIME" to "de_CH.UTF-8@euro")
        assertEquals(Locale.forLanguageTag("de-CH"), DateFormats.systemLocale(env::get))
        assertEquals(Locale.US, DateFormats.systemLocale(mapOf("LC_ALL" to "", "LC_TIME" to "C", "LANG" to "en_US.UTF-8")::get))
        assertNull(DateFormats.parsePosixLocale("POSIX"))
    }

    @Test
    fun `clock choice`() {
        assertEquals(true, DateFormats.parseGnomeClockFormat("'24h'\n"))
        assertEquals(false, DateFormats.parseGnomeClockFormat("'12h'"))
        assertNull(DateFormats.parseGnomeClockFormat("No such schema"))
        assertTrue(DateFormats.resolve24Hour(HourCycle.AUTO, desktop = true, Locale.US))
        assertFalse(DateFormats.resolve24Hour(HourCycle.AUTO, desktop = null, Locale.US))
        assertTrue(DateFormats.resolve24Hour(HourCycle.AUTO, desktop = null, Locale.GERMANY))
        assertFalse(DateFormats.resolve24Hour(HourCycle.H12, desktop = true, Locale.GERMANY))
        assertTrue(DateFormats.resolve24Hour(HourCycle.H24, desktop = false, Locale.US))
    }
}
