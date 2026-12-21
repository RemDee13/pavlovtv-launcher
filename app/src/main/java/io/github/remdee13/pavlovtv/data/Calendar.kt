package io.github.remdee13.pavlovtv.data

import android.content.Context
import android.icu.util.ULocale
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import kotlinx.serialization.json.booleanOrNull
import java.io.File
import java.security.MessageDigest
import java.time.LocalDate
import java.time.Year
import java.time.ZoneId
import java.util.concurrent.ConcurrentHashMap

/** A calendar the user added by its iCal address (Google "secret address", iCloud, Outlook). */
@Serializable
data class CalendarFeed(val name: String, val url: String)

/**
 * Public holidays of the countries the user's cities are in (Nager.Date) and events from the
 * calendars they added. Files are kept on the TV, so the calendar still shows offline.
 * [version] moves whenever something new arrived; screens then ask [items] again.
 */
class CalendarRepository(context: Context, private val http: Http, private val store: SettingsStore) {
    private val dir = File(context.filesDir, "calendar").apply { mkdirs() }
    private val mutex = Mutex()
    private val feeds = ConcurrentHashMap<String, ICal.Parsed>()
    private val fetchedAt = ConcurrentHashMap<String, Long>()
    /** "TH-2026" -> that year's national holidays. */
    private val holidays = ConcurrentHashMap<String, List<Pair<LocalDate, String>>>()
    /** Names depend on the screen's language: a new language reads the saved files again. */
    private var holidayLanguage = ""
    private val _version = MutableStateFlow(0)
    val version: StateFlow<Int> = _version
    private val _failed = MutableStateFlow<Set<String>>(emptySet())
    /** Calendars whose address did not answer last time (shown in settings). */
    val failed: StateFlow<Set<String>> = _failed

    /** Countries for holidays: those of the main city and the other cities, at most [MAX_COUNTRIES]. */
    fun countries(settings: LauncherSettings): List<String> {
        val main = settings.weatherPlace?.timezone?.takeIf { !settings.weatherAuto && it.isNotEmpty() } ?: LocalInfoRepository.homeZone()
        return (listOf(main) + settings.extraPlaces.map { it.timezone })
            .mapNotNull { LocalInfoRepository.regionOf(it) }
            .distinct()
            .take(MAX_COUNTRIES)
    }

    /** Fetches what has grown old: holidays once a week, calendars every half hour. */
    suspend fun refresh(language: String, force: Boolean = false) = mutex.withLock {
        // The settings as saved right now, not as they were when this refresh was asked for:
        // a calendar added in between must not be taken for one that was removed.
        val settings = store.latest()
        var changed = false
        val year = LocalDate.now().year
        if (language != holidayLanguage) {
            holidayLanguage = language
            // Names follow the language: read every year already shown again, not only this one.
            for (key in holidays.keys.toList()) {
                val country = key.substringBefore('-')
                val y = key.substringAfter('-').toIntOrNull() ?: continue
                changed = loadHolidays(country, y, language, force = false, reread = true) || changed
            }
        }
        if (settings.showHolidays) {
            for (country in countries(settings)) {
                for (y in year..year + 1) changed = loadHolidays(country, y, language, force) || changed
            }
        }
        val wanted = settings.calendars.map { it.url }.toSet()
        // Calendars taken out: forget them and their copies, also those never read since the app started.
        (feeds.keys - wanted).forEach { url ->
            feeds.remove(url)
            fetchedAt.remove(url)
            changed = true
        }
        val keep = wanted.map { feedFile(it).name }.toSet()
        withContext(Dispatchers.IO) {
            dir.listFiles { f -> f.name.startsWith("feed_") && f.name !in keep }?.forEach { runCatching { it.delete() } }
        }
        val failed = HashSet<String>()
        for (feed in settings.calendars) {
            val fresh = System.currentTimeMillis() - (fetchedAt[feed.url] ?: 0) < FEED_AGE_MS
            if (fresh && !force && feeds.containsKey(feed.url)) continue
            val text = download(feed.url)
            val parsed = text?.let { parse(it) }
            if (text != null && parsed != null) {
                save(feed.url, text)
                feeds[feed.url] = parsed
                fetchedAt[feed.url] = System.currentTimeMillis()
                changed = true
            } else {
                failed += feed.url
                // Offline: the copy from last time, if there is one.
                if (!feeds.containsKey(feed.url)) {
                    val saved = withContext(Dispatchers.IO) { runCatching { feedFile(feed.url).readText() }.getOrNull() }
                    saved?.let { parse(it) }?.let {
                        feeds[feed.url] = it
                        changed = true
                    }
                }
            }
        }
        _failed.value = failed
        if (changed) _version.update { it + 1 }
    }

