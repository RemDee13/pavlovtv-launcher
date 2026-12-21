package io.github.remdee13.pavlovtv.ui.calendar

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.grid.GridCells
import androidx.compose.foundation.lazy.grid.LazyVerticalGrid
import androidx.compose.foundation.lazy.grid.items
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.outlined.KeyboardArrowLeft
import androidx.compose.material.icons.automirrored.outlined.KeyboardArrowRight
import androidx.compose.material.icons.outlined.Tune
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.runtime.withFrameNanos
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.input.key.KeyEventType
import androidx.compose.ui.input.key.key
import androidx.compose.ui.input.key.onPreviewKeyEvent
import androidx.compose.ui.input.key.type
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.tv.material3.ClickableSurfaceDefaults
import androidx.tv.material3.Surface
import androidx.tv.material3.Text
import io.github.remdee13.pavlovtv.R
import io.github.remdee13.pavlovtv.data.CalendarItem
import io.github.remdee13.pavlovtv.data.CalendarRepository
import io.github.remdee13.pavlovtv.ui.LauncherViewModel
import io.github.remdee13.pavlovtv.ui.components.GlassButton
import io.github.remdee13.pavlovtv.ui.components.GlassIconButton
import io.github.remdee13.pavlovtv.ui.components.GlassPanel
import io.github.remdee13.pavlovtv.ui.components.ScreenLayer
import io.github.remdee13.pavlovtv.ui.components.rememberNow
import io.github.remdee13.pavlovtv.ui.currentLocale
import io.github.remdee13.pavlovtv.ui.theme.Palette
import io.github.remdee13.pavlovtv.ui.theme.Type
import java.time.DayOfWeek
import java.time.Instant
import java.time.LocalDate
import java.time.YearMonth
import java.time.ZoneId
import java.time.format.DateTimeFormatter
import java.time.format.TextStyle
import java.time.temporal.TemporalAdjusters
import java.time.temporal.WeekFields

/**
 * A month of holidays and events. Moving onto a day shows what is on it at the right; moving past
 * the first or last week turns the month, and so do Channel/Page up and down.
 */
