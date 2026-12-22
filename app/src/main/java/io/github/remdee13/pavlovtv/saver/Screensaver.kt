package io.github.remdee13.pavlovtv.saver

import androidx.compose.animation.Crossfade
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.LinearEasing
import androidx.compose.animation.core.tween
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.runtime.Composable
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.Event
import androidx.compose.material.icons.outlined.Radio
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.State
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.produceState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.tv.material3.Icon
import androidx.tv.material3.Text
import coil.compose.AsyncImage
import coil.imageLoader
import coil.request.ImageRequest
import io.github.remdee13.pavlovtv.Graph
import io.github.remdee13.pavlovtv.data.CalendarItem
import io.github.remdee13.pavlovtv.data.LauncherSettings
import io.github.remdee13.pavlovtv.data.SaverMode
import io.github.remdee13.pavlovtv.data.WallpaperKind
import io.github.remdee13.pavlovtv.data.RateSeries
import io.github.remdee13.pavlovtv.data.WeatherBundle
import io.github.remdee13.pavlovtv.data.OnlineSource
import io.github.remdee13.pavlovtv.ui.calendar.ahead
import io.github.remdee13.pavlovtv.ui.calendar.label
import io.github.remdee13.pavlovtv.ui.calendar.whenLabel
import io.github.remdee13.pavlovtv.ui.components.rememberNow
import io.github.remdee13.pavlovtv.ui.currentLocale
import io.github.remdee13.pavlovtv.ui.formatTemp
import io.github.remdee13.pavlovtv.ui.longDate
import io.github.remdee13.pavlovtv.ui.theme.Palette
import io.github.remdee13.pavlovtv.ui.theme.Type
import io.github.remdee13.pavlovtv.ui.timeText
import io.github.remdee13.pavlovtv.ui.widgets.WeatherIcon
import io.github.remdee13.pavlovtv.ui.rates.changeColor
import io.github.remdee13.pavlovtv.ui.rates.changeText
import io.github.remdee13.pavlovtv.ui.rates.pairLabel
import io.github.remdee13.pavlovtv.ui.rates.priceText
import io.github.remdee13.pavlovtv.wallpaper.Gradients
import io.github.remdee13.pavlovtv.wallpaper.drawGradientPreset
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.withContext
import android.content.Context
import java.util.Locale
import java.io.File
import java.time.Instant
import java.time.ZoneId
import java.time.ZonedDateTime

/** One picture of the slideshow: either an image ([data]) or a built-in gradient. */
data class Slide(val data: Any? = null, val gradient: Int = 0, val caption: String = "")

suspend fun loadSlides(graph: Graph, settings: LauncherSettings): List<Slide> {
    val c = settings.screensaver
    suspend fun online(source: OnlineSource) = graph.wallpaper.playlist(source).map { Slide(it.url, caption = it.caption) }
    // Favorites play in the order they are kept, never shuffled: these are pictures the user chose.
    fun photos() = graph.photos.photos.value.map { Slide(it, caption = graph.photos.caption(it)) }
    val gradients = Gradients.presets.indices.map { Slide(gradient = it) }
    val slides = when (c.mode) {
        SaverMode.ONLINE -> online(c.online)
        SaverMode.MY_PHOTOS -> photos().ifEmpty { online(OnlineSource.BING) }
        SaverMode.WALLPAPER -> when (settings.wallpaper.kind) {
            WallpaperKind.ONLINE -> online(settings.wallpaper.online)
            WallpaperKind.PHOTO -> photos().ifEmpty { listOf(Slide(File(settings.wallpaper.photoPath))) }
            WallpaperKind.URL -> listOf(Slide(settings.wallpaper.url))
            WallpaperKind.GRADIENT -> gradients.drop(settings.wallpaper.gradient) + gradients.take(settings.wallpaper.gradient)
        }
    }
    return slides.ifEmpty { gradients }
}

