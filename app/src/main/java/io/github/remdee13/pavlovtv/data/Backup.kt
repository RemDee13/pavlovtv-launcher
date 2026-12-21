package io.github.remdee13.pavlovtv.data

import io.github.remdee13.pavlovtv.BuildConfig
import io.github.remdee13.pavlovtv.buttons.RemoteAction
import io.github.remdee13.pavlovtv.wallpaper.Gradients
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.decodeFromJsonElement
import kotlinx.serialization.json.encodeToJsonElement
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import java.time.OffsetDateTime
import java.time.temporal.ChronoUnit

/** What a backup file brings back: the settings and the UI language ("" follows the TV). */
data class Restored(val settings: LauncherSettings, val language: String)

/**
 * Settings as a small JSON file kept on a phone: before a TV reset, or to set up a second TV the
 * same way. Favorite pictures are files on the TV and are not part of it.
 */
object SettingsBackup {
    private const val APP = "PavlovTV"
    private const val FORMAT = 1
    const val FILE_NAME = "pavlovtv-settings.json"
    /** A real file is a few kilobytes. */
    const val MAX_SIZE = 256 * 1024

    private val json = Json {
        ignoreUnknownKeys = true
        encodeDefaults = false
        explicitNulls = false
        // A file from a newer version may name a choice this one lacks: that choice gets its default.
        coerceInputValues = true
        prettyPrint = true
    }

    fun export(settings: LauncherSettings, language: String): String = json.encodeToString(
        JsonObject.serializer(),
        JsonObject(
            mapOf(
                "app" to JsonPrimitive(APP),
                "format" to JsonPrimitive(FORMAT),
                "version" to JsonPrimitive(BuildConfig.VERSION_NAME),
                "saved" to JsonPrimitive(OffsetDateTime.now().truncatedTo(ChronoUnit.SECONDS).toString()),
                "language" to JsonPrimitive(language),
                // The parental lock stays on this TV: a file must not carry the PIN away or bring one in.
                "settings" to json.encodeToJsonElement(settings.copy(pinHash = null, lockedApps = emptyList(), lockSettings = false)),
            ),
        ),
    )

    /**
     * Null for anything that is not a PavlovTV backup. [keepPhoto] says whether a favorite picture
     * the file names is still on this TV (it is not, after a reset or on another TV).
     */
    fun parse(text: String, keepPhoto: (String) -> Boolean): Restored? = runCatching {
        if (text.length > MAX_SIZE) return null
        val root = json.parseToJsonElement(text).jsonObject
        if (root["app"]?.jsonPrimitive?.contentOrNull != APP) return null
        val settings = json.decodeFromJsonElement<LauncherSettings>(root["settings"]?.jsonObject ?: return null)
        val language = root["language"]?.jsonPrimitive?.contentOrNull.orEmpty()
        Restored(sanitize(settings, keepPhoto), language.takeIf { it.isEmpty() || it in AppLocale.nativeNames } ?: "")
    }.getOrNull()

    /** [restored] in place of [current], except the parental lock, which only its PIN changes. */
    fun applied(current: LauncherSettings, restored: LauncherSettings): LauncherSettings =
        restored.copy(pinHash = current.pinHash, lockedApps = current.lockedApps, lockSettings = current.lockSettings)

    /** Keeps a hand-edited or damaged file within what the screens expect. */
    private fun sanitize(s: LauncherSettings, keepPhoto: (String) -> Boolean): LauncherSettings {
        fun web(url: String) = url.startsWith("https://") || url.startsWith("http://")
        val photo = s.wallpaper.photoPath.takeIf { it.isNotEmpty() && keepPhoto(it) }.orEmpty()
        val places = s.extraPlaces.take(LauncherSettings.MAX_EXTRA_PLACES)
        val placeKeys = places.map { it.key }.toSet() + LauncherSettings.MAIN_CITY
        return s.copy(
            extraPlaces = places,
            clockStyles = s.clockStyles.filterKeys { it in placeKeys },
            newsSources = s.newsSources?.take(MAX_ITEMS),
            favorites = s.favorites?.take(MAX_ITEMS),
            hidden = s.hidden.take(MAX_ITEMS),
            hiddenChannels = s.hiddenChannels.take(MAX_ITEMS),
            // One button per action at most.
            buttons = s.buttons.distinctBy { it.action }.take(RemoteAction.entries.size),
            favoriteRates = s.favoriteRates?.take(LauncherSettings.MAX_RATES),
            newsSearches = s.newsSearches.take(NewsSearch.MAX),
            customFeeds = s.customFeeds.filter { web(it.url) }.take(MAX_FEEDS),
            calendars = s.calendars.filter { CalendarRepository.normalize(it.url) == it.url }
                .distinctBy { it.url }.take(CalendarRepository.MAX_CALENDARS).map { it.copy(name = it.name.take(60)) },
            hiddenHolidayCountries = s.hiddenHolidayCountries.take(MAX_ITEMS),
            wallpaper = s.wallpaper.copy(
                dim = s.wallpaper.dim.coerceIn(0, 80),
                gradient = s.wallpaper.gradient.mod(Gradients.presets.size),
                url = s.wallpaper.url.takeIf(::web).orEmpty(),
                // Pictures are not in the file: without the one it names, the picture of the day instead.
                photoPath = photo,
                kind = if (s.wallpaper.kind == WallpaperKind.PHOTO && photo.isEmpty()) WallpaperKind.ONLINE else s.wallpaper.kind,
            ),
            screensaver = s.screensaver.copy(intervalSec = s.screensaver.intervalSec.coerceIn(5, 3600)),
        )
    }

    private const val MAX_FEEDS = 50
    /** Far more than a TV has apps or channels; a list longer than this is not a real backup. */
    private const val MAX_ITEMS = 500
}