@Composable
fun CalendarScreen(vm: LauncherViewModel, onBack: () -> Unit, onOpenSettings: () -> Unit) {
    val context = LocalContext.current
    val locale = currentLocale()
    val settings by vm.settings.collectAsState()
    val failed by vm.calendarFailed.collectAsState()
    val nowMs by rememberNow(60_000L)
    val zone = ZoneId.systemDefault()
    val now = Instant.ofEpochMilli(nowMs).atZone(zone)
    val today = now.toLocalDate()
    var month by remember { mutableStateOf(YearMonth.from(today)) }
    var selected by remember { mutableStateOf(today) }
    // A day to move focus to once the month on screen has changed.
    var refocus by remember { mutableStateOf<LocalDate?>(null) }
    val firstDay = WeekFields.of(locale).firstDayOfWeek
    val gridStart = month.atDay(1).with(TemporalAdjusters.previousOrSame(firstDay))
    val days = remember(gridStart) { (0L until 42L).map { gridStart.plusDays(it) } }
    val items by rememberCalendarItems(vm, days.first(), days.last())
    val requesters = remember { HashMap<LocalDate, FocusRequester>() }
    fun requester(day: LocalDate) = requesters.getOrPut(day) { FocusRequester() }

    // The grid reaches into the next and previous year around New Year: their holidays too.
    LaunchedEffect(days.first().year, days.last().year) {
        vm.ensureCalendarYear(days.first().year)
        if (days.last().year != days.first().year) vm.ensureCalendarYear(days.last().year)
    }
    LaunchedEffect(refocus) {
        val day = refocus ?: return@LaunchedEffect
        repeat(10) {
            withFrameNanos { }
            if (runCatching { requester(day).requestFocus() }.isSuccess) {
                refocus = null
                return@LaunchedEffect
            }
        }
        refocus = null
    }

    fun showMonth(next: YearMonth, focus: Boolean) {
        val day = next.atDay(selected.dayOfMonth.coerceAtMost(next.lengthOfMonth()))
        month = next
        selected = day
        if (focus) refocus = day
    }

    ScreenLayer(
        onBack = onBack,
        scrim = Color.Black.copy(alpha = 0.6f),
        initialFocus = requester(today),
        modifier = Modifier.onPreviewKeyEvent { e ->
            if (e.type != KeyEventType.KeyDown) return@onPreviewKeyEvent false
            when (e.key) {
                Key.PageUp, Key.ChannelUp, Key.MediaRewind -> { showMonth(month.minusMonths(1), true); true }
                Key.PageDown, Key.ChannelDown, Key.MediaFastForward -> { showMonth(month.plusMonths(1), true); true }
                else -> false
            }
        },
    ) {
        Row(Modifier.fillMaxSize().padding(horizontal = 40.dp, vertical = 28.dp), horizontalArrangement = Arrangement.spacedBy(24.dp)) {
            Column(Modifier.weight(1f).fillMaxHeight()) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Text(
                        month.format(DateTimeFormatter.ofPattern(android.text.format.DateFormat.getBestDateTimePattern(locale, "LLLLyyyy"), locale))
                            .replaceFirstChar { it.titlecase(locale) },
                        style = Type.clock.copy(fontSize = 30.sp),
                        modifier = Modifier.weight(1f),
                    )
                    GlassIconButton(Icons.AutoMirrored.Outlined.KeyboardArrowLeft, stringResource(R.string.calendar_previous), { showMonth(month.minusMonths(1), false) }, size = 40.dp)
                    Spacer(Modifier.width(8.dp))
                    GlassButton(stringResource(R.string.calendar_today), {
                        month = YearMonth.from(today)
                        selected = today
                        refocus = today
                    })
                    Spacer(Modifier.width(8.dp))
                    GlassIconButton(Icons.AutoMirrored.Outlined.KeyboardArrowRight, stringResource(R.string.calendar_next), { showMonth(month.plusMonths(1), false) }, size = 40.dp)
                    Spacer(Modifier.width(14.dp))
                    GlassButton(stringResource(R.string.calendar_calendars), onOpenSettings, icon = Icons.Outlined.Tune)
                }
                Spacer(Modifier.height(14.dp))
                Row(Modifier.fillMaxWidth()) {
                    (0L until 7L).map { firstDay.plus(it) }.forEach { dow ->
                        Text(
                            dow.getDisplayName(TextStyle.SHORT_STANDALONE, locale).replaceFirstChar { it.titlecase(locale) },
                            style = Type.small, color = if (dow.isWeekend()) Palette.Warm.copy(alpha = 0.8f) else Palette.TextTertiary,
                            textAlign = TextAlign.Center, modifier = Modifier.weight(1f),
                        )
                    }
                }
                Spacer(Modifier.height(6.dp))
                val byDay = remember(items, days) { days.associateWith { d -> items.orEmpty().filter { it.isOn(d) } } }
                BoxWithConstraints(Modifier.fillMaxWidth().weight(1f)) {
                // Six weeks always fit: the cells take the height there is, nothing to scroll.
                val cellHeight = ((maxHeight - 6.dp * 5) / 6).coerceIn(36.dp, 64.dp)
                LazyVerticalGrid(
                    columns = GridCells.Fixed(7),
                    userScrollEnabled = false,
                    verticalArrangement = Arrangement.spacedBy(6.dp),
                    horizontalArrangement = Arrangement.spacedBy(6.dp),
                    modifier = Modifier.fillMaxSize(),
                ) {
                    // Keyed by date: the day under focus stays the same cell when the month turns.
                    items(days, key = { it.toEpochDay() }) { day ->
                        DayCell(
                            height = cellHeight,
                            day = day,
                            inMonth = YearMonth.from(day) == month,
                            today = day == today,
                            items = byDay[day].orEmpty(),
                            requester = requester(day),
                            onFocus = {
                                selected = day
                                if (YearMonth.from(day) != month) {
                                    month = YearMonth.from(day)
                                    refocus = day
                                }
                            },
                        )
                    }
                }
                }
            }
            GlassPanel(Modifier.width(340.dp).fillMaxHeight(), strength = 0.6f) {
                DayAgenda(selected, items?.filter { it.isOn(selected) }, settings.use24h, hasSources = settings.calendars.isNotEmpty() || settings.showHolidays, failed = failed.isNotEmpty())
            }
        }
    }
}

private fun DayOfWeek.isWeekend() = this == DayOfWeek.SATURDAY || this == DayOfWeek.SUNDAY

