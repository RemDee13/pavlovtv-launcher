package io.github.remdee13.pavlovtv.data

import java.time.ZonedDateTime

/**
 * Which events to remind of now: timed ones (not all-day, not holidays) that start within
 * [minutesBefore] minutes and were not shown yet. Remembers what was really shown ([markShown]),
 * so each event comes up once even though the check runs every half minute.
 */
class Reminders {
    private val shown = LinkedHashSet<String>()

    fun due(items: List<CalendarItem>, now: ZonedDateTime, minutesBefore: Int): List<CalendarItem> =
        items.filter { item ->
            !item.allDay && !item.holiday &&
                item.start.isAfter(now) &&
                !now.isBefore(item.start.minusMinutes(minutesBefore.toLong())) &&
                key(item) !in shown
        }

    /** Called once the card is on screen: a card that could not be drawn is tried again next time. */
    fun markShown(items: List<CalendarItem>) {
        items.forEach { shown += key(it) }
        // Only the last day or so matters; keep the memory small for a TV that never restarts.
        while (shown.size > MAX_SHOWN) shown.remove(shown.first())
    }

    private fun key(item: CalendarItem) = "${item.source}|${item.title}|${item.start.toEpochSecond()}"

    companion object {
        val CHOICES = listOf(5, 10, 15, 30, 60)
        private const val MAX_SHOWN = 200
    }
}
