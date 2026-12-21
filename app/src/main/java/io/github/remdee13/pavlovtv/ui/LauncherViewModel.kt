package io.github.remdee13.pavlovtv.ui

import android.app.Application
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import io.github.remdee13.pavlovtv.data.AppEntry
import io.github.remdee13.pavlovtv.data.AppLocale
import io.github.remdee13.pavlovtv.data.ChartRange
import io.github.remdee13.pavlovtv.data.Article
import io.github.remdee13.pavlovtv.data.CalendarItem
import io.github.remdee13.pavlovtv.data.CityInfo
import io.github.remdee13.pavlovtv.data.CustomFeed
import io.github.remdee13.pavlovtv.data.LauncherSettings
import io.github.remdee13.pavlovtv.data.Place
import io.github.remdee13.pavlovtv.data.RateSeries
import io.github.remdee13.pavlovtv.data.TvSource
import io.github.remdee13.pavlovtv.data.WallpaperKind
import io.github.remdee13.pavlovtv.data.OnlineSource
import io.github.remdee13.pavlovtv.wallpaper.RemoteImage
import io.github.remdee13.pavlovtv.wallpaper.WallpaperModel
import io.github.remdee13.pavlovtv.graph
import kotlinx.coroutines.FlowPreview
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.debounce
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.drop
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch
import java.time.LocalDate

@OptIn(FlowPreview::class)
class LauncherViewModel(app: Application) : AndroidViewModel(app) {
    private val g = app.graph

    val settings: StateFlow<LauncherSettings> = g.settings.flow
    val allApps: StateFlow<List<AppEntry>> = g.apps.apps

    val visibleApps: StateFlow<List<AppEntry>> = combine(allApps, settings) { apps, s ->
        apps.filter { it.key !in s.hidden && (s.showPhoneApps || it.isTv) }
    }.stateIn(viewModelScope, SharingStarted.Eagerly, emptyList())

    val favorites: StateFlow<List<AppEntry>> = combine(visibleApps, settings) { apps, s ->
        val byKey = apps.associateBy { it.key }
        (s.favorites ?: defaultFavorites(apps)).mapNotNull { byKey[it] }
    }.stateIn(viewModelScope, SharingStarted.Eagerly, emptyList())

    val hiddenApps: StateFlow<List<AppEntry>> = combine(allApps, settings) { apps, s ->
        apps.filter { it.key in s.hidden }
    }.stateIn(viewModelScope, SharingStarted.Eagerly, emptyList())

    val weather = g.weather.state
    val news = g.news.items
    val newsLoading = g.news.loading
    val recStatus = g.recommendations.status
    val allRecRows = g.recommendations.rows
    val recRows = combine(allRecRows, settings) { rows, s ->
        when {
            !s.showRecommendations -> emptyList()
            s.recOnlyWatchNext -> rows.filter { it.isWatchNext && it.id !in s.hiddenChannels }
            else -> rows.filter { it.id !in s.hiddenChannels }
        }
    }.stateIn(viewModelScope, SharingStarted.Eagerly, emptyList())
    val inputs: StateFlow<List<TvSource>> = combine(g.inputs.sources, settings) { sources, s ->
        if (s.showInputs) sources else emptyList()
    }.stateIn(viewModelScope, SharingStarted.Eagerly, emptyList())
    /** The TV's own input picker exists: worth an "All inputs" button next to the inputs. */
    val hasInputPicker: Boolean by lazy { g.inputs.hasPicker() }
    val wallpaper = g.wallpaper.current
    val photos = g.photos.photos
    val update = g.updates.state
    /** Addresses of online wallpapers already in favorites. */
    val favoriteUrls: StateFlow<Set<String>> = g.photos.sources

    private var saving = false

    /** Saves the online wallpaper on screen to favorites, or takes it out. [done]: true saved, false removed, null failed. */
    fun toggleFavoriteWallpaper(done: (Boolean?) -> Unit) {
        val image = wallpaper.value as? WallpaperModel.Image ?: return
        val url = image.data as? String ?: return
        toggleFavorite(RemoteImage(url, image.caption), done)
    }

    /** Heart on a picture of an online source: saves it, or takes it out of favorites. */
    fun toggleFavorite(image: RemoteImage, done: (Boolean?) -> Unit) {
        g.photos.savedFrom(image.url)?.let { file ->
            deletePhoto(file)
            done(false)
            return
        }
        if (saving) return
        saving = true
        viewModelScope.launch {
            val saved = try {
                runCatching { g.wallpaper.save(image) }.getOrNull() != null
            } finally {
                saving = false
            }
            done(if (saved) true else null)
        }
    }

