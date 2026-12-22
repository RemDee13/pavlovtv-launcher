package io.github.remdee13.pavlovtv.data

import kotlinx.serialization.Serializable

/**
 * One person's home screen: their app row, hidden apps, wallpaper, look and news.
 * The rest (cities, rates, calendars, buttons, parental lock) is shared by the whole TV.
 */
@Serializable
data class Profile(
    val name: String,
    val color: Int = 0,
    val favorites: List<String>? = null,
    val hidden: List<String> = emptyList(),
    val wallpaper: WallpaperConfig = WallpaperConfig(),
    val uiStyle: UiStyle = UiStyle.GLASS,
    val newsSources: List<String>? = null,
    val customFeeds: List<CustomFeed> = emptyList(),
    val newsSearches: List<String> = emptyList(),
)

/**
 * The live settings always hold the active profile's values, so the rest of the app never needs
 * to know profiles exist. Switching saves those values into the profile being left and loads the
 * other one's. The copy kept for the active profile is only up to date after a switch.
 */
object Profiles {
    const val MAX = 6
    const val MAX_NAME = 20
    const val COLORS = 6

    /** The live values, as a profile called [name]. */
    fun snapshot(s: LauncherSettings, name: String, color: Int): Profile = Profile(
        name = name,
        color = color,
        favorites = s.favorites,
        hidden = s.hidden,
        wallpaper = s.wallpaper,
        uiStyle = s.uiStyle,
        newsSources = s.newsSources,
        customFeeds = s.customFeeds,
        newsSearches = s.newsSearches,
    )

    private fun load(s: LauncherSettings, p: Profile): LauncherSettings = s.copy(
        favorites = p.favorites,
        hidden = p.hidden,
        wallpaper = p.wallpaper,
        uiStyle = p.uiStyle,
        newsSources = p.newsSources,
        customFeeds = p.customFeeds,
        newsSearches = p.newsSearches,
    )

    fun active(s: LauncherSettings): Profile? = s.profiles.getOrNull(s.activeProfile)

    /** The profiles with the active one brought up to date. */
    private fun saved(s: LauncherSettings): List<Profile> =
        s.profiles.mapIndexed { i, p -> if (i == s.activeProfile) snapshot(s, p.name, p.color) else p }

    fun switch(s: LauncherSettings, to: Int): LauncherSettings {
        if (to == s.activeProfile || to !in s.profiles.indices) return s
        val profiles = saved(s)
        return load(s, profiles[to]).copy(profiles = profiles, activeProfile = to)
    }

    /**
     * A new profile that starts as a copy of the current home screen. The first one added also
     * turns the current setup into a profile, called [firstName].
     */
    fun add(s: LauncherSettings, name: String, firstName: String): LauncherSettings {
        val clean = cleanName(name)
        if (clean.isEmpty()) return s
        val base = if (s.profiles.isEmpty()) listOf(snapshot(s, cleanName(firstName).ifEmpty { "1" }, 0)) else s.profiles
        if (base.size >= MAX) return s
        val profiles = base.mapIndexed { i, p -> if (i == s.activeProfile.coerceIn(base.indices)) snapshot(s, p.name, p.color) else p }
        return s.copy(profiles = profiles + snapshot(s, clean, base.size % COLORS), activeProfile = s.activeProfile.coerceIn(base.indices))
    }

    fun rename(s: LauncherSettings, index: Int, name: String): LauncherSettings {
        val clean = cleanName(name)
        if (clean.isEmpty() || index !in s.profiles.indices) return s
        return s.copy(profiles = s.profiles.mapIndexed { i, p -> if (i == index) p.copy(name = clean) else p })
    }

    /** Removing the active profile switches to the first other one. With one left, profiles end. */
    fun remove(s: LauncherSettings, index: Int): LauncherSettings {
        if (index !in s.profiles.indices) return s
        val switched = if (index == s.activeProfile) switch(s, if (index == 0) 1 else 0) else s
        val profiles = saved(switched).filterIndexed { i, _ -> i != index }
        if (profiles.size <= 1) return switched.copy(profiles = emptyList(), activeProfile = 0)
        val active = switched.activeProfile.let { if (it > index) it - 1 else it }
        return switched.copy(profiles = profiles, activeProfile = active)
    }

    private fun cleanName(name: String) = name.replace(Regex("\\s+"), " ").trim().take(MAX_NAME)
}
