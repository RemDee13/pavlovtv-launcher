package io.github.remdee13.pavlovtv.data

import java.time.DayOfWeek
import java.time.Duration
import java.time.LocalDate
import java.time.LocalDateTime
import java.time.LocalTime
import java.time.YearMonth
import java.time.ZoneId
import java.time.ZoneOffset
import java.time.ZonedDateTime
import java.time.format.DateTimeFormatter
import java.time.temporal.ChronoUnit
import java.time.temporal.TemporalAdjusters

/**
 * A day or a moment on the calendar, already in the TV's time zone. [end] is exclusive: an all-day
 * item on the 24th runs from the 24th at 00:00 to the 25th at 00:00.
 */
data class CalendarItem(
    val title: String,
    val allDay: Boolean,
    val start: ZonedDateTime,
    val end: ZonedDateTime,
    val location: String = "",
    /** The calendar's name, or the country for a public holiday. */
    val source: String = "",
    val holiday: Boolean = false,
) {
    val firstDay: LocalDate get() = start.toLocalDate()

    /** The last day it touches: an event ending at midnight does not spill into the next day. */
    val lastDay: LocalDate
        get() = if (end <= start) firstDay else end.minusNanos(1).toLocalDate()

    fun isOn(day: LocalDate): Boolean = !day.isBefore(firstDay) && !day.isAfter(lastDay)
}

/** One VEVENT as written in the file: a single event, or the first of a repeating one. */
class ICalEvent(
    val uid: String,
    val title: String,
    val location: String,
    val start: ICalTime,
    /** Exclusive end, or the length when the file gives DURATION; null for neither. */
    val end: ICalTime?,
    val duration: Duration?,
    val rule: RRule?,
    val excluded: Set<ICalTime>,
    /** Set on an edited occurrence of a repeating event: the start it replaces. */
    val recurrenceId: ICalTime?,
    /** STATUS:CANCELLED: a whole series or one occurrence that no longer takes place. */
    val cancelled: Boolean = false,
)

/** A date (all day) or a date and time with its zone; floating times use the TV's zone. */
data class ICalTime(val date: LocalDate, val time: LocalTime?, val zone: ZoneId?) {
    val allDay: Boolean get() = time == null

    fun at(date: LocalDate) = copy(date = date)

    fun zoned(display: ZoneId): ZonedDateTime =
        if (time == null) date.atStartOfDay(display) else ZonedDateTime.of(date, time, zone ?: display).withZoneSameInstant(display)

    /** For matching EXDATE and RECURRENCE-ID: the same moment, whatever zone it was written in. */
    fun key(display: ZoneId): String = if (time == null) date.toString() else zoned(display).toInstant().toString()
}

/** The parts of RFC 5545 repeat rules that real calendars use. */
data class RRule(
    val freq: Freq,
    val interval: Int = 1,
    val count: Int? = null,
    val until: ICalTime? = null,
    /** Weekdays, each with an ordinal for monthly and yearly rules (2 = second, -1 = last, 0 = every). */
    val byDay: List<Pair<Int, DayOfWeek>> = emptyList(),
    val byMonthDay: List<Int> = emptyList(),
    val byMonth: List<Int> = emptyList(),
    val bySetPos: List<Int> = emptyList(),
    /** WKST: the day weeks start on, which decides which days share a week when INTERVAL > 1. */
    val weekStart: DayOfWeek = DayOfWeek.MONDAY,
) {
    enum class Freq { DAILY, WEEKLY, MONTHLY, YEARLY }
}

/**
 * Reads iCalendar files (the "secret address in iCal format" of Google Calendar, iCloud, Outlook)
 * and lays repeating events out over a range of days. Pure Kotlin, no Android, so it is tested on
 * the JVM.
 */
object ICal {
    /** Events and the calendar's own name (X-WR-CALNAME), if it has one. */
    class Parsed(val name: String?, val events: List<ICalEvent>)