    /** Puts this exact picture on the wallpaper for good: saved to favorites, so no random pick replaces it. */
    fun useOnlinePicture(image: RemoteImage, done: (Boolean) -> Unit) {
        if (saving) return
        saving = true
        viewModelScope.launch {
            val file = try {
                runCatching { g.wallpaper.save(image) }.getOrNull()
            } finally {
                saving = false
            }
            if (file != null) update { it.copy(wallpaper = it.wallpaper.copy(kind = WallpaperKind.PHOTO, photoPath = file.absolutePath)) }
            done(file != null)
        }
    }

    /** Today's pictures of an online source, for the picker. */
    suspend fun onlinePictures(source: OnlineSource): List<RemoteImage> = g.wallpaper.playlist(source).distinctBy { it.url }

    /** Favorites as wallpaper: the next one in order, no shuffling. */
    fun nextFavorite() = update { s ->
        val list = photos.value
        if (list.isEmpty()) return@update s
        val index = list.indexOfFirst { it.absolutePath == s.wallpaper.photoPath }
        s.copy(wallpaper = s.wallpaper.copy(kind = WallpaperKind.PHOTO, photoPath = list[(index + 1).mod(list.size)].absolutePath))
    }

    fun setFavoritesDaily(on: Boolean) {
        if (on) g.wallpaper.restartRotation()
        update { it.copy(wallpaper = it.wallpaper.copy(photoDaily = on)) }
    }
    val updatesSupported: Boolean get() = g.updates.supported

    fun checkForUpdate() = g.updates.check(manual = true)

    val language: String get() = AppLocale.effectiveLanguage(getApplication())

    init {
        // Re-fetch right away when the user changes cities, units or feeds.
        viewModelScope.launch {
            settings.map { Triple(it.weatherAuto, it.weatherPlace, it.extraPlaces to it.tempUnit) }
                .distinctUntilChanged().drop(1)
                .collect { g.weather.refresh(settings.value, force = true) }
        }
        viewModelScope.launch {
            settings.map { Triple(it.calendars, it.showHolidays, it.weatherAuto to (it.weatherPlace to it.extraPlaces)) }
                .distinctUntilChanged().drop(1)
                .collect { g.calendar.refresh(language) }
        }
        viewModelScope.launch {
            settings.map { Triple(it.newsSources, it.customFeeds, it.newsSearches) }
                .distinctUntilChanged().drop(1)
                // Several topics are often switched in a row: fetch once they settle.
                .debounce(1200)
                .collect { g.news.refresh(settings.value, language, force = true) }
        }
    }

    fun onResume() {
        g.apps.reload()
        g.inputs.refresh()
        g.updates.onResume()
        g.updates.checkIfDue(settings.value.checkUpdates)
        g.wallpaper.checkDaily()
        viewModelScope.launch { g.weather.refresh(settings.value) }
        viewModelScope.launch { g.news.refresh(settings.value, language) }
        viewModelScope.launch { g.recommendations.refresh(force = true) }
        viewModelScope.launch { g.calendar.refresh(language) }
    }

    /**
     * For a home screen left open for hours: fetches only what has grown old (weather after
     * 30 minutes, news after 20, a new picture of the day after midnight), so calling it often is cheap.
     */
    fun refreshStale() {
        g.wallpaper.checkDaily()
        g.updates.checkIfDue(settings.value.checkUpdates)
        viewModelScope.launch { g.weather.refresh(settings.value) }
        viewModelScope.launch { g.news.refresh(settings.value, language) }
        viewModelScope.launch { g.calendar.refresh(language) }
    }

    /** Moves when holidays or events arrive: calendar screens read [calendarItems] again. */
    val calendarVersion: StateFlow<Int> = g.calendar.version
    val calendarFailed: StateFlow<Set<String>> = g.calendar.failed

    fun calendarItems(from: LocalDate, to: LocalDate): List<CalendarItem> = g.calendar.items(from, to, settings.value)

    fun holidayCountries(): List<String> = g.calendar.countries(settings.value)

    fun ensureCalendarYear(year: Int) = viewModelScope.launch { g.calendar.ensureYear(year, language) }

