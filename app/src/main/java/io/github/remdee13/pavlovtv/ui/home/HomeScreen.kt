package io.github.remdee13.pavlovtv.ui.home

import androidx.activity.compose.BackHandler
import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.gestures.BringIntoViewSpec
import androidx.compose.foundation.gestures.LocalBringIntoViewSpec
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.relocation.BringIntoViewRequester
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.relocation.bringIntoViewRequester
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.Lock
import androidx.compose.material.icons.outlined.MoreHoriz
import androidx.compose.material.icons.outlined.Settings
import androidx.compose.material.icons.outlined.SystemUpdateAlt
import androidx.compose.material.icons.outlined.FavoriteBorder
import androidx.compose.material.icons.filled.Favorite
import androidx.compose.material.icons.outlined.Tune
import androidx.compose.material.icons.outlined.Bedtime
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.Box
import androidx.compose.material.icons.outlined.Checklist
import androidx.compose.material.icons.outlined.Radio
import androidx.compose.material.icons.outlined.Timer
import androidx.compose.foundation.shape.CircleShape
import io.github.remdee13.pavlovtv.ui.components.GlassCard
import io.github.remdee13.pavlovtv.ui.settings.ProfileAvatar
import io.github.remdee13.pavlovtv.data.Profile
import io.github.remdee13.pavlovtv.data.Profiles
import io.github.remdee13.pavlovtv.data.RadioState
import io.github.remdee13.pavlovtv.data.station
import io.github.remdee13.pavlovtv.buttons.KitchenTimer
import androidx.compose.material.icons.outlined.ToggleOn
import androidx.compose.material.icons.outlined.Search
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.ExperimentalComposeUiApi
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRestorer
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.input.key.KeyEvent
import androidx.compose.ui.input.key.KeyEventType
import androidx.compose.ui.input.key.key
import androidx.compose.ui.input.key.onPreviewKeyEvent
import androidx.compose.ui.input.key.type
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.graphics.Color
import androidx.tv.material3.ClickableSurfaceDefaults
import androidx.tv.material3.Surface
import androidx.tv.material3.Text
import io.github.remdee13.pavlovtv.R
import io.github.remdee13.pavlovtv.graph
import io.github.remdee13.pavlovtv.data.LauncherSettings
import io.github.remdee13.pavlovtv.data.TempUnit
import io.github.remdee13.pavlovtv.data.rateIds
import io.github.remdee13.pavlovtv.data.AppEntry
import io.github.remdee13.pavlovtv.data.RecProgram
import io.github.remdee13.pavlovtv.data.RecStatus
import io.github.remdee13.pavlovtv.data.TvSource
import io.github.remdee13.pavlovtv.ui.LauncherViewModel
import io.github.remdee13.pavlovtv.ui.components.FocusMemory
import io.github.remdee13.pavlovtv.ui.components.GlassButton
import io.github.remdee13.pavlovtv.ui.components.GlassIconButton
import io.github.remdee13.pavlovtv.ui.components.LocalFocusMemory
import io.github.remdee13.pavlovtv.ui.components.SectionTitle
import io.github.remdee13.pavlovtv.ui.components.rememberNow
import io.github.remdee13.pavlovtv.ui.currentLocale
import io.github.remdee13.pavlovtv.ui.longDate
import io.github.remdee13.pavlovtv.ui.theme.Palette
import io.github.remdee13.pavlovtv.ui.theme.Type
import io.github.remdee13.pavlovtv.ui.timeText
import io.github.remdee13.pavlovtv.ui.updateButtonText
import io.github.remdee13.pavlovtv.ui.rates.RatesWidget
import io.github.remdee13.pavlovtv.ui.calendar.CalendarWidget
import io.github.remdee13.pavlovtv.ui.calendar.CalendarWidgetWidth
import io.github.remdee13.pavlovtv.ui.calendar.rememberCalendarItems
import io.github.remdee13.pavlovtv.ui.calendar.rememberTodayLine
import io.github.remdee13.pavlovtv.ui.rates.RatesWidgetWidth
import io.github.remdee13.pavlovtv.ui.rates.rememberFavoriteRates
import io.github.remdee13.pavlovtv.ui.widgets.CitiesWidget
import io.github.remdee13.pavlovtv.ui.widgets.NewsWidget
import io.github.remdee13.pavlovtv.ui.widgets.cityList
import io.github.remdee13.pavlovtv.ui.widgets.CitiesWidgetWidth
import io.github.remdee13.pavlovtv.wallpaper.WallpaperModel
import java.time.Instant
import java.time.ZoneId
import java.time.ZonedDateTime
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.first
import androidx.compose.runtime.snapshotFlow
import androidx.compose.runtime.rememberUpdatedState