    fun parse(text: String, fallbackZone: ZoneId): Parsed {
        var name: String? = null
        var calendarZone: ZoneId? = null
        val events = ArrayList<ICalEvent>()
        var props: MutableList<Property>? = null
        var depth = 0
        forEachLine(text) { line ->
            val prop = Property.parse(line) ?: return@forEachLine
            when {
                prop.name == "BEGIN" -> {
                    if (prop.value.equals("VEVENT", true) && props == null) {
                        props = ArrayList()
                        depth = 0
                    } else if (props != null) {
                        depth++ // VALARM and the like inside an event
                    }
                }
                prop.name == "END" -> {
                    if (props != null) {
                        if (depth > 0) {
                            depth--
                        } else {
                            // One broken event (a 10¹⁵-hour DURATION, a year 10⁹) never costs the others.
                            runCatching { event(props!!, calendarZone ?: fallbackZone) }.getOrNull()?.let(events::add)
                            props = null
                        }
                    }
                }
                props != null -> if (depth == 0) props!!.add(prop)
                prop.name == "X-WR-CALNAME" -> name = unescape(prop.value).trim().ifEmpty { null }
                prop.name == "X-WR-TIMEZONE" -> calendarZone = zoneOf(prop.value.trim())
            }
        }
        return Parsed(name, events)
    }

    /**
     * Every occurrence that touches [from]..[to] (inclusive days in [display]), sorted by start.
     * Edited occurrences replace the ones they stand for; cancelled ones leave a gap.
     */
    fun expand(events: List<ICalEvent>, from: LocalDate, to: LocalDate, display: ZoneId, source: String = ""): List<CalendarItem> {
        // Edited and cancelled occurrences, by the event they belong to and the start they replace.
        val edited = events.filter { it.recurrenceId != null }
            .groupBy({ it.uid }, { it.recurrenceId!!.key(display) })
            .mapValues { it.value.toSet() }
        val out = ArrayList<CalendarItem>()
        for (event in events) {
            if (event.cancelled) continue
            // An event whose dates overflow java.time is dropped alone; the rest of the calendar stays.
            runCatching {
                val rule = event.rule
                if (rule == null || event.recurrenceId != null) {
                    item(event, event.start, display, source)?.takeIf { it.overlaps(from, to) }?.let(out::add)
                    return@runCatching
                }
                val skip = event.excluded.map { it.key(display) }.toSet() + edited[event.uid].orEmpty()
                // A long event that began before the range still shows: look back by its length.
                val lookBack = lengthDays(event) + 1
                for (start in occurrences(event.start, rule, from.minusDays(lookBack), to.plusDays(1))) {
                    if (start.key(display) in skip) continue
                    item(event, start, display, source)?.takeIf { it.overlaps(from, to) }?.let(out::add)
                }
            }
        }
        out.sortWith(compareBy<CalendarItem> { it.start }.thenBy { !it.allDay })
        return out
    }

    // --- Repeat rules -------------------------------------------------------------------------

    /** Starts of a repeating event, from its first one on, that may touch [from]..[to]. */
    internal fun occurrences(first: ICalTime, rule: RRule, from: LocalDate, to: LocalDate): List<ICalTime> {
        val out = ArrayList<ICalTime>()
        var produced = 0
        val start = first.date
        // UNTIL is usually a moment in UTC: turn it into the event's own wall time.
        val untilLocal = rule.until?.let { u ->
            if (u.time == null) u.date.atTime(LocalTime.MAX)
            else ZonedDateTime.of(u.date, u.time, u.zone ?: first.zone ?: ZoneOffset.UTC)
                .withZoneSameInstant(first.zone ?: u.zone ?: ZoneOffset.UTC).toLocalDateTime()
        }
        val startTime = first.time ?: LocalTime.MIDNIGHT
        // Without COUNT nothing before the range matters: jump close to it instead of walking there
        // (a daily event since 2010 would otherwise cost thousands of steps on every screen).
        var period = if (rule.count == null) periodNear(start, rule, from) else 0L
        var steps = 0
        // Enough periods for decades of daily events; a broken rule cannot loop forever.
        while (steps++ < MAX_PERIODS) {
            val candidates = candidates(start, rule, period) ?: break
            period++
            // BYSETPOS picks within the whole period ("the last weekday of the month"); then DTSTART cuts.
            val dates = applySetPos(candidates.distinct().sorted(), rule.bySetPos).filter { !it.isBefore(start) }
            for (date in dates) {
                if (untilLocal != null && date.atTime(startTime).isAfter(untilLocal)) return out
                if (rule.count != null && produced >= rule.count) return out
                produced++
                if (date.isAfter(to)) return out
                if (!date.isBefore(from)) out += first.at(date)
                if (out.size >= MAX_OCCURRENCES) return out
            }
            // Periods start after the range: nothing more to find.
            if ((runCatching { periodStart(start, rule, period) }.getOrNull() ?: return out).isAfter(to)) return out
        }
        return out
    }

