package io.github.remdee13.pavlovtv.data

import kotlinx.serialization.Serializable
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.jsonArray
import java.net.URI

/** An internet radio station from the Radio Browser catalog. */
@Serializable
data class RadioStation(
    val id: String,
    val name: String,
    val url: String,
    val favicon: String = "",
    val tags: String = "",
    val country: String = "",
    val codec: String = "",
    val bitrate: Int = 0,
)

/**
 * Stations from Radio Browser (radio-browser.info): a free, open catalog with no key.
 * "all.api" picks one of its mirrors. Only stations that passed the catalog's last check,
 * and only plain http(s) streams.
 */
class RadioRepository(private val http: Http) {
    private var countryCode: String? = null

    /** The most listened stations of the country the TV is in, or of the world. */
    suspend fun popular(): List<RadioStation> {
        val country = country()
        val list = if (country != null) {
            stations("$API/stations/bycountrycodeexact/${Http.encode(country)}?order=clickcount&reverse=true&hidebroken=true&limit=$LIMIT")
        } else {
            emptyList()
        }
        return list.ifEmpty { stations("$API/stations/topclick/$LIMIT?hidebroken=true") }
    }

    suspend fun search(query: String): List<RadioStation> {
        val q = query.trim().take(80)
        if (q.isEmpty()) return emptyList()
        val byName = stations("$API/stations/search?name=${Http.encode(q)}&order=clickcount&reverse=true&hidebroken=true&limit=$LIMIT")
        // "rock", "jazz", "news": a genre is a tag, not a name.
        return byName.ifEmpty { stations("$API/stations/search?tag=${Http.encode(q.lowercase())}&order=clickcount&reverse=true&hidebroken=true&limit=$LIMIT") }
    }

    private suspend fun country(): String? {
        countryCode?.let { return it }
        val code = runCatching { (http.getJson("https://get.geojs.io/v1/ip/country.json") as JsonObject).str("country") }.getOrNull()
            ?.uppercase()?.takeIf { it.length == 2 && it.all(Char::isLetter) }
        countryCode = code
        return code
    }

    private suspend fun stations(url: String): List<RadioStation> = runCatching {
        http.getJson(url).jsonArray.mapNotNull { (it as? JsonObject)?.let(::station) }.distinctBy { it.url }
    }.getOrDefault(emptyList())

    companion object {
        private const val API = "https://all.api.radio-browser.info/json"
        private const val LIMIT = 60

        fun station(o: JsonObject): RadioStation? {
            val id = o.str("stationuuid") ?: return null
            val name = o.str("name")?.trim()?.takeIf { it.isNotEmpty() } ?: return null
            val url = (o.str("url_resolved")?.takeIf { it.isNotBlank() } ?: o.str("url"))?.trim()?.takeIf(::playable) ?: return null
            return RadioStation(
                id = id,
                name = name.take(80),
                url = url,
                favicon = o.str("favicon")?.trim()?.takeIf { it.startsWith("https://") || it.startsWith("http://") }.orEmpty(),
                tags = o.str("tags").orEmpty().split(',').map { it.trim() }.filter { it.isNotEmpty() }.take(3).joinToString(" · "),
                country = o.str("countrycode").orEmpty(),
                codec = o.str("codec").orEmpty(),
                bitrate = o.num("bitrate")?.toInt() ?: 0,
            )
        }

        /** A stream the player may open: http or https only, nothing that reaches into the TV. */
        fun playable(url: String): Boolean {
            val scheme = runCatching { URI(url).scheme?.lowercase() }.getOrNull()
            return (scheme == "http" || scheme == "https") && url.length < 2000
        }
    }
}