val ScreenPadding = 40.dp
private const val GRID_COLUMNS = 5

class HomeActions(
    val openLauncherSettings: () -> Unit,
    val openSystemSettings: () -> Unit,
    val openWeather: () -> Unit,
    val openRates: () -> Unit,
    val openCalendar: () -> Unit,
    val openNews: (Int) -> Unit,
    val launchApp: (AppEntry) -> Unit,
    val appOptions: (AppEntry) -> Unit,
    val openProgram: (RecProgram) -> Unit,
    val requestRecPermission: () -> Unit,
    val openInput: (TvSource) -> Unit,
    val openInputPicker: () -> Unit,
    /** Download and install the new version from GitHub. */
    val update: () -> Unit,
    /** Heart on the online wallpaper: save it to favorites or take it out. */
    val toggleFavorite: () -> Unit,
    /** Search apps, inputs, YouTube by voice or text. */
    val search: () -> Unit,
    /** Sleep timer and the TV's own settings. */
    val openQuick: () -> Unit,
    val openNotes: () -> Unit,
    val openRadio: () -> Unit,
    /** "Who is watching?" */
    val openProfiles: () -> Unit,
)

/** Widgets that do not fit side by side scroll sideways, only as far as the focused one needs. */
@OptIn(ExperimentalFoundationApi::class)
private object EdgeSpec : BringIntoViewSpec {
    override fun calculateScrollDistance(offset: Float, size: Float, containerSize: Float): Float {
        val margin = containerSize * 0.04f
        return when {
            offset < margin -> offset - margin
            offset + size > containerSize - margin -> offset + size - (containerSize - margin)
            else -> 0f
        }
    }
}

/** Narrower than this, the headline and its picture no longer read well: the row scrolls instead. */
private val NewsMinWidth = 300.dp
private val NewsScrollWidth = 340.dp

/** Keeps the focused row about a third from the top, like the stock TV home screens. */
@OptIn(ExperimentalFoundationApi::class)
private object PivotSpec : BringIntoViewSpec {
    override fun calculateScrollDistance(offset: Float, size: Float, containerSize: Float): Float {
        val initialTarget = containerSize * 0.3f
        val target = if (size <= containerSize && containerSize - initialTarget < size) containerSize - size else initialTarget
        return offset - target
    }
}