    /** The period just before the one holding [from]: earlier ones only give dates before the range. */
    private fun periodNear(start: LocalDate, rule: RRule, from: LocalDate): Long {
        if (!from.isAfter(start)) return 0
        val units = when (rule.freq) {
            RRule.Freq.DAILY -> ChronoUnit.DAYS.between(start, from)
            RRule.Freq.WEEKLY -> ChronoUnit.WEEKS.between(
                start.with(TemporalAdjusters.previousOrSame(rule.weekStart)),
                from.with(TemporalAdjusters.previousOrSame(rule.weekStart)),
            )
            RRule.Freq.MONTHLY -> ChronoUnit.MONTHS.between(start.withDayOfMonth(1), from.withDayOfMonth(1))
            RRule.Freq.YEARLY -> ChronoUnit.YEARS.between(start.withDayOfYear(1), from.withDayOfYear(1))
        }
        return (units / rule.interval - 1).coerceAtLeast(0)
    }

    private fun periodStart(start: LocalDate, rule: RRule, period: Long): LocalDate = when (rule.freq) {
        RRule.Freq.DAILY -> start.plusDays(period * rule.interval)
        RRule.Freq.WEEKLY -> start.with(TemporalAdjusters.previousOrSame(rule.weekStart)).plusWeeks(period * rule.interval)
        RRule.Freq.MONTHLY -> start.withDayOfMonth(1).plusMonths(period * rule.interval)
        RRule.Freq.YEARLY -> start.withDayOfYear(1).plusYears(period * rule.interval)
    }

    /** The dates one period of the rule offers, before COUNT and UNTIL; null past year 9999. */
    private fun candidates(start: LocalDate, rule: RRule, period: Long): List<LocalDate>? {
        val base = runCatching { periodStart(start, rule, period) }.getOrNull() ?: return null
        if (base.year > 9000) return null
        val byWeekday = rule.byDay.map { it.second }.toSet()
        return when (rule.freq) {
            RRule.Freq.DAILY -> listOf(base).filter { d ->
                (byWeekday.isEmpty() || d.dayOfWeek in byWeekday) && (rule.byMonth.isEmpty() || d.monthValue in rule.byMonth) &&
                    (rule.byMonthDay.isEmpty() || monthDayMatches(d, rule.byMonthDay))
            }
            RRule.Freq.WEEKLY -> {
                val days = if (byWeekday.isEmpty()) listOf(start.dayOfWeek) else byWeekday.toList()
                days.map { base.plusDays(((it.value - rule.weekStart.value + 7) % 7).toLong()) }
                    .filter { rule.byMonth.isEmpty() || it.monthValue in rule.byMonth }
            }
            RRule.Freq.MONTHLY -> {
                val month = YearMonth.from(base)
                if (rule.byMonth.isNotEmpty() && month.monthValue !in rule.byMonth) emptyList() else inMonth(month, start, rule)
            }
            RRule.Freq.YEARLY -> {
                val months = rule.byMonth.ifEmpty { listOf(start.monthValue) }
                months.flatMap { m -> inMonth(YearMonth.of(base.year, m), start, rule) }
            }
        }
    }

    /** Dates in one month: the listed month days, the listed weekdays, or the start's own day. */
    private fun inMonth(month: YearMonth, start: LocalDate, rule: RRule): List<LocalDate> {
        val byDays = if (rule.byMonthDay.isNotEmpty()) {
            rule.byMonthDay.mapNotNull { n ->
                val day = if (n > 0) n else month.lengthOfMonth() + n + 1
                if (day in 1..month.lengthOfMonth()) month.atDay(day) else null
            }
        } else {
            null
        }
        val byWeek = if (rule.byDay.isNotEmpty()) {
            rule.byDay.flatMap { (ordinal, weekday) ->
                val all = generateSequence(month.atDay(1).with(TemporalAdjusters.nextOrSame(weekday))) { it.plusWeeks(1) }
                    .takeWhile { it.month == month.month }.toList()
                when {
                    ordinal == 0 -> all
                    ordinal > 0 -> listOfNotNull(all.getOrNull(ordinal - 1))
                    else -> listOfNotNull(all.getOrNull(all.size + ordinal))
                }
            }
        } else {
            null
        }
        return when {
            byDays != null && byWeek != null -> byDays.filter { it in byWeek }
            byDays != null -> byDays
            byWeek != null -> byWeek
            // "Every month on the 31st" skips the shorter months, as RFC 5545 says.
            start.dayOfMonth <= month.lengthOfMonth() -> listOf(month.atDay(start.dayOfMonth))
            else -> emptyList()
        }
    }