    /** The months the user browses to: holidays of another year on demand. */
    suspend fun ensureYear(year: Int, language: String) = mutex.withLock {
        val settings = store.current
        if (!settings.showHolidays || year !in Year.now().value - 1..Year.now().value + 2) return@withLock
        var changed = false
        for (country in countries(settings)) changed = loadHolidays(country, year, language, force = false) || changed
        if (changed) _version.update { it + 1 }
    }

    /** Holidays and events touching [from]..[to], in the TV's time zone, sorted by start. */
    fun items(from: LocalDate, to: LocalDate, settings: LauncherSettings, zone: ZoneId = ZoneId.systemDefault()): List<CalendarItem> {
        val out = ArrayList<CalendarItem>()
        if (settings.showHolidays) {
            val hidden = settings.hiddenHolidayCountries.toSet()
            for (country in countries(settings)) {
                if (country in hidden) continue
                for (year in from.year..to.year) {
                    holidays["$country-$year"].orEmpty().forEach { (date, name) ->
                        if (!date.isBefore(from) && !date.isAfter(to)) {
                            // The next midnight, not start + 24 h: some zones start summer time at midnight.
                            out += CalendarItem(name, true, date.atStartOfDay(zone), date.plusDays(1).atStartOfDay(zone), source = country, holiday = true)
                        }
                    }
                }
            }
        }
        for (feed in settings.calendars) {
            val parsed = feeds[feed.url] ?: continue
            out += ICal.expand(parsed.events, from, to, zone, feed.name)
        }
        out.sortWith(compareBy<CalendarItem> { it.start }.thenBy { !it.allDay }.thenBy { !it.holiday })
        return out
    }

    /**
     * Reads a calendar address the user gave and keeps it: its name on success, null if it is not
     * an iCal calendar or the list is full. Saved under the same lock as [refresh], so a refresh
     * never sees the calendar half added.
     */
    suspend fun add(input: String): String? {
        val url = normalize(input) ?: return null
        if (store.current.calendars.none { it.url == url } && store.current.calendars.size >= MAX_CALENDARS) return null
        val text = download(url) ?: return null
        val parsed = parse(text) ?: return null
        val name = (parsed.name ?: runCatching { java.net.URI(fetchable(url)).host.removePrefix("www.") }.getOrNull() ?: url).take(60)
        return mutex.withLock {
            var kept = false
            store.update { st ->
                when {
                    st.calendars.any { it.url == url } -> {
                        kept = true
                        st.copy(calendars = st.calendars.map { if (it.url == url) it.copy(name = name) else it })
                    }
                    st.calendars.size >= MAX_CALENDARS -> {
                        kept = false
                        st
                    }
                    else -> {
                        kept = true
                        st.copy(calendars = st.calendars + CalendarFeed(name, url))
                    }
                }
            }
            if (!kept) return@withLock null
            save(url, text)
            feeds[url] = parsed
            fetchedAt[url] = System.currentTimeMillis()
            _failed.update { it - url }
            _version.update { it + 1 }
            name
        }
    }

    /** The calendar's text, never kept in the HTTP cache: its address is a key to private events. */
    private suspend fun download(url: String): String? =
        runCatching { http.getString(fetchable(url), cache = false) }.getOrNull()?.takeIf { it.contains("BEGIN:VCALENDAR") }

