package io.github.remdee13.pavlovtv.ui.tools

import android.widget.Toast
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Favorite
import androidx.compose.material.icons.outlined.Radio
import androidx.compose.material.icons.outlined.Search
import androidx.compose.material.icons.outlined.Slideshow
import androidx.compose.material.icons.outlined.Star
import androidx.compose.material.icons.outlined.Stop
import androidx.compose.material.icons.outlined.TrendingUp
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import androidx.tv.material3.Icon
import androidx.tv.material3.Text
import coil.compose.AsyncImage
import io.github.remdee13.pavlovtv.R
import io.github.remdee13.pavlovtv.data.RadioState
import io.github.remdee13.pavlovtv.data.RadioStation
import io.github.remdee13.pavlovtv.data.station
import io.github.remdee13.pavlovtv.graph
import io.github.remdee13.pavlovtv.ui.LauncherViewModel
import io.github.remdee13.pavlovtv.ui.components.GlassButton
import io.github.remdee13.pavlovtv.ui.settings.GlassTextField
import io.github.remdee13.pavlovtv.ui.settings.Hint
import io.github.remdee13.pavlovtv.ui.settings.SettingRow
import io.github.remdee13.pavlovtv.ui.theme.Palette
import io.github.remdee13.pavlovtv.ui.theme.Type

private enum class RadioTab { FAVORITES, POPULAR, SEARCH }

/**
 * Internet radio: favorite stations, the most listened ones of the country, or a search by name or
 * genre. OK plays, a long press keeps a station in the favorites. Playing goes on on the home screen
 * and the screensaver; any video stops it.
 */
@OptIn(ExperimentalLayoutApi::class)
@Composable
fun RadioScreen(vm: LauncherViewModel, initialQuery: String?, onBack: () -> Unit, openScreensaver: () -> Unit) {
    val context = LocalContext.current
    val graph = context.graph
    val player = graph.radioPlayer
    val state by player.state.collectAsState()
    val s by vm.settings.collectAsState()
    var tab by remember { mutableStateOf(if (initialQuery != null) RadioTab.SEARCH else if (s.radioFavorites.isEmpty()) RadioTab.POPULAR else RadioTab.FAVORITES) }
    var query by remember { mutableStateOf(initialQuery.orEmpty()) }
    var searchTick by remember { mutableIntStateOf(if (initialQuery != null) 1 else 0) }
    var stations by remember { mutableStateOf<List<RadioStation>?>(null) }
    LaunchedEffect(tab, searchTick) {
        stations = null
        stations = when (tab) {
            RadioTab.FAVORITES -> emptyList()
            RadioTab.POPULAR -> graph.radio.popular()
            RadioTab.SEARCH -> if (query.isBlank()) emptyList() else graph.radio.search(query)
        }
    }
    val first = remember { FocusRequester() }
    val shown = if (tab == RadioTab.FAVORITES) s.radioFavorites else stations
    fun toggleFavorite(station: RadioStation) {
        val on = s.radioFavorites.any { it.id == station.id }
        vm.update { st -> st.copy(radioFavorites = if (on) st.radioFavorites.filterNot { it.id == station.id } else (st.radioFavorites + station).takeLast(MAX_FAVORITES)) }
        Toast.makeText(context, if (on) R.string.radio_fav_removed else R.string.radio_fav_added, Toast.LENGTH_SHORT).show()
    }
    PanelScreen(stringResource(R.string.radio_title), onBack, first, width = 780.dp, subtitle = stringResource(R.string.radio_hint)) {
        item(key = "now") {
            val station = state.station
            if (station != null) {
                Row(verticalAlignment = Alignment.CenterVertically, modifier = Modifier) {
                    Column(Modifier.weight(1f)) {
                        Text(
                            stringResource(
                                when (state) {
                                    is RadioState.Loading -> R.string.radio_connecting
                                    is RadioState.Failed -> R.string.radio_failed
                                    else -> R.string.radio_playing
                                },
                            ),
                            style = Type.small,
                            color = if (state is RadioState.Failed) Palette.Danger else Palette.Accent,
                        )
                        Text(station.name, style = Type.title, maxLines = 1)
                    }
                    if (state !is RadioState.Failed) {
                        GlassButton(stringResource(R.string.radio_screensaver), openScreensaver, icon = Icons.Outlined.Slideshow)
                        Spacer(Modifier.width(10.dp))
                        GlassButton(stringResource(R.string.radio_stop), { player.stop() }, icon = Icons.Outlined.Stop, accent = true)
                    }
                }
            }
        }
        item(key = "tabs") {
            FlowRow(horizontalArrangement = Arrangement.spacedBy(10.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                GlassButton(stringResource(R.string.radio_favorites), { tab = RadioTab.FAVORITES }, icon = Icons.Outlined.Star, accent = tab == RadioTab.FAVORITES, focusRequester = first)
                GlassButton(stringResource(R.string.radio_popular), { tab = RadioTab.POPULAR }, icon = Icons.Outlined.TrendingUp, accent = tab == RadioTab.POPULAR)
                GlassButton(stringResource(R.string.radio_search), { tab = RadioTab.SEARCH }, icon = Icons.Outlined.Search, accent = tab == RadioTab.SEARCH)
            }
        }
        if (tab == RadioTab.SEARCH) {
            item(key = "query") {
                GlassTextField(query, { query = it }, stringResource(R.string.radio_search_placeholder), onAction = { searchTick++ })
            }
        }
        val list = shown
        when {
            list == null -> item(key = "loading") { Hint(stringResource(R.string.weather_loading)) }
            list.isEmpty() -> item(key = "empty") {
                Hint(
                    stringResource(
                        when (tab) {
                            RadioTab.FAVORITES -> R.string.radio_no_favorites
                            RadioTab.SEARCH -> if (query.isBlank()) R.string.radio_search_hint else R.string.radio_nothing
                            RadioTab.POPULAR -> R.string.radio_offline
                        },
                    ),
                )
            }
            else -> itemsIndexed(list, key = { _, it -> tab.name + it.id }) { _, station ->
                val favorite = s.radioFavorites.any { it.id == station.id }
                val playing = state.station?.id == station.id
                SettingRow(
                    station.name,
                    onClick = { player.play(station) },
                    onLongClick = { toggleFavorite(station) },
                    subtitle = listOf(station.tags, station.country, if (station.bitrate > 0) "${station.bitrate} kbps" else "").filter { it.isNotEmpty() }.joinToString(" · "),
                    icon = if (station.favicon.isEmpty()) Icons.Outlined.Radio else null,
                    trailing = {
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            if (favorite) Icon(Icons.Filled.Favorite, contentDescription = null, tint = Palette.Warm, modifier = Modifier.size(18.dp))
                            if (playing) {
                                Spacer(Modifier.width(8.dp))
                                Icon(Icons.Outlined.Radio, contentDescription = null, tint = Palette.Accent, modifier = Modifier.size(20.dp))
                            }
                            if (station.favicon.isNotEmpty()) {
                                Spacer(Modifier.width(10.dp))
                                AsyncImage(station.favicon, contentDescription = null, modifier = Modifier.size(34.dp).clip(RoundedCornerShape(8.dp)))
                            }
                        }
                    },
                )
            }
        }
        item(key = "source") { Hint(stringResource(R.string.radio_source)) }
    }
}

private const val MAX_FAVORITES = 30
