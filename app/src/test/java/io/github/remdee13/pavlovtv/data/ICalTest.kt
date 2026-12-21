package io.github.remdee13.pavlovtv.data

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import java.time.LocalDate
import java.time.LocalTime
import java.time.ZoneId

class ICalTest {
    private val bangkok = ZoneId.of("Asia/Bangkok")

    private fun calendar(vararg events: String) =
        "BEGIN:VCALENDAR\r\nVERSION:2.0\r\nX-WR-CALNAME:Home\r\n" + events.joinToString("") + "END:VCALENDAR\r\n"

    private fun event(vararg lines: String) = "BEGIN:VEVENT\r\n" + lines.joinToString("") { "$it\r\n" } + "END:VEVENT\r\n"

    private fun items(text: String, from: String, to: String) =
        ICal.expand(ICal.parse(text, bangkok).events, LocalDate.parse(from), LocalDate.parse(to), bangkok)

    @Test
    fun readsNameFoldedTitleAndUtcTime() {
        val parsed = ICal.parse(
            calendar(
                event(
                    "UID:1",
                    "SUMMARY:Dentist\\, then",
                    "  lunch",
                    "DTSTART:20261222T080000Z",
                    "DTEND:20261222T090000Z",
                    "BEGIN:VALARM",
                    "TRIGGER:-PT15M",
                    "DESCRIPTION:Alarm",
                    "END:VALARM",
                ),
            ),
            bangkok,
        )
        assertEquals("Home", parsed.name)
        val item = ICal.expand(parsed.events, LocalDate.parse("2026-12-22"), LocalDate.parse("2026-12-22"), bangkok).single()
        assertEquals("Dentist, then lunch", item.title)
        assertEquals(LocalTime.of(15, 0), item.start.toLocalTime())
        assertEquals(LocalTime.of(16, 0), item.end.toLocalTime())
    }

    @Test
    fun allDayEndIsExclusive() {
        val text = calendar(event("UID:2", "SUMMARY:Trip", "DTSTART;VALUE=DATE:20261224", "DTEND;VALUE=DATE:20261227"))
        val item = items(text, "2026-12-01", "2026-12-31").single()
        assertTrue(item.allDay)
        assertEquals(LocalDate.parse("2026-12-24"), item.firstDay)
        assertEquals(LocalDate.parse("2026-12-26"), item.lastDay)
        assertTrue(item.isOn(LocalDate.parse("2026-12-25")))
        assertTrue(!item.isOn(LocalDate.parse("2026-12-27")))
    }

    @Test
    fun weeklyWithExdateAndEditedOccurrence() {
        val text = calendar(
            event(
                "UID:w",
                "SUMMARY:Gym",
                "DTSTART;TZID=Asia/Bangkok:20261201T180000",
                "DTEND;TZID=Asia/Bangkok:20261201T190000",
                "RRULE:FREQ=WEEKLY;BYDAY=TU,TH",
                "EXDATE;TZID=Asia/Bangkok:20261203T180000",
            ),
            event(
                "UID:w",
                "RECURRENCE-ID;TZID=Asia/Bangkok:20261208T180000",
                "SUMMARY:Gym (late)",
                "DTSTART;TZID=Asia/Bangkok:20261208T200000",
                "DTEND;TZID=Asia/Bangkok:20261208T210000",
            ),
        )
        val got = items(text, "2026-12-01", "2026-12-10").map { it.firstDay.toString() + " " + it.start.toLocalTime() + " " + it.title }
        assertEquals(
            listOf("2026-12-01 18:00 Gym", "2026-12-08 20:00 Gym (late)", "2026-12-10 18:00 Gym"),
            got,
        )
    }

    @Test
    fun yearlyBirthdayStartedLongAgo() {
        val text = calendar(event("UID:b", "SUMMARY:Mom", "DTSTART;VALUE=DATE:19650317", "RRULE:FREQ=YEARLY"))
        val got = items(text, "2027-03-01", "2027-03-31").single()
        assertEquals(LocalDate.parse("2027-03-17"), got.firstDay)
    }

    @Test
    fun monthlyLastFridayCountAndUntil() {
        val last = calendar(event("UID:m", "SUMMARY:Report", "DTSTART:20260130T100000", "RRULE:FREQ=MONTHLY;BYDAY=-1FR;COUNT=3"))
        assertEquals(
            listOf("2026-01-30", "2026-02-27", "2026-03-27"),
            items(last, "2026-01-01", "2026-12-31").map { it.firstDay.toString() },
        )
        val until = calendar(event("UID:u", "SUMMARY:Daily", "DTSTART:20261220T090000Z", "RRULE:FREQ=DAILY;UNTIL=20261222T090000Z"))
        assertEquals(3, items(until, "2026-12-01", "2026-12-31").size)
    }

