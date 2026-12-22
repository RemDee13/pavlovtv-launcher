package io.github.remdee13.pavlovtv.buttons

import android.os.SystemClock
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow

/**
 * "Pizza in 15 minutes": a countdown in the corner over any app, and a card with a sound at the end.
 * Kept in memory only, like the sleep timer. The buttons service draws it over other apps.
 */
class KitchenTimer {
    private val _endsAt = MutableStateFlow<Long?>(null)
    /** On the [SystemClock.elapsedRealtime] clock. */
    val endsAt: StateFlow<Long?> = _endsAt
    /** How long it was set for, for the card at the end. */
    var minutes: Int = 0
        private set

    fun set(minutes: Int?) {
        val m = minutes?.takeIf { it > 0 }?.coerceAtMost(MAX_MINUTES)
        this.minutes = m ?: 0
        _endsAt.value = m?.let { SystemClock.elapsedRealtime() + it * 60_000L }
    }

    fun cancel() = set(null)

    fun secondsLeft(now: Long = SystemClock.elapsedRealtime()): Long? =
        _endsAt.value?.let { ((it - now).coerceAtLeast(0) + 999) / 1000 }

    companion object {
        val STEPS = listOf(1, 3, 5, 10, 15, 20, 30, 45, 60)
        const val MAX_MINUTES = 24 * 60

        /** "4:05", "1:02:30". */
        fun clock(seconds: Long): String {
            val h = seconds / 3600
            val m = seconds % 3600 / 60
            val s = seconds % 60
            return if (h > 0) "%d:%02d:%02d".format(h, m, s) else "%d:%02d".format(m, s)
        }
    }
}