    fun refreshCalendar() = viewModelScope.launch { g.calendar.refresh(language, force = true) }

    /** Checks an iCal address and adds it; the calendar's name, or null if it is not one. */
    suspend fun addCalendar(input: String): String? = g.calendar.add(input)

    fun refreshNews() = viewModelScope.launch { g.news.refresh(settings.value, language, force = true) }
    fun refreshWeather() = viewModelScope.launch { g.weather.refresh(settings.value, force = true) }

    suspend fun article(url: String): Article? = g.articles.load(url)

    suspend fun previewImage(url: String): String? = g.articles.previewImage(url)

    /** Coordinates for a clock that only knows its time zone. */
    suspend fun locatePlace(place: Place): Place? = g.localInfo.locate(place, language)

    suspend fun cityInfo(place: Place): CityInfo = g.localInfo.info(place, language)

    suspend fun currencyRates(): Map<String, Double>? = g.localInfo.rates()

    /** The last 24 hours of every pair asked for so far, for the widget, chips and screensaver. */
    val rateQuotes: StateFlow<Map<String, RateSeries>> = g.rates.quotes

    suspend fun refreshRates(ids: List<String>) = g.rates.refresh(ids)

    suspend fun rateSeries(id: String, range: ChartRange): RateSeries? = g.rates.series(id, range)
    fun refreshRecommendations() = viewModelScope.launch { g.recommendations.refresh(force = true) }

    /**
     * Finds a feed for whatever the user typed (site, page, RSS link) and adds it to their
     * sources. Returns the added feed, or null when no feed was found.
     */
    suspend fun addFeed(input: String): CustomFeed? {
        val feed = g.feedFinder.find(input) ?: return null
        g.settings.update { st -> st.copy(customFeeds = (st.customFeeds.filter { it.url != feed.url } + feed)) }
        return feed
    }

    fun update(transform: (LauncherSettings) -> LauncherSettings) {
        viewModelScope.launch { g.settings.update(transform) }
    }

    private fun currentFavoriteKeys(s: LauncherSettings): List<String> = s.favorites ?: favorites.value.map { it.key }

    fun toggleFavorite(app: AppEntry) = update { s ->
        val keys = currentFavoriteKeys(s)
        s.copy(favorites = if (app.key in keys) keys - app.key else keys + app.key)
    }

    fun moveFavorite(app: AppEntry, delta: Int) = update { s ->
        val keys = currentFavoriteKeys(s).toMutableList()
        val from = keys.indexOf(app.key)
        if (from < 0) return@update s
        val to = (from + delta).coerceIn(0, keys.lastIndex)
        keys.removeAt(from)
        keys.add(to, app.key)
        s.copy(favorites = keys)
    }

    fun hide(app: AppEntry) = update { s ->
        s.copy(hidden = (s.hidden + app.key).distinct(), favorites = s.favorites?.minus(app.key))
    }

    fun unhide(app: AppEntry) = update { s -> s.copy(hidden = s.hidden - app.key) }

    suspend fun searchPlaces(query: String): List<Place> = runCatching { g.geo.search(query, language) }.getOrDefault(emptyList())

    fun nextWallpaper() = g.wallpaper.next()

    fun deletePhoto(file: java.io.File) {
        g.photos.delete(file)
        if (settings.value.wallpaper.photoPath == file.absolutePath) {
            update { it.copy(wallpaper = it.wallpaper.copy(photoPath = g.photos.photos.value.firstOrNull()?.absolutePath.orEmpty())) }
        }
    }

    companion object {
        /** Popular streaming apps first, so a fresh install already looks useful. */
        private val preferred = listOf(
            "com.google.android.youtube.tv", "com.netflix.ninja", "com.amazon.amazonvideo.livingroom",
            "com.disney.disneyplus", "com.spotify.tv.android", "com.google.android.youtube.tvmusic",
            "com.plexapp.android", "org.xbmc.kodi", "tv.twitch.android.app", "com.liskovsoft.smarttubetv.beta",
        )

        fun defaultFavorites(apps: List<AppEntry>): List<String> {
            val tvApps = apps.filter { it.isTv }
            val first = preferred.filter { pkg -> tvApps.any { it.key == pkg } }
            val rest = tvApps.filter { !it.isSystem && it.key !in first }.map { it.key }
            val system = tvApps.filter { it.isSystem && it.key !in first }.map { it.key }
            return (first + rest + system).take(8)
        }
    }
}
