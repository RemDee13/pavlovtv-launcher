package io.github.remdee13.pavlovtv.data

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.time.LocalDate
import java.time.LocalDateTime
import java.time.LocalTime
import java.time.ZoneId
import java.util.Locale

class DailyRemindersTest {
    private val zone = ZoneId.of("Europe/Moscow")
    private fun at(day: Int, h: Int, m: Int) = LocalDateTime.of(2026, 12, day, h, m)
    private fun millis(t: LocalDateTime) = t.atZone(zone).toInstant().toEpochMilli()

    /** Set long ago, so only the time of day matters. */
    private fun reminder(minute: Int, on: Boolean = true) = DailyReminder(1, "Pills", minute, on, since = 0)

    @Test
    fun comesUpAtItsTimeAndForAQuarterOfAnHourAfter() {
        val r = listOf(reminder(21 * 60))
        assertTrue(DailyReminders.due(r, at(22, 20, 59), zone, emptySet()).isEmpty())
        assertEquals(1, DailyReminders.due(r, at(22, 21, 0), zone, emptySet()).size)
        assertEquals(1, DailyReminders.due(r, at(22, 21, 14), zone, emptySet()).size)
        assertTrue(DailyReminders.due(r, at(22, 21, 15), zone, emptySet()).isEmpty())
    }

    @Test
    fun onceADayAndNotWhenOff() {
        val r = reminder(9 * 60)
        val shown = setOf(DailyReminders.key(r, LocalDate.of(2026, 12, 22)))
        assertTrue(DailyReminders.due(listOf(r), at(22, 9, 5), zone, shown).isEmpty())
        assertEquals(1, DailyReminders.due(listOf(r), at(23, 9, 5), zone, shown).size)
        assertTrue(DailyReminders.due(listOf(reminder(9 * 60, on = false)), at(23, 9, 0), zone, emptySet()).isEmpty())
    }

    @Test
    fun lateEveningTimeSeenAfterMidnightBelongsToYesterday() {
        val r = reminder(23 * 60 + 55)
        val now = at(23, 0, 5)
        assertEquals(LocalDate.of(2026, 12, 22), DailyReminders.occurrenceDay(r, now))
        assertEquals(1, DailyReminders.due(listOf(r), now, zone, emptySet()).size)
        val shown = setOf(DailyReminders.key(r, LocalDate.of(2026, 12, 22)))
        assertTrue(DailyReminders.due(listOf(r), now, zone, shown).isEmpty())
    }

    @Test
    fun movedToLaterTheSameDayComesUpAgain() {
        val r = reminder(9 * 60)
        val shown = setOf(DailyReminders.key(r, LocalDate.of(2026, 12, 22)))
        val moved = r.copy(minute = 10 * 60)
        assertEquals(1, DailyReminders.due(listOf(moved), at(22, 10, 0), zone, shown).size)
    }

    @Test
    fun aTimeThatHasJustPassedWaitsForTomorrow() {
        val added = DailyReminders.add(emptyList(), "  Walk   the dog ", 9 * 60, now = millis(at(22, 9, 5)))
        assertEquals("Walk the dog", added.single().text)
        assertTrue(DailyReminders.due(added, at(22, 9, 6), zone, emptySet()).isEmpty())
        assertEquals(1, DailyReminders.due(added, at(23, 9, 0), zone, emptySet()).size)
        // Set half a minute before: still today.
        val soon = DailyReminders.add(emptyList(), "Tea", 9 * 60, now = millis(at(22, 8, 59)) + 30_000)
        assertEquals(1, DailyReminders.due(soon, at(22, 9, 0), zone, emptySet()).size)
    }

    @Test
    fun keptInTimeOrderAndEdited() {
        var list = DailyReminders.add(emptyList(), "Evening", 21 * 60, now = 10)
        list = DailyReminders.add(list, "Morning", 8 * 60, now = 5)
        assertEquals(listOf("Morning", "Evening"), list.map { it.text })
        assertEquals(11L, list.first().id)
        list = DailyReminders.edit(list, 10, "Night", 23 * 60, on = false, now = 20)
        assertEquals(DailyReminder(10, "Night", 23 * 60, on = false, since = 20), list.last())
        assertEquals(list, DailyReminders.add(list, "   ", 60))
        assertEquals(listOf("Morning"), DailyReminders.remove(list, 10).map { it.text })
    }

    @Test
    fun timesFromThePhone() {
        assertEquals(21 * 60 + 30, DailyReminders.parseTime("21:30"))
        assertEquals(9 * 60 + 5, DailyReminders.parseTime(" 9.05 "))
        assertNull(DailyReminders.parseTime("24:00"))
        assertNull(DailyReminders.parseTime("soon"))
        assertEquals("21:30", DailyReminders.clock(21 * 60 + 30, true, Locale.UK))
        assertEquals(0, DailyReminders.nextHour(LocalTime.of(23, 10)))
        assertEquals(DailyReminders.DAY - 60, DailyReminders.wrap(-60))
    }
}
