package io.github.remdee13.pavlovtv.data

import kotlinx.serialization.Serializable

/** One line of the notes or the shopping list on the TV. */
@Serializable
data class Note(val id: Long, val text: String, val done: Boolean = false)

/**
 * Notes and a shopping list, written on a phone or by voice and read on the TV.
 * Kept in the settings, so a settings backup carries them too.
 */
object Notes {
    const val MAX = 50
    const val MAX_LENGTH = 200
    private val SPACES = Regex("\\s+")
    /** "• milk", "- bread", "1. eggs": list marks a phone adds when a list is pasted. */
    private val BULLET = Regex("""^(?:[-*•·▪◦–—]|\d{1,2}[.)])\s+""")

    /** Each line of [text] becomes a note: a list pasted on the phone becomes one note per line. */
    fun add(list: List<Note>, text: String, now: Long = System.currentTimeMillis()): List<Note> {
        var next = maxOf(now, (list.maxOfOrNull { it.id } ?: 0L) + 1)
        val added = text.lines()
            .map { it.replace(SPACES, " ").trim().replace(BULLET, "").trim().take(MAX_LENGTH) }
            .filter { it.isNotEmpty() }
            .take((MAX - list.size).coerceAtLeast(0))
            .map { Note(next++, it) }
        return list + added
    }

    fun toggle(list: List<Note>, id: Long): List<Note> = list.map { if (it.id == id) it.copy(done = !it.done) else it }

    fun remove(list: List<Note>, id: Long): List<Note> = list.filterNot { it.id == id }

    fun clearDone(list: List<Note>): List<Note> = list.filterNot { it.done }
}
