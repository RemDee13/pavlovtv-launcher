package io.github.remdee13.pavlovtv.ui.calendar

import android.content.Context
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.runtime.Composable
import androidx.compose.runtime.State
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.produceState
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.tv.material3.Text
import io.github.remdee13.pavlovtv.R
import io.github.remdee13.pavlovtv.data.CalendarItem
import io.github.remdee13.pavlovtv.data.CalendarRepository
import io.github.remdee13.pavlovtv.ui.LauncherViewModel
import io.github.remdee13.pavlovtv.ui.components.GlassCard
import io.github.remdee13.pavlovtv.ui.components.rememberNow
import io.github.remdee13.pavlovtv.ui.currentLocale
import io.github.remdee13.pavlovtv.ui.theme.Palette
import io.github.remdee13.pavlovtv.ui.theme.Type
import io.github.remdee13.pavlovtv.ui.timeText
import io.github.remdee13.pavlovtv.ui.widgets.WidgetHeight
import io.github.remdee13.pavlovtv.ui.widgets.WidgetShape
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.time.Instant
import java.time.LocalDate
import java.time.ZoneId
import java.time.ZonedDateTime
import java.time.format.DateTimeFormatter
import java.time.format.FormatStyle
import java.time.format.TextStyle
import java.time.temporal.ChronoUnit
import java.util.Locale

val CalendarWidgetWidth = 220.dp

/** Holidays shine warm, the user's own events in the accent color. */
internal fun CalendarItem.color(): Color = if (holiday) Palette.Warm else Palette.Accent

/**
 * Holidays and events from [from] to [to], worked out off the main thread (a big calendar takes
 * a moment on a slow TV) and again whenever new data arrives or the settings change. Null at first.
 */
@Composable
fun rememberCalendarItems(vm: LauncherViewModel, from: LocalDate, to: LocalDate): State<List<CalendarItem>?> {
    val version by vm.calendarVersion.collectAsState()
    val settings by vm.settings.collectAsState()
    // Holidays follow the cities: the main one and the others decide the countries.
    val keys = arrayOf<Any?>(
        version, settings.calendars, settings.showHolidays, settings.hiddenHolidayCountries,
        settings.extraPlaces, settings.weatherAuto, settings.weatherPlace, from, to, ZoneId.systemDefault(),
    )
    return produceState<List<CalendarItem>?>(null, *keys) {
        value = withContext(Dispatchers.Default) { runCatching { vm.calendarItems(from, to) }.getOrDefault(emptyList()) }
    }
}

/** Still ahead: all-day items until their last day is over, timed ones until they end. */
internal fun List<CalendarItem>.ahead(now: ZonedDateTime): List<CalendarItem> =
    filter { if (it.allDay) !it.lastDay.isBefore(now.toLocalDate()) else it.end.isAfter(now) }

/** "15:00" today, "Tomorrow", "Thu" this week, "Dec 28" later; "Today" for a day-long item. */
internal fun whenLabel(context: Context, item: CalendarItem, now: ZonedDateTime, use24h: Boolean, locale: Locale): String {
    val today = now.toLocalDate()
    val day = if (item.isOn(today)) today else item.firstDay
    val days = ChronoUnit.DAYS.between(today, day)
    return when {
        days == 0L && !item.allDay && item.start.isAfter(now) -> timeText(item.start, use24h, locale)
        days == 0L -> context.getString(R.string.calendar_today)
        days == 1L -> context.getString(R.string.calendar_tomorrow)
        days < 7 -> day.dayOfWeek.getDisplayName(TextStyle.SHORT, locale).replaceFirstChar { it.titlecase(locale) }
        else -> day.format(DateTimeFormatter.ofPattern(android.text.format.DateFormat.getBestDateTimePattern(locale, "MMMd"), locale))
    }
}

/** A holiday's title with its country's flag, an event's title as it is. */
internal fun CalendarItem.label(): String =
    if (holiday && source.isNotEmpty()) "$title ${CalendarRepository.flag(source)}" else title.ifEmpty { "—" }

/**
 * Today's date in large, then what comes next: the next three events and holidays within a month.
 * OK opens the month.
 */