@Composable
private fun DayCell(height: androidx.compose.ui.unit.Dp, day: LocalDate, inMonth: Boolean, today: Boolean, items: List<CalendarItem>, requester: FocusRequester, onFocus: () -> Unit) {
    val holiday = items.any { it.holiday }
    val numberColor = when {
        today -> Color(0xFF0B1A33)
        holiday -> Palette.Warm
        day.dayOfWeek.isWeekend() -> Palette.TextSecondary
        else -> Color.White
    }
    Surface(
        onClick = onFocus,
        modifier = Modifier
            .height(height)
            .focusRequester(requester)
            .onFocusChanged { if (it.isFocused) onFocus() },
        shape = ClickableSurfaceDefaults.shape(RoundedCornerShape(14.dp)),
        colors = ClickableSurfaceDefaults.colors(
            containerColor = Color.White.copy(alpha = if (inMonth) 0.06f else 0.02f),
            contentColor = Color.White,
            focusedContainerColor = Color.White.copy(alpha = 0.24f),
            focusedContentColor = Color.White,
            pressedContainerColor = Color.White.copy(alpha = 0.3f),
        ),
        scale = ClickableSurfaceDefaults.scale(focusedScale = 1.08f),
    ) {
        Column(
            Modifier.fillMaxSize().padding(vertical = 4.dp),
            horizontalAlignment = Alignment.CenterHorizontally,
            verticalArrangement = Arrangement.Center,
        ) {
            Box(
                Modifier.size(28.dp).then(if (today) Modifier.background(Palette.Accent, CircleShape) else Modifier),
                contentAlignment = Alignment.Center,
            ) {
                Text(
                    day.dayOfMonth.toString(),
                    style = Type.body.copy(fontWeight = if (today || holiday) FontWeight.Bold else FontWeight.Normal),
                    color = if (inMonth || today) numberColor else numberColor.copy(alpha = 0.4f),
                )
            }
            Spacer(Modifier.height(4.dp))
            Row(Modifier.height(5.dp), horizontalArrangement = Arrangement.spacedBy(3.dp)) {
                items.take(3).forEach { Box(Modifier.size(5.dp).background(it.color().copy(alpha = if (inMonth) 1f else 0.4f), CircleShape)) }
            }
        }
    }
}

@Composable
private fun DayAgenda(day: LocalDate, items: List<CalendarItem>?, use24h: Boolean, hasSources: Boolean, failed: Boolean) {
    val context = LocalContext.current
    val locale = currentLocale()
    Column(Modifier.fillMaxSize().padding(22.dp)) {
        Text(fullDate(day, locale), style = Type.title)
        Spacer(Modifier.height(14.dp))
        when {
            items == null -> Unit
            items.isEmpty() -> {
                Text(stringResource(R.string.calendar_nothing_day), style = Type.body, color = Palette.TextTertiary)
                if (!hasSources) {
                    Spacer(Modifier.height(8.dp))
                    Text(stringResource(R.string.calendar_add_hint), style = Type.small, color = Palette.TextTertiary)
                }
            }
            else -> Column(Modifier.weight(1f, fill = false), verticalArrangement = Arrangement.spacedBy(14.dp)) {
                items.take(MAX_AGENDA).forEach { item ->
                    Row {
                        Box(Modifier.width(3.dp).height(38.dp).background(item.color(), RoundedCornerShape(2.dp)))
                        Spacer(Modifier.width(12.dp))
                        Column {
                            Text(timeRange(context, item, day, use24h, locale), style = Type.small, color = item.color())
                            Text(item.label(), style = Type.body.copy(fontWeight = FontWeight.SemiBold), maxLines = 2, overflow = TextOverflow.Ellipsis)
                            val where = listOf(item.location, if (item.holiday) "" else item.source).filter { it.isNotEmpty() }.joinToString(" · ")
                            if (where.isNotEmpty()) Text(where, style = Type.small, color = Palette.TextTertiary, maxLines = 1, overflow = TextOverflow.Ellipsis)
                        }
                    }
                }
                if (items.size > MAX_AGENDA) Text(stringResource(R.string.calendar_more, items.size - MAX_AGENDA), style = Type.small, color = Palette.TextTertiary)
            }
        }
        Spacer(Modifier.weight(1f))
        if (failed) Text(stringResource(R.string.calendar_failed), style = Type.small, color = Palette.Warm)
        Text(stringResource(R.string.calendar_keys), style = Type.tiny, color = Palette.TextTertiary)
    }
}

private const val MAX_AGENDA = 7

/** The flag next to a holiday's country, for settings rows. */
internal fun countryLabel(code: String, locale: java.util.Locale): String =
    "${CalendarRepository.flag(code)} ${java.util.Locale("", code).getDisplayCountry(locale)}"
