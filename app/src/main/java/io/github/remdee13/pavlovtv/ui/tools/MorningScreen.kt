package io.github.remdee13.pavlovtv.ui.tools

import android.content.Context
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.outlined.ArrowForward
import androidx.compose.material.icons.outlined.Newspaper
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.tv.material3.Text
import io.github.remdee13.pavlovtv.R
import io.github.remdee13.pavlovtv.data.LauncherSettings
import io.github.remdee13.pavlovtv.data.rateIds
import io.github.remdee13.pavlovtv.ui.LauncherViewModel
import io.github.remdee13.pavlovtv.ui.calendar.rememberCalendarItems
import io.github.remdee13.pavlovtv.ui.components.GlassButton
import io.github.remdee13.pavlovtv.ui.components.GlassPanel
import io.github.remdee13.pavlovtv.ui.components.ScreenLayer
import io.github.remdee13.pavlovtv.ui.currentLocale
import io.github.remdee13.pavlovtv.ui.formatTemp
import io.github.remdee13.pavlovtv.ui.longDate
import io.github.remdee13.pavlovtv.ui.rates.changeColor
import io.github.remdee13.pavlovtv.ui.rates.changeText
import io.github.remdee13.pavlovtv.ui.rates.pairLabel
import io.github.remdee13.pavlovtv.ui.rates.priceText
import io.github.remdee13.pavlovtv.ui.rates.rememberFavoriteRates
import io.github.remdee13.pavlovtv.ui.settings.SettingRow
import io.github.remdee13.pavlovtv.ui.theme.Palette
import io.github.remdee13.pavlovtv.ui.theme.Type
import io.github.remdee13.pavlovtv.ui.timeText
import io.github.remdee13.pavlovtv.ui.widgets.WeatherIcon
import java.time.LocalTime
import java.time.ZonedDateTime

/** The first screen of the morning: weather, today's events, rates and a few headlines, then the home screen. */
@Composable
fun MorningScreen(vm: LauncherViewModel, onBack: () -> Unit, openNews: (Int) -> Unit) {
    val context = LocalContext.current
    val settings by vm.settings.collectAsState()
    val weather by vm.weather.collectAsState()
    val news by vm.news.collectAsState()
    val now = remember { ZonedDateTime.now() }
    val locale = currentLocale()
    val today = now.toLocalDate()
    val events by rememberCalendarItems(vm, today, today)
    val rates = rememberFavoriteRates(vm.rateQuotes, vm::refreshRates, if (settings.showRates) settings.rateIds.take(LauncherSettings.HOME_RATES) else emptyList())
    val start = remember { FocusRequester() }
    ScreenLayer(onBack = onBack, scrim = Color.Black.copy(alpha = 0.55f), initialFocus = start) {
        Column(
            Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(horizontal = 64.dp, vertical = 44.dp),
            verticalArrangement = Arrangement.spacedBy(22.dp),
        ) {
            Column {
                Text(greeting(context, now.toLocalTime()), style = Type.clock.copy(fontSize = 44.sp))
                Text(longDate(now, locale) + "  ·  " + timeText(now, settings.use24h, locale), style = Type.date, color = Palette.TextSecondary)
            }
            Row(horizontalArrangement = Arrangement.spacedBy(16.dp)) {
                weather?.main?.let { main ->
                    Card(Modifier.width(300.dp)) {
                        Row {
                            WeatherIcon(main.now.code, main.now.isDay, Modifier.size(56.dp))
                            Spacer(Modifier.width(14.dp))
                            Column {
                                Text(formatTemp(main.now.temp), style = Type.bigNumber)
                                Text(main.place.name, style = Type.small, color = Palette.TextSecondary, maxLines = 1)
                            }
                        }
                        main.days.firstOrNull()?.let { day ->
                            Spacer(Modifier.height(8.dp))
                            Text(stringResource(R.string.morning_range, formatTemp(day.max), formatTemp(day.min)), style = Type.body)
                            if (day.rainChance > 0) Text(stringResource(R.string.morning_rain, day.rainChance), style = Type.body, color = if (day.rainChance >= 50) Palette.Warm else Palette.TextSecondary)
                        }
                    }
                }
                Card(Modifier.width(360.dp)) {
                    Text(stringResource(R.string.morning_today), style = Type.section, color = Palette.TextSecondary)
                    Spacer(Modifier.height(6.dp))
                    val list = events.orEmpty().filter { it.isOn(today) }.sortedBy { it.start }
                    if (list.isEmpty()) {
                        Text(stringResource(R.string.morning_no_events), style = Type.body, color = Palette.TextTertiary)
                    }
                    list.take(5).forEach { item ->
                        val time = if (item.allDay) stringResource(R.string.morning_all_day) else timeText(item.start, settings.use24h, locale)
                        Text("$time  ${item.title}", style = Type.body, maxLines = 1, overflow = TextOverflow.Ellipsis, color = if (item.holiday) Palette.Warm else Color.White)
                    }
                }
                if (rates.any { it.second != null }) {
                    Card(Modifier.widthIn(min = 220.dp)) {
                        rates.forEach { (id, series) ->
                            series ?: return@forEach
                            Row {
                                Text(pairLabel(id, locale), style = Type.body, color = Palette.TextSecondary, modifier = Modifier.width(110.dp), maxLines = 1)
                                Text(priceText(series.last, locale), style = Type.body)
                                Spacer(Modifier.width(10.dp))
                                Text(changeText(series.change, locale), style = Type.body, color = changeColor(series.change))
                            }
                        }
                    }
                }
            }
            if (news.isNotEmpty()) {
                Column(verticalArrangement = Arrangement.spacedBy(8.dp), modifier = Modifier.widthIn(max = 900.dp)) {
                    Text(stringResource(R.string.morning_news), style = Type.section, color = Palette.TextSecondary)
                    news.take(3).forEachIndexed { i, item ->
                        SettingRow(item.title, onClick = { openNews(i) }, subtitle = item.source, icon = Icons.Outlined.Newspaper)
                    }
                }
            }
            Box { GlassButton(stringResource(R.string.morning_start), onBack, icon = Icons.AutoMirrored.Outlined.ArrowForward, accent = true, focusRequester = start) }
        }
    }
}

@Composable
private fun Card(modifier: Modifier, content: @Composable () -> Unit) {
    GlassPanel(modifier.heightIn(min = 150.dp), strength = 1f) {
        Column(Modifier.fillMaxWidth().padding(20.dp)) { content() }
    }
}

private fun greeting(context: Context, time: LocalTime): String = context.getString(
    when (time.hour) {
        in 5..11 -> R.string.morning_greeting
        in 12..17 -> R.string.morning_greeting_day
        else -> R.string.morning_greeting_evening
    },
)

/** Shown once a day, the first time PavlovTV comes up in this window of the morning. */
object MorningWindow {
    const val FROM_HOUR = 5
    const val TO_HOUR = 12

    fun due(settings: LauncherSettings, now: ZonedDateTime, lastShown: String?): Boolean =
        settings.morningSummary && now.hour in FROM_HOUR until TO_HOUR && lastShown != now.toLocalDate().toString()
}