    private fun monthDayMatches(d: LocalDate, days: List<Int>): Boolean =
        days.any { n -> if (n > 0) d.dayOfMonth == n else d.dayOfMonth == d.lengthOfMonth() + n + 1 }

    private fun applySetPos(dates: List<LocalDate>, positions: List<Int>): List<LocalDate> {
        if (positions.isEmpty() || dates.isEmpty()) return dates
        return positions.mapNotNull { p -> if (p > 0) dates.getOrNull(p - 1) else dates.getOrNull(dates.size + p) }.distinct().sorted()
    }

    private fun lengthDays(event: ICalEvent): Long {
        val end = event.end
        return when {
            event.duration != null -> event.duration.toDays()
            end != null -> ChronoUnit.DAYS.between(event.start.date, end.date)
            else -> 0
        }.coerceIn(0, 366)
    }

    private fun item(event: ICalEvent, start: ICalTime, display: ZoneId, source: String): CalendarItem? {
        val begin = start.zoned(display)
        val shift = ChronoUnit.DAYS.between(event.start.date, start.date)
        val end = when {
            // Whole days end at the next midnight: plusDays on the start would carry a DST shift along.
            event.duration != null -> if (start.allDay) start.date.plusDays(event.duration.toDays().coerceIn(1, 366)).atStartOfDay(display) else begin.plus(event.duration)
            event.end != null -> event.end.at(event.end.date.plusDays(shift)).zoned(display)
            // RFC 5545: no end means one day for a date, no length for a moment.
            start.allDay -> start.date.plusDays(1).atStartOfDay(display)
            else -> begin
        }
        return CalendarItem(event.title, start.allDay, begin, if (end.isBefore(begin)) begin else end, event.location, source)
    }

    private fun CalendarItem.overlaps(from: LocalDate, to: LocalDate) = !lastDay.isBefore(from) && !firstDay.isAfter(to)

    // --- Reading the file ---------------------------------------------------------------------

    private class Property(val name: String, val params: Map<String, String>, val value: String) {
        companion object {
            fun parse(line: String): Property? {
                // The value starts at the first colon outside quotes: TZID="a:b" is legal.
                var quoted = false
                var colon = -1
                for (i in line.indices) {
                    val c = line[i]
                    if (c == '"') quoted = !quoted
                    if (c == ':' && !quoted) {
                        colon = i
                        break
                    }
                }
                if (colon <= 0) return null
                val head = line.substring(0, colon).split(';')
                val params = head.drop(1).mapNotNull { p ->
                    val eq = p.indexOf('=')
                    if (eq <= 0) null else p.substring(0, eq).uppercase() to p.substring(eq + 1).trim('"')
                }.toMap()
                return Property(head[0].uppercase(), params, line.substring(colon + 1))
            }
        }
    }

    private fun event(props: List<Property>, zone: ZoneId): ICalEvent? {
        fun first(name: String) = props.firstOrNull { it.name == name }
        val start = first("DTSTART")?.let { time(it, zone) } ?: return null
        val excluded = props.filter { it.name == "EXDATE" }.flatMap { p ->
            p.value.split(',').mapNotNull { v -> time(Property(p.name, p.params, v.trim()), zone) }
        }.toSet()
        return ICalEvent(
            uid = first("UID")?.value?.trim().orEmpty(),
            title = first("SUMMARY")?.let { unescape(it.value).trim() }.orEmpty(),
            location = first("LOCATION")?.let { unescape(it.value).trim() }.orEmpty(),
            start = start,
            end = first("DTEND")?.let { time(it, zone) },
            duration = first("DURATION")?.let { duration(it.value.trim()) },
            rule = first("RRULE")?.let { rule(it.value, zone) },
            excluded = excluded,
            recurrenceId = first("RECURRENCE-ID")?.let { time(it, zone) },
            cancelled = first("STATUS")?.value?.trim()?.equals("CANCELLED", true) == true,
        )
    }

