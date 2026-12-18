package io.github.remdee13.pavlovtv.search

import android.app.SearchManager
import android.content.Context
import android.content.Intent
import android.net.Uri
import android.speech.RecognizerIntent

/**
 * Matches what was said or typed against app and input names. Speech comes back in the
 * user's language, so "ютуб" has to find YouTube: both sides are transliterated to Latin
 * and reduced to their consonants, which survives most spellings of a brand name.
 */
object SearchMatch {
    private val CYRILLIC = mapOf(
        'а' to "a", 'б' to "b", 'в' to "v", 'г' to "g", 'д' to "d", 'е' to "e", 'ё' to "e", 'ж' to "zh",
        'з' to "z", 'и' to "i", 'й' to "i", 'к' to "k", 'л' to "l", 'м' to "m", 'н' to "n", 'о' to "o",
        'п' to "p", 'р' to "r", 'с' to "s", 'т' to "t", 'у' to "u", 'ф' to "f", 'х' to "h", 'ц' to "ts",
        'ч' to "ch", 'ш' to "sh", 'щ' to "sch", 'ъ' to "", 'ы' to "y", 'ь' to "", 'э' to "e", 'ю' to "yu", 'я' to "ya",
    )
    private val REPEATS = Regex("(.)\\1+")

    private fun plain(s: String) = s.lowercase().filter { it.isLetterOrDigit() }

    private fun latin(s: String) = buildString { s.lowercase().forEach { c -> append(CYRILLIC[c] ?: c) } }.filter { it.isLetterOrDigit() }

    /** "YouTube" and "ютуб" both become "tb"; "Netflix" and "нетфликс" both "ntflks". */
    private fun skeleton(s: String): String = latin(s)
        .replace("tch", "ch").replace("x", "ks").replace("ph", "f").replace("w", "v")
        .replace("ck", "k").replace("q", "k").replace("c", "k")
        .filter { it !in "aeiouy" }
        .replace(REPEATS, "$1")

    /** Lower is a better match; null is no match. */
    fun score(query: String, name: String): Int? {
        val q = plain(query)
        if (q.isEmpty()) return null
        val n = plain(name)
        when {
            n == q -> return 0
            n.startsWith(q) -> return 1
            name.lowercase().split(' ', '-', '_').any { plain(it).startsWith(q) } -> return 2
            q.length >= 2 && q in n -> return 3
        }
        val lq = latin(query)
        val ln = latin(name)
        if (lq.length >= 2 && lq in ln) return 4
        val sq = skeleton(query)
        if (sq.length < 2) return null
        val words = name.split(' ', '-', '_', '.').map(::skeleton)
        return if (skeleton(name).startsWith(sq) || words.any { it.length >= 2 && it.startsWith(sq) }) 5 else null
    }

    fun <T> rank(query: String, items: List<T>, limit: Int = 24, name: (T) -> String): List<T> =
        items.mapNotNull { item -> score(query, name(item))?.let { item to it } }
            // Equal matches: the shorter name is the likelier one ("YouTube" before "Smart YouTube TV").
            .sortedWith(compareBy({ it.second }, { name(it.first).length }, { name(it.first).lowercase() }))
            .take(limit)
            .map { it.first }
}

/** Where a query can go beyond PavlovTV, when the TV has the app for it. */
object SearchTargets {
    private const val YOUTUBE = "com.google.android.youtube.tv"

    fun voice(language: String): Intent = Intent(RecognizerIntent.ACTION_RECOGNIZE_SPEECH)
        .putExtra(RecognizerIntent.EXTRA_LANGUAGE_MODEL, RecognizerIntent.LANGUAGE_MODEL_WEB_SEARCH)
        .putExtra(RecognizerIntent.EXTRA_LANGUAGE, language)
        .putExtra(RecognizerIntent.EXTRA_MAX_RESULTS, 1)

    fun youtube(context: Context, query: String): Intent? =
        Intent(Intent.ACTION_VIEW, Uri.parse("https://www.youtube.com/results?search_query=" + Uri.encode(query)))
            .setPackage(YOUTUBE)
            .takeIf { it.resolveActivity(context.packageManager) != null }

    /** The TV's own search: Google TV / Android TV search on most sets. */
    fun everywhere(context: Context, query: String): Intent? =
        Intent(SearchManager.INTENT_ACTION_GLOBAL_SEARCH).putExtra(SearchManager.QUERY, query)
            .takeIf { it.resolveActivity(context.packageManager) != null }

    fun canListen(context: Context): Boolean = voice("en").resolveActivity(context.packageManager) != null
}