@OptIn(ExperimentalFoundationApi::class, ExperimentalComposeUiApi::class)
@Composable
fun HomeScreen(
    vm: LauncherViewModel,
    listState: LazyListState,
    memory: FocusMemory,
    actions: HomeActions,
    active: Boolean = true,
    moving: String? = null,
    onMoveEnd: () -> Unit = {},
    /** Grows with every "All apps" remote button press: scroll down to the grid and focus it. */
    allAppsRequest: Int = 0,
) {
    val settings by vm.settings.collectAsState()
    val apps by vm.visibleApps.collectAsState()
    val favorites by vm.favorites.collectAsState()
    val weather by vm.weather.collectAsState()
    val news by vm.news.collectAsState()
    val newsLoading by vm.newsLoading.collectAsState()
    val recRows by vm.recRows.collectAsState()
    val recStatus by vm.recStatus.collectAsState()
    val wallpaper by vm.wallpaper.collectAsState()
    val inputs by vm.inputs.collectAsState()
    val update by vm.update.collectAsState()
    val favoriteUrls by vm.favoriteUrls.collectAsState()
    val context = LocalContext.current

    var newsIndex by remember { mutableIntStateOf(0) }
    LaunchedEffect(news.size) {
        newsIndex = 0
        while (news.size > 1) {
            delay(9_000)
            newsIndex = (newsIndex + 1) % news.size
        }
    }

    BackHandler(enabled = moving != null, onBack = onMoveEnd)

    // Move mode: left/right shift the picked-up favorite along the row, OK or Back puts it down.
    fun moveKey(event: KeyEvent, app: AppEntry): Boolean = when (event.key) {
        Key.DirectionLeft, Key.DirectionRight -> {
            if (event.type == KeyEventType.KeyDown) vm.moveFavorite(app, if (event.key == Key.DirectionLeft) -1 else 1)
            true
        }
        Key.DirectionCenter, Key.Enter, Key.NumPadEnter, Key.Back, Key.Escape -> {
            if (event.type == KeyEventType.KeyUp) onMoveEnd()
            true
        }
        Key.DirectionUp, Key.DirectionDown -> true
        else -> false
    }

    val firstTile = remember { FocusRequester() }
    var initialFocusDone by remember { mutableIntStateOf(0) }
    // A remote "All apps" press can come with the very first frame (cold start over another app).
    val jumpRequested by rememberUpdatedState(allAppsRequest > 0)
    LaunchedEffect(favorites.isNotEmpty(), apps.isNotEmpty(), active) {
        if (active && initialFocusDone == 0 && (favorites.isNotEmpty() || apps.isNotEmpty())) {
            delay(80)
            if (initialFocusDone != 0 || jumpRequested) return@LaunchedEffect
            runCatching { firstTile.requestFocus() }
            initialFocusDone = 1
            // Focusing the first tile scrolls it to the pivot line; start with the widgets in view instead.
            delay(50)
            if (!jumpRequested) listState.scrollToItem(0)
        }
    }

    val firstApp = remember { FocusRequester() }
    val activeNow by rememberUpdatedState(active)
    LaunchedEffect(allAppsRequest) {
        if (allAppsRequest == 0) return@LaunchedEffect
        // The first app may not exist yet on a cold start from another app: wait for the list.
        snapshotFlow { apps.isNotEmpty() && activeNow }.first { it }
        initialFocusDone = 1
        // "all_title" sits after these items; they come and go with settings.
        var index = 2
        if (settings.showWeather || settings.showRates || settings.showNews || settings.showCalendar) index++
        if (settings.showRecommendations && recStatus == RecStatus.NO_PERMISSION) index++
        index += recRows.size
        listState.scrollToItem(index)
        delay(80)
        runCatching { firstApp.requestFocus() }
    }

    CompositionLocalProvider(LocalFocusMemory provides memory, LocalBringIntoViewSpec provides PivotSpec) {
        LazyColumn(
            state = listState,
            modifier = Modifier.fillMaxSize(),
            contentPadding = PaddingValues(top = 26.dp, bottom = 60.dp),
            verticalArrangement = Arrangement.spacedBy(22.dp),
        ) {
            item(key = "top") {
                val image = wallpaper as? WallpaperModel.Image
                // Only pictures from the internet can be saved; favorites themselves are files already.
                val favorite = (image?.data as? String)?.let { it in favoriteUrls }
                val todayLine = rememberTodayLine(vm, enabled = !settings.showCalendar, use24h = settings.use24h)
                TopBar(
                    settings.use24h, image?.caption.orEmpty(), updateButtonText(update), favorite, todayLine, actions,
                    notes = if (settings.showNotes) settings.notes.count { !it.done } else 0,
                    profile = Profiles.active(settings)?.takeIf { settings.profiles.size > 1 },
                )
            }

            if (settings.showWeather || settings.showRates || settings.showNews || settings.showCalendar) {
                item(key = "widgets") {
                    BoxWithConstraints(Modifier.fillMaxWidth()) {
                        val gap = 12.dp
                        val fixed = listOf(
                            settings.showWeather to CitiesWidgetWidth,
                            settings.showCalendar to CalendarWidgetWidth,
                            settings.showRates to RatesWidgetWidth,
                        ).filter { it.first }.map { it.second }
                        val used = fixed.fold(0.dp) { sum, w -> sum + w + gap }
                        // Four widgets do not fit a 720p screen: then the row slides sideways and news keeps a readable width.
                        val scroll = settings.showNews && maxWidth - ScreenPadding * 2 - used < NewsMinWidth
                        val scrollState = rememberScrollState()
                        CompositionLocalProvider(LocalBringIntoViewSpec provides EdgeSpec) {
                            Row(
                                Modifier.fillMaxWidth()
                                    .then(if (scroll) Modifier.horizontalScroll(scrollState) else Modifier)
                                    .padding(horizontal = ScreenPadding)
                                    .focusRestorer(),
                                horizontalArrangement = Arrangement.spacedBy(gap),
                            ) {
                                if (settings.showWeather) {
                                    val cities = cityList(settings, weather)
                                    CitiesWidget(cities, settings.use24h, weather?.unit ?: TempUnit.CELSIUS, actions.openWeather, Modifier.width(CitiesWidgetWidth))
                                }
                                if (settings.showCalendar) {
                                    val nowMs by rememberNow(60_000L)
                                    val now = ZonedDateTime.ofInstant(Instant.ofEpochMilli(nowMs), ZoneId.systemDefault())
                                    val today = now.toLocalDate()
                                    val items by rememberCalendarItems(vm, today, today.plusDays(30))
                                    CalendarWidget(
                                        items, now, settings.use24h, hasCalendars = settings.calendars.isNotEmpty(),
                                        onClick = actions.openCalendar, modifier = Modifier.width(CalendarWidgetWidth),
                                    )
                                }
                                if (settings.showRates) {
                                    val rates = rememberFavoriteRates(vm.rateQuotes, vm::refreshRates, settings.rateIds.take(LauncherSettings.HOME_RATES))
                                    RatesWidget(rates, actions.openRates, Modifier.width(RatesWidgetWidth))
                                }
                                if (settings.showNews) {
                                    val index = if (news.isEmpty()) 0 else newsIndex % news.size
                                    NewsWidget(
                                        news.getOrNull(index), index, news.size, newsLoading, vm::previewImage, { actions.openNews(index) },
                                        if (scroll) Modifier.width(NewsScrollWidth) else Modifier.weight(1f),
                                    )
                                } else {
                                    Spacer(Modifier.weight(1f))
                                }
                            }
                        }
                    }
                }
            }

            item(key = "favorites") {
                Column {
                    SectionTitle(stringResource(R.string.home_favorites), Modifier.padding(horizontal = ScreenPadding))
                    Spacer(Modifier.height(12.dp))
                    if (favorites.isEmpty()) {
                        Text(
                            stringResource(R.string.home_favorites_empty),
                            style = Type.body,
                            color = Palette.TextTertiary,
                            modifier = Modifier.padding(horizontal = ScreenPadding).height(110.dp),
                        )
                    } else {
                        LazyRow(
                            modifier = Modifier.focusRestorer(),
                            contentPadding = PaddingValues(horizontal = ScreenPadding),
                            horizontalArrangement = Arrangement.spacedBy(20.dp),
                        ) {
                            itemsIndexed(favorites, key = { _, app -> app.key }) { index, app ->
                                val isMoving = app.key == moving
                                val bring = remember { BringIntoViewRequester() }
                                val own = remember { FocusRequester() }
                                val requester = if (index == 0) firstTile else own
                                // Move mode listens on this tile: it needs focus even when "Move" was picked
                                // from the all-apps grid or search. After the dialog has handed focus back.
                                LaunchedEffect(isMoving) {
                                    if (isMoving) {
                                        delay(150)
                                        runCatching { requester.requestFocus() }
                                    }
                                }
                                // Keep the moving tile on screen as it travels along the row.
                                LaunchedEffect(index, isMoving) {
                                    if (isMoving) {
                                        delay(32)
                                        bring.bringIntoView()
                                    }
                                }
                                AppTile(
                                    app = app,
                                    onClick = { actions.launchApp(app) },
                                    onLongClick = { actions.appOptions(app) },
                                    modifier = Modifier
                                        .bringIntoViewRequester(bring)
                                        .then(if (isMoving) Modifier.onPreviewKeyEvent { moveKey(it, app) } else Modifier),
                                    focusRequester = requester,
                                    moving = isMoving,
                                )
                            }
                        }
                    }
                }
            }

            if (settings.showRecommendations && recStatus == RecStatus.NO_PERMISSION) {
                item(key = "rec_permission") {
                    Row(Modifier.padding(horizontal = ScreenPadding), verticalAlignment = Alignment.CenterVertically) {
                        Text(stringResource(R.string.recs_permission_hint), style = Type.body, color = Palette.TextSecondary, modifier = Modifier.weight(1f, fill = false))
                        Spacer(Modifier.width(16.dp))
                        GlassButton(stringResource(R.string.recs_permission_button), actions.requestRecPermission, icon = Icons.Outlined.Lock)
                    }
                }
            }

            recRows.forEach { row ->
                item(key = "rec_${row.id}") {
                    val appName = remember(row.packageName) {
                        runCatching {
                            val pm = context.packageManager
                            pm.getApplicationLabel(pm.getApplicationInfo(row.packageName, 0)).toString()
                        }.getOrDefault("")
                    }
                    val title = when {
                        row.isWatchNext -> stringResource(R.string.recs_watch_next)
                        appName.isNotEmpty() && row.title.isNotEmpty() && !row.title.equals(appName, ignoreCase = true) -> "$appName · ${row.title}"
                        else -> row.title.ifEmpty { appName }
                    }
                    Column {
                        SectionTitle(title, Modifier.padding(horizontal = ScreenPadding))
                        Spacer(Modifier.height(12.dp))
                        LazyRow(
                            modifier = Modifier.focusRestorer(),
                            contentPadding = PaddingValues(horizontal = ScreenPadding),
                            horizontalArrangement = Arrangement.spacedBy(16.dp),
                        ) {
                            items(row.programs, key = { it.id }) { program ->
                                RecommendationCard(program, onClick = { actions.openProgram(program) })
                            }
                        }
                    }
                }
            }

            item(key = "all_title") {
                SectionTitle(stringResource(R.string.home_all_apps, apps.size), Modifier.padding(horizontal = ScreenPadding))
            }
            val rows = apps.chunked(GRID_COLUMNS)
            items(rows, key = { row -> "grid_" + row.first().key }) { row ->
                Row(
                    Modifier.padding(horizontal = ScreenPadding).focusRestorer(),
                    horizontalArrangement = Arrangement.spacedBy(20.dp),
                ) {
                    row.forEach { app ->
                        AppTile(
                            app = app,
                            onClick = { actions.launchApp(app) },
                            onLongClick = { actions.appOptions(app) },
                            focusRequester = if (app.key == apps.first().key) firstApp else null,
                        )
                    }
                }
            }

            // The TV's own inputs, last: TV, HDMI, AV. TV boxes have none, so the row stays away there.
            if (inputs.isNotEmpty()) {
                item(key = "inputs") {
                    val titles = inputTitles(inputs)
                    val notConnected = stringResource(R.string.input_not_connected)
                    Column {
                        SectionTitle(stringResource(R.string.home_inputs), Modifier.padding(horizontal = ScreenPadding))
                        Spacer(Modifier.height(12.dp))
                        LazyRow(
                            modifier = Modifier.focusRestorer(),
                            contentPadding = PaddingValues(horizontal = ScreenPadding),
                            horizontalArrangement = Arrangement.spacedBy(16.dp),
                        ) {
                            itemsIndexed(inputs, key = { _, source -> source.id }) { index, source ->
                                InputTile(
                                    title = titles[index],
                                    icon = inputIcon(source.kind),
                                    onClick = { actions.openInput(source) },
                                    subtitle = source.device ?: notConnected.takeIf { !source.connected },
                                    dimmed = !source.connected,
                                )
                            }
                            if (vm.hasInputPicker) {
                                item(key = "all_inputs") {
                                    InputTile(
                                        title = stringResource(R.string.input_all),
                                        icon = Icons.Outlined.MoreHoriz,
                                        onClick = actions.openInputPicker,
                                    )
                                }
                            }
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun TopBar(
    use24h: Boolean,
    caption: String,
    updateText: String?,
    favorite: Boolean?,
    todayLine: String?,
    actions: HomeActions,
    notes: Int,
    profile: Profile?,
) {
    // Hours and minutes only; rememberNow lands on the minute, so the clock still turns on time.
    val now by rememberNow(60_000L)
    val locale = currentLocale()
    val time = ZonedDateTime.ofInstant(Instant.ofEpochMilli(now), ZoneId.systemDefault())
    Row(
        Modifier.fillMaxWidth().padding(horizontal = ScreenPadding),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Column {
            Text(timeText(time, use24h, locale), style = Type.clock)
            // The date opens the calendar; with the calendar widget off, today's next event sits beside it.
            Surface(
                onClick = actions.openCalendar,
                modifier = Modifier.offset(x = (-8).dp),
                shape = ClickableSurfaceDefaults.shape(RoundedCornerShape(10.dp)),
                colors = ClickableSurfaceDefaults.colors(
                    containerColor = Color.Transparent,
                    contentColor = Color.White,
                    focusedContainerColor = Color.White.copy(alpha = 0.2f),
                    focusedContentColor = Color.White,
                    pressedContainerColor = Color.White.copy(alpha = 0.28f),
                ),
                scale = ClickableSurfaceDefaults.scale(focusedScale = 1.04f),
            ) {
                Row(Modifier.padding(horizontal = 8.dp, vertical = 2.dp)) {
                    Text(longDate(time, locale), style = Type.date, color = Palette.TextSecondary)
                    if (todayLine != null) {
                        Text("  ·  ", style = Type.date, color = Palette.TextTertiary)
                        Text(todayLine, style = Type.date, color = Palette.Accent, maxLines = 1, overflow = TextOverflow.Ellipsis, modifier = Modifier.widthIn(max = 360.dp))
                    }
                }
            }
        }
        // Credit for the current wallpaper photo, kept up here so it never covers content.
        Text(
            caption,
            style = Type.caption,
            color = Palette.TextTertiary,
            maxLines = 2,
            overflow = TextOverflow.Ellipsis,
            textAlign = TextAlign.End,
            modifier = Modifier.weight(1f).padding(start = 32.dp, end = 20.dp),
        )
        if (updateText != null) {
            GlassButton(updateText, actions.update, icon = Icons.Outlined.SystemUpdateAlt, accent = true)
            Spacer(Modifier.width(14.dp))
        }
        if (favorite != null) {
            GlassIconButton(
                if (favorite) Icons.Filled.Favorite else Icons.Outlined.FavoriteBorder,
                stringResource(if (favorite) R.string.fav_remove else R.string.fav_add),
                actions.toggleFavorite,
            )
            Spacer(Modifier.width(14.dp))
        }
        // Radio, kitchen timer, notes and profile: each only while there is something to show.
        val graph = LocalContext.current.graph
        val radio by graph.radioPlayer.state.collectAsState()
        radio.station?.let { station ->
            GlassButton(station.name, actions.openRadio, icon = Icons.Outlined.Radio, accent = radio is RadioState.Playing, modifier = Modifier.widthIn(max = 220.dp))
            Spacer(Modifier.width(14.dp))
        }
        val kitchenEnd by graph.kitchenTimer.endsAt.collectAsState()
        kitchenEnd?.let { end ->
            val tick by rememberNow(1000L)
            val left = ((end - android.os.SystemClock.elapsedRealtime()).coerceAtLeast(0) + 999) / 1000
            // Read so the pill ticks with the clock.
            if (tick > 0) GlassButton(KitchenTimer.clock(left), actions.openQuick, icon = Icons.Outlined.Timer, accent = true)
            Spacer(Modifier.width(14.dp))
        }
        if (notes > 0) {
            GlassButton(notes.toString(), actions.openNotes, icon = Icons.Outlined.Checklist)
            Spacer(Modifier.width(14.dp))
        }
        if (profile != null) {
            GlassCard(onClick = actions.openProfiles, shape = CircleShape, focusedScale = 1.1f, modifier = Modifier.size(46.dp)) {
                Box(Modifier.size(46.dp), contentAlignment = Alignment.Center) { ProfileAvatar(profile, 34.dp) }
            }
            Spacer(Modifier.width(14.dp))
        }
        // The sleep timer, when it runs, shows how long is left.
        val timer = graph.sleepTimer
        val endsAt by timer.endsAt.collectAsState()
        val left = endsAt?.let { timer.minutesLeft() }
        if (left != null) {
            GlassButton(stringResource(R.string.sleep_short, left), actions.openQuick, icon = Icons.Outlined.Bedtime, accent = true)
        } else {
            GlassIconButton(Icons.Outlined.ToggleOn, stringResource(R.string.quick_title), actions.openQuick)
        }
        Spacer(Modifier.width(14.dp))
        GlassIconButton(Icons.Outlined.Search, stringResource(R.string.search_title), actions.search)
        Spacer(Modifier.width(14.dp))
        GlassIconButton(Icons.Outlined.Tune, stringResource(R.string.action_launcher_settings), actions.openLauncherSettings)
        Spacer(Modifier.width(14.dp))
        GlassIconButton(Icons.Outlined.Settings, stringResource(R.string.action_system_settings), actions.openSystemSettings)
    }
}