    private fun time(p: Property, fallback: ZoneId): ICalTime? {
        val v = p.value.trim()
        return runCatching {
            if (p.params["VALUE"].equals("DATE", true) || v.length == 8) {
                ICalTime(LocalDate.parse(v.take(8), BASIC_DATE), null, null)
            } else {
                val utc = v.endsWith("Z", ignoreCase = true)
                val dt = LocalDateTime.parse(v.trimEnd('Z', 'z').take(15), BASIC_DATE_TIME)
                val zone = when {
                    utc -> ZoneOffset.UTC
                    p.params["TZID"] != null -> zoneOf(p.params.getValue("TZID")) ?: fallback
                    else -> fallback
                }
                ICalTime(dt.toLocalDate(), dt.toLocalTime(), zone)
            }
        }.getOrNull()
    }

    private fun rule(value: String, zone: ZoneId): RRule? = runCatching {
        val parts = value.split(';').mapNotNull { p ->
            val eq = p.indexOf('=')
            if (eq <= 0) null else p.substring(0, eq).trim().uppercase() to p.substring(eq + 1).trim()
        }.toMap()
        val freq = RRule.Freq.valueOf(parts.getValue("FREQ").uppercase())
        fun ints(key: String) = parts[key]?.split(',')?.mapNotNull { it.trim().toIntOrNull() }.orEmpty()
        RRule(
            freq = freq,
            interval = parts["INTERVAL"]?.toIntOrNull()?.coerceAtLeast(1) ?: 1,
            count = parts["COUNT"]?.toIntOrNull()?.coerceAtLeast(0),
            until = parts["UNTIL"]?.let { time(Property("UNTIL", emptyMap(), it), zone) },
            byDay = parts["BYDAY"]?.split(',')?.mapNotNull { day(it.trim()) }.orEmpty(),
            byMonthDay = ints("BYMONTHDAY"),
            byMonth = ints("BYMONTH").filter { it in 1..12 },
            bySetPos = ints("BYSETPOS"),
            weekStart = parts["WKST"]?.let { day(it) }?.second ?: DayOfWeek.MONDAY,
        )
    }.getOrNull()

    private fun day(text: String): Pair<Int, DayOfWeek>? {
        if (text.length < 2) return null
        val weekday = when (text.takeLast(2).uppercase()) {
            "MO" -> DayOfWeek.MONDAY; "TU" -> DayOfWeek.TUESDAY; "WE" -> DayOfWeek.WEDNESDAY; "TH" -> DayOfWeek.THURSDAY
            "FR" -> DayOfWeek.FRIDAY; "SA" -> DayOfWeek.SATURDAY; "SU" -> DayOfWeek.SUNDAY
            else -> return null
        }
        val ordinal = text.dropLast(2).ifEmpty { "0" }.toIntOrNull() ?: return null
        return ordinal to weekday
    }

    /** P1D, PT1H30M, P2W, -PT15M (alarms, ignored elsewhere). */
    private fun duration(text: String): Duration? {
        val m = DURATION.matchEntire(text.uppercase()) ?: return null
        val (sign, weeks, days, hours, minutes, seconds) = m.destructured
        // Nine digits at most: more would overflow java.time, and nothing real lasts that long.
        fun n(v: String) = v.take(9).toLongOrNull() ?: 0
        return runCatching {
            val d = Duration.ofDays(n(weeks) * 7 + n(days)).plusHours(n(hours)).plusMinutes(n(minutes)).plusSeconds(n(seconds))
            if (sign == "-") d.negated() else d
        }.getOrNull()
    }

    /** IANA names, Mozilla's "/mozilla.org/.../Europe/Berlin" and the usual Windows names from Outlook. */
    internal fun zoneOf(id: String): ZoneId? {
        val clean = id.trim().trim('"')
        runCatching { return ZoneId.of(clean) }
        val tail = clean.split('/').takeLast(2).joinToString("/")
        runCatching { return ZoneId.of(tail) }
        return WINDOWS_ZONES[clean]?.let { runCatching { ZoneId.of(it) }.getOrNull() }
    }