    private suspend fun save(url: String, text: String) = withContext(Dispatchers.IO) { runCatching { feedFile(url).writeText(text) } }

    /** Null when the file breaks the parser: a bad calendar is reported, never a crash of the home screen. */
    private suspend fun parse(text: String): ICal.Parsed? =
        withContext(Dispatchers.Default) { runCatching { ICal.parse(text, ZoneId.systemDefault()) }.getOrNull() }

    /** [reread]: the names again from the saved file, for a new language. */
    private suspend fun loadHolidays(country: String, year: Int, language: String, force: Boolean, reread: Boolean = false): Boolean {
        val key = "$country-$year"
        val file = File(dir, "holidays_$key.json")
        val age = System.currentTimeMillis() - file.lastModified()
        if (!force && !reread && holidays.containsKey(key) && file.exists() && age < HOLIDAYS_AGE_MS) return false
        var body = if (!force && file.exists() && age < HOLIDAYS_AGE_MS) withContext(Dispatchers.IO) { runCatching { file.readText() }.getOrNull() } else null
        if (body == null) {
            body = runCatching { http.getString("https://date.nager.at/api/v3/PublicHolidays/$year/$country") }.getOrNull()
            if (body != null) withContext(Dispatchers.IO) { runCatching { file.writeText(body) } }
        }
        // Offline with an old copy: better than nothing.
        if (body == null) body = withContext(Dispatchers.IO) { runCatching { file.readText() }.getOrNull() }
        val list = body?.let { holidaysFrom(it, country, language) } ?: return false
        val before = holidays.put(key, list)
        return before != list
    }

    private fun holidaysFrom(body: String, country: String, language: String): List<Pair<LocalDate, String>>? = runCatching {
        // The local name when the screen speaks the country's language, the English one otherwise.
        val speaksIt = runCatching { ULocale.addLikelySubtags(ULocale("und_$country")).language == language }.getOrDefault(false)
        Http.json.parseToJsonElement(body).jsonArray.mapNotNull { e ->
            val o = e.jsonObject
            // National days only: regional ones would fill the month for big countries.
            if (o["global"]?.jsonPrimitive?.booleanOrNull == false) return@mapNotNull null
            val date = o.str("date")?.let { runCatching { LocalDate.parse(it) }.getOrNull() } ?: return@mapNotNull null
            val name = (if (speaksIt) o.str("localName") else o.str("name")) ?: o.str("name") ?: return@mapNotNull null
            date to name
        }.distinct()
    }.getOrNull()

    private fun feedFile(url: String) = File(dir, "feed_${sha1(url)}.ics")

    private fun sha1(s: String) = MessageDigest.getInstance("SHA-1").digest(s.toByteArray()).joinToString("") { "%02x".format(it) }.take(16)

    companion object {
        private const val FEED_AGE_MS = 30 * 60_000L
        private const val HOLIDAYS_AGE_MS = 7 * 24 * 60 * 60_000L
        private const val MAX_COUNTRIES = 4
        const val MAX_CALENDARS = 8

        /** webcal:// is how calendar apps share these links; it is plain https underneath. */
        private fun fetchable(url: String) = if (url.startsWith("webcal://", true)) "https://" + url.substring(9) else url

        /** The address as kept in settings, or null when it is not one. */
        fun normalize(input: String): String? {
            val text = input.trim()
            val url = when {
                // Plain http would send the secret address and the events over the network unencrypted.
                text.startsWith("webcal://", true) || text.startsWith("https://", true) -> text
                text.contains("://") -> return null
                text.contains('.') && !text.contains(' ') -> "https://$text"
                else -> return null
            }
            return url.takeIf { runCatching { java.net.URI(fetchable(it)).host }.getOrNull()?.isNotEmpty() == true }
        }

        /** 🇹🇭 for "TH". */
        fun flag(country: String): String =
            if (country.length != 2) "" else country.uppercase().map { Character.toChars(0x1F1E6 + (it - 'A')).concatToString() }.joinToString("")
    }
}
