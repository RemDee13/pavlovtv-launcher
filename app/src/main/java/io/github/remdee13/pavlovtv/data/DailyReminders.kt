package io.github.remdee13.pavlovtv.data

import kotlinx.serialization.Serializable
import java.time.LocalDate
import java.time.LocalDateTime
import java.time.LocalTime
import java.time.ZoneId
import java.time.format.DateTimeFormatter
import java.util.Locale

/**
 * "Pills at 21:00": a card over any app at the same time every day.
 * [minute] counts from midnight; [since] is when it was set, so one set for a time that has just
 * passed waits for tomorrow instead of coming up at once.
 */
@Serializable
data class DailyReminder(
    val id: Long,
    val text: String,
    val minute: Int,
    val on: Boolean = true,
    val since: Long = 0L,
)

/** Kept in the settings with the notes, so a settings backup carries them too. */
object DailyReminders {
    const val MAX = 20
    const val MAX_LENGTH = 120
    const val DAY = 24 * 60
    /** A TV switched on a little late still gets the morning's card. */
    const val WINDOW_MINUTES = 15
    private val SPACES = Regex("\\s+")
    private val TIME = Regex("""^\s*(\d{1,2})[:.h](\d{2})\s*$""")

    fun add(list: List<DailyReminder>, text: String, minute: Int, now: Long = System.currentTimeMillis()): List<DailyReminder> {
        val clean = clean(text)
        if (clean.isEmpty() || list.size >= MAX) return list
        val id = maxOf(now, (list.maxOfOrNull { it.id } ?: 0L) + 1)
        return (list + DailyReminder(id, clean, wrap(minute), since = now)).sortedBy { it.minute }
    }

    fun edit(list: List<DailyReminder>, id: Long, text: String, minute: Int, on: Boolean, now: Long = System.currentTimeMillis()): List<DailyReminder> {
        val clean = clean(text)
        if (clean.isEmpty()) return list
        return list.map { if (it.id == id) it.copy(text = clean, minute = wrap(minute), on = on, since = now) else it }.sortedBy { it.minute }
    }

    fun toggle(list: List<DailyReminder>, id: Long, now: Long = System.currentTimeMillis()): List<DailyReminder> =
        list.map { if (it.id == id) it.copy(on = !it.on, since = now) else it }

    fun remove(list: List<DailyReminder>, id: Long): List<DailyReminder> = list.filterNot { it.id == id }

    /**
     * The reminders to show now: their time came within the last [WINDOW_MINUTES], after they were
     * set, and they were not shown for that day yet ([key] in [shown]).
     */
    fun due(list: List<DailyReminder>, now: LocalDateTime, zone: ZoneId, shown: Set<String>): List<DailyReminder> {
        val minuteNow = now.hour * 60 + now.minute
        return list.filter { r ->
            if (!r.on) return@filter false
            val late = (minuteNow - r.minute + DAY) % DAY
            if (late >= WINDOW_MINUTES) return@filter false
            val day = occurrenceDay(r, now)
            val at = day.atTime(r.minute / 60, r.minute % 60).atZone(zone).toInstant().toEpochMilli()
            // A minute of slack: set at 8:59:30 for 9:00 still rings at 9:00.
            at >= r.since - 60_000L && key(r, day) !in shown
        }
    }

    /** The day whose time this is: 23:55 seen at 00:05 belongs to yesterday. */
    fun occurrenceDay(r: DailyReminder, now: LocalDateTime): LocalDate =
        if (now.hour * 60 + now.minute < r.minute) now.toLocalDate().minusDays(1) else now.toLocalDate()

    /** With the time in it: moved to later the same day, it comes up again at the new time. */
    fun key(r: DailyReminder, day: LocalDate) = "${r.id}|${r.minute}|$day"

    /** "21:30" or "9:30 PM". */
    fun clock(minute: Int, use24h: Boolean, locale: Locale): String =
        LocalTime.of(wrap(minute) / 60, wrap(minute) % 60).format(DateTimeFormatter.ofPattern(if (use24h) "HH:mm" else "h:mm a", locale))

    /** "21:30" as the phone's time field sends it; also "9.30" and "9h30". */
    fun parseTime(text: String): Int? {
        val m = TIME.matchEntire(text) ?: return null
        val h = m.groupValues[1].toInt()
        val min = m.groupValues[2].toInt()
        if (h > 23 || min > 59) return null
        return h * 60 + min
    }

    /** The next full hour, the first guess for a new reminder. */
    fun nextHour(now: LocalTime): Int = (now.hour + 1) % 24 * 60

    fun wrap(minute: Int): Int = ((minute % DAY) + DAY) % DAY

    private fun clean(text: String) = text.replace(SPACES, " ").trim().take(MAX_LENGTH)
}