    /**
     * Each logical line (folded lines joined), skipping the properties the calendar never shows:
     * descriptions, attachments and alarms can be most of a big file. Joining goes through one
     * buffer, so a long folded value costs its length once, not once per fold.
     */
    internal fun forEachLine(text: String, action: (String) -> Unit) {
        val current = StringBuilder()
        var keep = false
        var pos = 0
        val n = text.length
        while (pos < n) {
            var end = text.indexOf('\n', pos)
            if (end < 0) end = n
            var lineEnd = end
            if (lineEnd > pos && text[lineEnd - 1] == '\r') lineEnd--
            if (lineEnd > pos) {
                val c = text[pos]
                if (c == ' ' || c == '\t') {
                    if (keep && current.length < MAX_LINE) current.append(text, pos + 1, minOf(lineEnd, pos + 1 + MAX_LINE - current.length))
                } else {
                    if (keep) action(current.toString())
                    current.setLength(0)
                    keep = wanted(text, pos, lineEnd)
                    if (keep) current.append(text, pos, minOf(lineEnd, pos + MAX_LINE))
                }
            }
            pos = end + 1
        }
        if (keep) action(current.toString())
    }

    /** Whether the property starting at [from] is one the calendar reads. */
    private fun wanted(text: String, from: Int, to: Int): Boolean {
        var i = from
        while (i < to && i - from < 32 && text[i] != ';' && text[i] != ':') i++
        if (i >= to || i - from >= 32) return false
        return text.substring(from, i).uppercase() in WANTED
    }

    internal fun unescape(text: String): String {
        val sb = StringBuilder(text.length)
        var i = 0
        while (i < text.length) {
            val c = text[i]
            if (c == '\\' && i + 1 < text.length) {
                when (val n = text[i + 1]) {
                    'n', 'N' -> sb.append(' ')
                    else -> sb.append(n)
                }
                i += 2
            } else {
                sb.append(c)
                i++
            }
        }
        return sb.toString()
    }

    private val BASIC_DATE = DateTimeFormatter.ofPattern("yyyyMMdd")
    private val BASIC_DATE_TIME = DateTimeFormatter.ofPattern("yyyyMMdd'T'HHmmss")
    private val DURATION = Regex("""([+-]?)P(?:(\d+)W)?(?:(\d+)D)?(?:T(?:(\d+)H)?(?:(\d+)M)?(?:(\d+)S)?)?""")
    private const val MAX_PERIODS = 40_000L
    /** Longer titles or rules are cut: nothing on screen needs more. */
    private const val MAX_LINE = 16_384
    private val WANTED = setOf(
        "BEGIN", "END", "UID", "SUMMARY", "LOCATION", "STATUS", "DTSTART", "DTEND", "DURATION",
        "RRULE", "EXDATE", "RECURRENCE-ID", "X-WR-CALNAME", "X-WR-TIMEZONE",
    )
    private const val MAX_OCCURRENCES = 2_000

    private val WINDOWS_ZONES = mapOf(
        "Russian Standard Time" to "Europe/Moscow",
        "Ekaterinburg Standard Time" to "Asia/Yekaterinburg",
        "N. Central Asia Standard Time" to "Asia/Novosibirsk",
        "North Asia Standard Time" to "Asia/Krasnoyarsk",
        "SE Asia Standard Time" to "Asia/Bangkok",
        "China Standard Time" to "Asia/Shanghai",
        "Tokyo Standard Time" to "Asia/Tokyo",
        "India Standard Time" to "Asia/Kolkata",
        "GMT Standard Time" to "Europe/London",
        "W. Europe Standard Time" to "Europe/Berlin",
        "Central Europe Standard Time" to "Europe/Budapest",
        "Romance Standard Time" to "Europe/Paris",
        "E. Europe Standard Time" to "Europe/Chisinau",
        "FLE Standard Time" to "Europe/Kiev",
        "Turkey Standard Time" to "Europe/Istanbul",
        "Eastern Standard Time" to "America/New_York",
        "Central Standard Time" to "America/Chicago",
        "Mountain Standard Time" to "America/Denver",
        "Pacific Standard Time" to "America/Los_Angeles",
        "E. South America Standard Time" to "America/Sao_Paulo",
        "UTC" to "UTC",
    )
}