@Composable
fun Screensaver(
    slides: List<Slide>,
    settings: LauncherSettings,
    weather: WeatherBundle?,
    rates: List<Pair<String, RateSeries?>> = emptyList(),
    agenda: String? = null,
    modifier: Modifier = Modifier,
    /** The radio station playing, if any. */
    nowPlaying: String? = null,
) {
    val c = settings.screensaver
    val intervalMs = c.intervalSec * 1000L
    var index by remember { mutableIntStateOf(0) }
    val context = LocalContext.current

    LaunchedEffect(slides) {
        index = 0
        while (slides.size > 1) {
            delay(intervalMs)
            index = (index + 1) % slides.size
        }
    }
    // Warm the cache with the next picture so the cross-fade never shows a blank frame.
    LaunchedEffect(index, slides) {
        val next = slides.getOrNull((index + 1) % slides.size.coerceAtLeast(1))?.data ?: return@LaunchedEffect
        context.imageLoader.enqueue(ImageRequest.Builder(context).data(next).build())
    }

    Box(modifier.fillMaxSize().background(Color.Black)) {
        Crossfade(targetState = index, animationSpec = tween(1600), label = "slide") { i ->
            slides.getOrNull(i)?.let { SlideView(it, c.motion, intervalMs + 1600) }
        }
        Box(
            Modifier.fillMaxSize().background(
                // A light shade at the top for the caption; solid black at the very bottom under the
                // clock, weather and rates, opening up into the picture by about the middle.
                Brush.verticalGradient(
                    0f to Color.Black.copy(alpha = 0.35f),
                    0.2f to Color.Transparent,
                    0.5f to Color.Transparent,
                    0.66f to Color.Black.copy(alpha = 0.45f),
                    0.78f to Color.Black.copy(alpha = 0.8f),
                    0.86f to Color.Black.copy(alpha = 0.95f),
                    1f to Color.Black,
                ),
            ),
        )
        // Shift the overlay a little with every slide so nothing burns into the panel.
        val shift = (index % 4) * 6
        Column(Modifier.align(Alignment.BottomStart).padding(start = 56.dp, bottom = 44.dp).offset(x = shift.dp, y = (-shift).dp)) {
        if (nowPlaying != null) {
            Row(verticalAlignment = Alignment.CenterVertically, modifier = Modifier.padding(bottom = 6.dp)) {
                Icon(Icons.Outlined.Radio, contentDescription = null, tint = Palette.Accent, modifier = Modifier.size(20.dp))
                Spacer(Modifier.width(10.dp))
                Text(nowPlaying, style = Type.date.copy(fontSize = 20.sp), color = Palette.TextSecondary, maxLines = 1, overflow = TextOverflow.Ellipsis, modifier = Modifier.widthIn(max = 900.dp))
            }
        }
        // Today's next events and holidays, above the clock.
        if (agenda != null) {
            Row(verticalAlignment = Alignment.CenterVertically, modifier = Modifier.padding(bottom = 6.dp)) {
                Icon(Icons.Outlined.Event, contentDescription = null, tint = Palette.Accent, modifier = Modifier.size(20.dp))
                Spacer(Modifier.width(10.dp))
                Text(agenda, style = Type.date.copy(fontSize = 20.sp), color = Palette.TextSecondary, maxLines = 1, overflow = TextOverflow.Ellipsis, modifier = Modifier.widthIn(max = 900.dp))
            }
        }
        Row(verticalAlignment = Alignment.Bottom) {
            if (c.showClock) SaverClock(settings.use24h)
            if (c.showWeather) {
                weather?.main?.let { main ->
                    Spacer(Modifier.width(36.dp))
                    Row(verticalAlignment = Alignment.CenterVertically, modifier = Modifier.padding(bottom = 10.dp)) {
                        WeatherIcon(main.now.code, main.now.isDay, Modifier.size(52.dp))
                        Spacer(Modifier.width(10.dp))
                        Column {
                            Text(formatTemp(main.now.temp), style = Type.clock.copy(fontSize = 34.sp))
                            Text(main.place.name, style = Type.date, color = Palette.TextSecondary)
                        }
                    }
                }
            }
            if (c.showRates) {
                val locale = currentLocale()
                rates.forEach { (id, series) ->
                    series ?: return@forEach
                    Spacer(Modifier.width(32.dp))
                    Column(Modifier.padding(bottom = 10.dp)) {
                        Text(pairLabel(id, locale), style = Type.date, color = Palette.TextSecondary, maxLines = 1)
                        Text(priceText(series.last, locale), style = Type.clock.copy(fontSize = 30.sp), maxLines = 1)
                        Text(changeText(series.change, locale), style = Type.date, color = changeColor(series.change), maxLines = 1)
                    }
                }
            }
        }
        }
        val caption = slides.getOrNull(index)?.caption.orEmpty()
        if (caption.isNotEmpty()) {
            Text(
                caption,
                style = Type.caption,
                color = Palette.TextTertiary,
                maxLines = 2,
                overflow = TextOverflow.Ellipsis,
                textAlign = TextAlign.End,
                // Top right: the clock, weather and rates fill the bottom line.
                modifier = Modifier.align(Alignment.TopEnd).padding(end = 48.dp, top = 36.dp).widthIn(max = 420.dp),
            )
        }
    }
}