    @Test
    fun lastWorkdayOfMonthBySetPos() {
        val text = calendar(
            event("UID:s", "SUMMARY:Pay", "DTSTART;VALUE=DATE:20260130", "RRULE:FREQ=MONTHLY;BYDAY=MO,TU,WE,TH,FR;BYSETPOS=-1"),
        )
        // May 2026 ends on a Sunday: the last workday is Friday the 29th.
        assertEquals(LocalDate.parse("2026-05-29"), items(text, "2026-05-01", "2026-05-31").single().firstDay)
    }

    @Test
    fun monthlyOn31stSkipsShortMonths() {
        val text = calendar(event("UID:31", "SUMMARY:Rent", "DTSTART;VALUE=DATE:20260131", "RRULE:FREQ=MONTHLY"))
        assertEquals(
            listOf("2026-01-31", "2026-03-31"),
            items(text, "2026-01-01", "2026-04-15").map { it.firstDay.toString() },
        )
    }

    @Test
    fun cancelledAndBrokenEventsAreSkipped() {
        val text = calendar(
            event("UID:c", "STATUS:CANCELLED", "SUMMARY:Off", "DTSTART:20261222T100000"),
            event("UID:x", "SUMMARY:No start"),
            event("UID:ok", "SUMMARY:Fine", "DTSTART:20261222T100000", "DURATION:PT90M"),
        )
        val got = items(text, "2026-12-22", "2026-12-22").single()
        assertEquals("Fine", got.title)
        assertEquals(LocalTime.of(11, 30), got.end.toLocalTime())
    }

    @Test
    fun windowsAndMozillaZoneNames() {
        assertEquals(ZoneId.of("Europe/Moscow"), ICal.zoneOf("Russian Standard Time"))
        assertEquals(ZoneId.of("Europe/Berlin"), ICal.zoneOf("/mozilla.org/20050126_1/Europe/Berlin"))
    }

    @Test
    fun oldRulesJumpToTheRangeWithoutLosingTheirRhythm() {
        // Every third day since 2000: the days in December 2026 must keep the same step.
        val daily = calendar(event("UID:d3", "SUMMARY:Pills", "DTSTART:20000101T080000", "RRULE:FREQ=DAILY;INTERVAL=3"))
        val start = LocalDate.parse("2000-01-01")
        val expected = (0L..31L).map { LocalDate.parse("2026-12-01").plusDays(it) }
            .filter { !it.isAfter(LocalDate.parse("2026-12-31")) && java.time.temporal.ChronoUnit.DAYS.between(start, it) % 3 == 0L }
        assertEquals(expected, items(daily, "2026-12-01", "2026-12-31").map { it.firstDay })

        // Every other week on Monday and Friday since 2015.
        val weekly = calendar(event("UID:w2", "SUMMARY:Cleaning", "DTSTART:20150105T100000", "RRULE:FREQ=WEEKLY;INTERVAL=2;BYDAY=MO,FR"))
        val monday = LocalDate.parse("2015-01-05")
        val weeks = (0L..31L).map { LocalDate.parse("2026-12-01").plusDays(it) }
            .filter { !it.isAfter(LocalDate.parse("2026-12-31")) }
            .filter { it.dayOfWeek == java.time.DayOfWeek.MONDAY || it.dayOfWeek == java.time.DayOfWeek.FRIDAY }
            .filter { java.time.temporal.ChronoUnit.WEEKS.between(monday, it.with(java.time.DayOfWeek.MONDAY)) % 2 == 0L }
        assertEquals(weeks, items(weekly, "2026-12-01", "2026-12-31").map { it.firstDay })

        // Every fifth month on the 10th since January 2001: 2026-11-10 (310 months later) and not December.
        val monthly = calendar(event("UID:m5", "SUMMARY:Filter", "DTSTART;VALUE=DATE:20010110", "RRULE:FREQ=MONTHLY;INTERVAL=5"))
        assertEquals(listOf(LocalDate.parse("2026-11-10")), items(monthly, "2026-11-01", "2026-12-31").map { it.firstDay })
    }