@Composable
fun CalendarWidget(items: List<CalendarItem>?, now: ZonedDateTime, use24h: Boolean, hasCalendars: Boolean, onClick: () -> Unit, modifier: Modifier = Modifier) {
    val context = LocalContext.current
    val locale = currentLocale()
    val today = now.toLocalDate()
    val next = items.orEmpty().ahead(now).take(3)
    GlassCard(onClick = onClick, modifier = modifier.height(WidgetHeight), shape = WidgetShape) {
        Column(Modifier.fillMaxSize().padding(horizontal = 16.dp, vertical = 12.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Text(today.dayOfMonth.toString(), style = Type.bigNumber.copy(fontSize = 34.sp), color = Palette.Accent)
                Spacer(Modifier.width(10.dp))
                Column {
                    Text(
                        today.dayOfWeek.getDisplayName(TextStyle.FULL, locale).replaceFirstChar { it.titlecase(locale) },
                        style = Type.small.copy(fontWeight = FontWeight.SemiBold), maxLines = 1, overflow = TextOverflow.Ellipsis,
                    )
                    Text(
                        today.format(DateTimeFormatter.ofPattern(android.text.format.DateFormat.getBestDateTimePattern(locale, "LLLLyyyy"), locale))
                            .replaceFirstChar { it.titlecase(locale) },
                        style = Type.tiny, color = Palette.TextSecondary, maxLines = 1,
                    )
                }
            }
            Spacer(Modifier.height(6.dp))
            Column(Modifier.fillMaxWidth().weight(1f), verticalArrangement = Arrangement.spacedBy(5.dp, Alignment.CenterVertically)) {
                when {
                    items == null -> Unit
                    next.isEmpty() -> {
                        Text(stringResource(R.string.calendar_nothing_soon), style = Type.small, color = Palette.TextTertiary)
                        if (!hasCalendars) Text(stringResource(R.string.calendar_add_hint), style = Type.tiny, color = Palette.TextTertiary, maxLines = 2)
                    }
                    else -> next.forEach { item -> WidgetLine(whenLabel(context, item, now, use24h, locale), item) }
                }
            }
        }
    }
}

@Composable
private fun WidgetLine(whenText: String, item: CalendarItem) {
    Row(verticalAlignment = Alignment.CenterVertically) {
        Box(Modifier.size(6.dp).background(item.color(), CircleShape))
        Spacer(Modifier.width(7.dp))
        Text(
            whenText, style = Type.tiny.copy(fontWeight = FontWeight.SemiBold), color = item.color(), maxLines = 1,
            modifier = Modifier.widthIn(min = 44.dp),
        )
        Spacer(Modifier.width(6.dp))
        Text(item.label(), style = Type.small, maxLines = 1, overflow = TextOverflow.Ellipsis)
    }
}

/** Today's next event or holiday for the top bar, while the widget is off; null otherwise. */
@Composable
fun rememberTodayLine(vm: LauncherViewModel, enabled: Boolean, use24h: Boolean): String? {
    if (!enabled) return null
    val context = LocalContext.current
    val locale = currentLocale()
    val nowMs by rememberNow(60_000L)
    val now = Instant.ofEpochMilli(nowMs).atZone(ZoneId.systemDefault())
    val items by rememberCalendarItems(vm, now.toLocalDate(), now.toLocalDate())
    return todayLine(context, items, now, use24h, locale)
}

/** Today's next item for the top bar when the widget is off: "15:00 Dentist", "Christmas 🇹🇭". */
internal fun todayLine(context: Context, items: List<CalendarItem>?, now: ZonedDateTime, use24h: Boolean, locale: Locale): String? {
    val today = now.toLocalDate()
    val todays = items.orEmpty().ahead(now).filter { it.isOn(today) }
    val timed = todays.firstOrNull { !it.allDay }
    val item = timed ?: todays.firstOrNull() ?: return null
    return if (!item.allDay && item.start.isAfter(now)) "${timeText(item.start, use24h, locale)} ${item.label()}" else item.label()
}

/** "15:00–16:30", or "All day". */
internal fun timeRange(context: Context, item: CalendarItem, day: LocalDate, use24h: Boolean, locale: Locale): String {
    if (item.allDay) return context.getString(R.string.calendar_all_day)
    val starts = item.firstDay == day
    val ends = item.lastDay == day
    val start = if (starts) timeText(item.start, use24h, locale) else "…"
    val end = if (ends) timeText(item.end, use24h, locale) else "…"
    return if (item.end == item.start) start else "$start–$end"
}

internal fun fullDate(day: LocalDate, locale: Locale): String =
    day.format(DateTimeFormatter.ofLocalizedDate(FormatStyle.FULL).withLocale(locale)).replaceFirstChar { it.titlecase(locale) }
