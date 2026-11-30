package app.yuliang.core.calendar

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import java.time.Clock
import java.time.Instant
import java.time.LocalDate
import java.time.YearMonth
import java.time.ZoneOffset

class CalendarTest {

    @Test
    fun l08_monthlyAnchor31ClampsInShortMonthsWithoutDrift() {
        assertEquals("2027-01-31", OccurrenceCalendar.occurrenceDate("2027-01-31", 1, 0))
        assertEquals("2027-02-28", OccurrenceCalendar.occurrenceDate("2027-01-31", 1, 1))
        assertEquals("2027-03-31", OccurrenceCalendar.occurrenceDate("2027-01-31", 1, 2))
        assertEquals("2027-04-30", OccurrenceCalendar.occurrenceDate("2027-01-31", 1, 3))
    }

    @Test
    fun l09_leapDayAnnualAndEightMonthIntervalsPreserveAnchor() {
        assertEquals("2028-02-29", OccurrenceCalendar.occurrenceDate("2028-02-29", 12, 0))
        assertEquals("2029-02-28", OccurrenceCalendar.occurrenceDate("2028-02-29", 12, 1))
        assertEquals("2032-02-29", OccurrenceCalendar.occurrenceDate("2028-02-29", 12, 4))

        assertEquals("2026-10-31", OccurrenceCalendar.occurrenceDate("2026-10-31", 8, 0))
        assertEquals("2027-06-30", OccurrenceCalendar.occurrenceDate("2026-10-31", 8, 1))
        assertEquals("2028-02-29", OccurrenceCalendar.occurrenceDate("2026-10-31", 8, 2))
        assertEquals("2028-10-31", OccurrenceCalendar.occurrenceDate("2026-10-31", 8, 3))
    }

    @Test
    fun l10_todayUsesFixedLedgerTimeZoneAcrossMidnight() {
        val utcClock = Clock.fixed(Instant.parse("2026-11-24T16:30:00Z"), ZoneOffset.UTC)
        assertEquals("2026-11-25", LedgerDate.todayIso("Asia/Shanghai", utcClock))
        assertEquals("2026-11-25", LedgerDate.todayIso("Asia/Hong_Kong", utcClock))
        assertTrue(LedgerDate.isValid("2028-02-29"))
        assertFalse(LedgerDate.isValid("2027-02-29"))
        assertFalse(LedgerDate.isValid("2026-04-31"))
    }

    @Test
    fun customAccountingPeriodSupportsPayday20AndMonthEnd() {
        val w1 = AccountingPeriod.forDate(LocalDate.of(2026, 11, 19), startDay = 20)
        assertEquals(YearMonth.of(2026, 10), w1.anchorMonth)
        assertEquals("2026-10-20", w1.startIso)
        assertEquals("2026-11-19", w1.endIso)
        assertEquals(31, w1.totalDays)
        assertEquals(1, w1.daysRemainingInclusive(LocalDate.of(2026, 11, 19)))

        val w2 = AccountingPeriod.forDate(LocalDate.of(2026, 11, 20), startDay = 20)
        assertEquals(YearMonth.of(2026, 11), w2.anchorMonth)
        assertEquals("2026-11-20", w2.startIso)
        assertEquals("2026-12-19", w2.endIso)
        assertEquals(30, w2.totalDays)

        val w30 = AccountingPeriod.forAnchorMonth(YearMonth.of(2026, 2), startDay = 30)
        assertEquals("2026-02-28", w30.startIso)
        assertEquals("2026-03-29", w30.endIso)

        val wEnd = AccountingPeriod.forAnchorMonth(YearMonth.of(2026, 2), startDay = 0)
        assertEquals("2026-02-28", wEnd.startIso)
        assertEquals("2026-03-30", wEnd.endIso)
    }

    @Test
    fun l10_leapYearCustomPeriodAndTimeZoneInvariance() {
        val leap30 = AccountingPeriod.forAnchorMonth(YearMonth.of(2028, 2), startDay = 30)
        assertEquals("2028-02-29", leap30.startIso)
        assertEquals("2028-03-29", leap30.endIso)

        val leapEnd = AccountingPeriod.forAnchorMonth(YearMonth.of(2028, 2), startDay = 0)
        assertEquals("2028-02-29", leapEnd.startIso)
        assertEquals("2028-03-30", leapEnd.endIso)

        val originalZone = java.util.TimeZone.getDefault()
        try {
            java.util.TimeZone.setDefault(java.util.TimeZone.getTimeZone("America/Los_Angeles"))
            val utcClock = Clock.fixed(Instant.parse("2026-11-24T16:30:00Z"), ZoneOffset.UTC)
            assertEquals("2026-11-25", LedgerDate.todayIso("Asia/Shanghai", utcClock))
            assertEquals("2026-11-24", LedgerDate.format(LedgerDate.parse("2026-11-24")))
        } finally {
            java.util.TimeZone.setDefault(originalZone)
        }
    }
}