    @Test
    fun cancelledOccurrenceLeavesAGap() {
        val text = calendar(
            event("UID:c1", "SUMMARY:Standup", "DTSTART;TZID=Asia/Bangkok:20261221T100000", "DURATION:PT15M", "RRULE:FREQ=DAILY;COUNT=3"),
            event("UID:c1", "RECURRENCE-ID;TZID=Asia/Bangkok:20261222T100000", "STATUS:CANCELLED", "SUMMARY:Standup", "DTSTART;TZID=Asia/Bangkok:20261222T100000"),
        )
        assertEquals(listOf("2026-12-21", "2026-12-23"), items(text, "2026-12-20", "2026-12-31").map { it.firstDay.toString() })
    }

    @Test
    fun weekStartDecidesWhichWeeksCount() {
        val text = calendar(event("UID:k", "SUMMARY:Club", "DTSTART;VALUE=DATE:20260104", "RRULE:FREQ=WEEKLY;INTERVAL=2;WKST=SU;BYDAY=SU,WE"))
        assertEquals(
            listOf("2026-01-04", "2026-01-07", "2026-01-18", "2026-01-21"),
            items(text, "2026-01-01", "2026-01-24").map { it.firstDay.toString() },
        )
    }

    @Test
    fun untilIsAMomentNotADay() {
        // UNTIL 00:00 UTC on the 10th is 03:00 in Moscow: the 18:00 meeting that day is past it.
        val text = calendar(
            event("UID:u2", "SUMMARY:Course", "DTSTART;TZID=Europe/Moscow:20260105T180000", "RRULE:FREQ=DAILY;UNTIL=20260110T000000Z"),
        )
        assertEquals((5..9).map { "2026-01-%02d".format(it) }, items(text, "2026-01-01", "2026-01-31").map { it.firstDay.toString() })
    }

    @Test
    fun absurdValuesDropOnlyTheirOwnEvent() {
        val text = calendar(
            event("UID:a1", "SUMMARY:Forever", "DTSTART:20261222T100000", "DURATION:PT9999999999999999H"),
            event("UID:a2", "SUMMARY:Far", "DTSTART;VALUE=DATE:20261222", "RRULE:FREQ=YEARLY;INTERVAL=1000000000"),
            event("UID:a3", "SUMMARY:Huge", "DTSTART;VALUE=DATE:20261222", "DURATION:P99999999999999D"),
            event("UID:a4", "SUMMARY:Back", "DTSTART:20261222T100000", "DURATION:-P9D"),
            event("UID:ok", "SUMMARY:Lunch", "DTSTART:20261222T120000", "DURATION:PT1H"),
        )
        val titles = items(text, "2026-12-01", "2026-12-31").map { it.title }
        assertTrue("Lunch" in titles)
        assertTrue("Far" in titles)
    }

    @Test
    fun allDayStaysOnItsDayWhenSummerTimeStartsAtMidnight() {
        // Chile moves its clocks at midnight: 6 September 2026 starts at 01:00.
        val santiago = ZoneId.of("America/Santiago")
        val text = calendar(event("UID:s1", "SUMMARY:Birthday", "DTSTART;VALUE=DATE:20260906"))
        val item = ICal.expand(ICal.parse(text, santiago).events, LocalDate.parse("2026-09-01"), LocalDate.parse("2026-09-30"), santiago).single()
        assertEquals(LocalDate.parse("2026-09-06"), item.lastDay)
    }

    @Test
    fun longFoldedValuesAreCheap() {
        // A 2 MB description folded into 75-character lines: skipped, and fast.
        val folds = "DESCRIPTION:start\r\n" + " ".plus("x".repeat(74)).plus("\r\n").repeat(28_000)
        val text = "BEGIN:VCALENDAR\r\nBEGIN:VEVENT\r\nUID:f\r\nSUMMARY:Big\r\n" + folds +
            "DTSTART:20261222T100000\r\nEND:VEVENT\r\nEND:VCALENDAR\r\n"
        val began = System.nanoTime()
        val parsed = ICal.parse(text, bangkok)
        assertTrue((System.nanoTime() - began) / 1_000_000 < 2_000)
        assertEquals("Big", parsed.events.single().title)
    }

    @Test
    fun multiDayEventStartedBeforeRangeStillShows() {
        val text = calendar(
            event("UID:v", "SUMMARY:Holiday trip", "DTSTART;VALUE=DATE:20261120", "DTEND;VALUE=DATE:20261205", "RRULE:FREQ=YEARLY"),
        )
        assertEquals(LocalDate.parse("2026-11-20"), items(text, "2026-12-01", "2026-12-31").single().firstDay)
    }
}
