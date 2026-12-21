package io.github.remdee13.pavlovtv.data

import java.net.URI

/**
 * What the phone sent to the TV: a web link to open, or null for plain words (those go to search).
 * Only http and https: nothing that could reach into apps or files on the TV.
 */
object PhoneLinks {
    private val URL_IN_TEXT = Regex("""https?://[^\s<>"']+""", RegexOption.IGNORE_CASE)
    private val BARE_DOMAIN = Regex("""^(?:[a-z0-9](?:[a-z0-9-]{0,61}[a-z0-9])?\.)+[a-z]{2,24}(?::\d{1,5})?(?:[/?#]\S*)?$""", RegexOption.IGNORE_CASE)
    private val YOUTUBE_ID = Regex("""^[A-Za-z0-9_-]{6,20}$""")

    fun parse(input: String): String? {
        val text = input.trim()
        if (text.isEmpty() || text.length > MAX_LENGTH) return null
        // Shared from an app, a link often comes after a title: "Great video https://youtu.be/…".
        val found = URL_IN_TEXT.find(text)?.value?.trimEnd('.', ',', '!', '?', ';', ':')
            ?: text.takeIf { ' ' !in it && BARE_DOMAIN.matches(it) }?.let { "https://$it" }
            ?: return null
        val uri = runCatching { URI(found) }.getOrNull() ?: return null
        val scheme = uri.scheme?.lowercase()
        if (scheme != "http" && scheme != "https") return null
        val host = uri.host?.lowercase()?.takeIf { it.isNotEmpty() } ?: return null
        return youtube(host, uri) ?: uri.toString()
    }

    /** "youtube.com" for "https://www.youtube.com/watch?v=…": what the phone page shows as opened. */
    fun host(link: String): String =
        runCatching { URI(link).host }.getOrNull()?.removePrefix("www.")?.takeIf { it.isNotEmpty() } ?: link

    /**
     * The YouTube app on a TV knows "watch?v=" links; short, Shorts, live and mobile links become those,
     * so they open the video in the app instead of a browser.
     */
    private fun youtube(host: String, uri: URI): String? {
        val path = uri.rawPath.orEmpty()
        val id = when {
            host == "youtu.be" -> path.trim('/').substringBefore('/')
            host.endsWith("youtube.com") && (path.startsWith("/shorts/") || path.startsWith("/live/")) -> path.split('/').getOrNull(2)
            host == "m.youtube.com" || host == "music.youtube.com" -> return "https://www.youtube.com" + path + (uri.rawQuery?.let { "?$it" } ?: "")
            else -> return null
        }
        if (id == null || !YOUTUBE_ID.matches(id)) return null
        // Keep a start time ("t=90") if the link had one.
        val time = uri.rawQuery?.split('&')?.firstOrNull { it.startsWith("t=") }
        return "https://www.youtube.com/watch?v=$id" + (time?.let { "&$it" } ?: "")
    }

    private const val MAX_LENGTH = 2000
}