@Composable
private fun SlideView(slide: Slide, motion: Boolean, durationMs: Long) {
    val scale = remember { Animatable(1f) }
    val direction = remember { if (Math.random() < 0.5) -1f else 1f }
    LaunchedEffect(Unit) {
        if (motion) scale.animateTo(1.12f, tween(durationMs.toInt(), easing = LinearEasing))
    }
    val layer = Modifier.fillMaxSize().graphicsLayer {
        scaleX = scale.value
        scaleY = scale.value
        translationX = (scale.value - 1f) * size.width * 0.25f * direction
    }
    if (slide.data == null) {
        Canvas(layer) { drawGradientPreset(Gradients.get(slide.gradient)) }
    } else {
        AsyncImage(model = slide.data, contentDescription = null, contentScale = ContentScale.Crop, modifier = layer)
    }
}

@Composable
private fun SaverClock(use24h: Boolean) {
    // No seconds on screen: a redraw a minute, on the minute, for hours on end.
    val now by rememberNow(60_000L)
    val locale = currentLocale()
    val time = ZonedDateTime.ofInstant(Instant.ofEpochMilli(now), ZoneId.systemDefault())
    Column {
        Text(timeText(time, use24h, locale), style = Type.clock.copy(fontSize = 84.sp, letterSpacing = (-2).sp))
        Text(longDate(time, locale), style = Type.date.copy(fontSize = 20.sp), color = Palette.TextSecondary)
    }
}

/** Today's and tomorrow's next events for the screensaver, or null when there are none (or it is off). */
@Composable
fun rememberSaverAgenda(graph: Graph, settings: LauncherSettings): String? {
    val context = LocalContext.current
    val locale = currentLocale()
    val nowMs by rememberNow(60_000L)
    val version by graph.calendar.version.collectAsState()
    val now = Instant.ofEpochMilli(nowMs).atZone(ZoneId.systemDefault())
    val enabled = settings.screensaver.showCalendar
    val items by produceState<List<CalendarItem>?>(null, enabled, version, settings, now.toLocalDate(), now.zone) {
        value = if (!enabled) null else withContext(Dispatchers.Default) {
            runCatching { graph.calendar.items(now.toLocalDate(), now.toLocalDate().plusDays(1), settings, now.zone) }.getOrNull()
        }
    }
    return agendaLine(context, items, now, settings.use24h, locale)
}

/** "15:00 Dentist · Tomorrow 09:30 Gym": the next two items of today and tomorrow. */
internal fun agendaLine(context: Context, items: List<CalendarItem>?, now: ZonedDateTime, use24h: Boolean, locale: Locale): String? {
    val tomorrow = now.toLocalDate().plusDays(1)
    val next = items.orEmpty().ahead(now).filter { !it.firstDay.isAfter(tomorrow) }.take(2)
    if (next.isEmpty()) return null
    return next.joinToString("  ·  ") { item ->
        val day = whenLabel(context, item, now, use24h, locale)
        val time = if (!item.allDay && item.firstDay == tomorrow) " " + timeText(item.start, use24h, locale) else ""
        "$day$time ${item.label()}"
    }
}
