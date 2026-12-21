package io.github.remdee13.pavlovtv.buttons

import android.os.Build
import android.os.SystemClock
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow

/**
 * "Turn the TV off in 30 minutes". Kept in memory only: a restart of the TV ends it anyway.
 * The buttons service counts down and, at the end, puts the TV to sleep the way the power
 * button does (the only way an app may); a minute before, it warns over any app.
 */
class SleepTimer {
    private val _endsAt = MutableStateFlow<Long?>(null)
    /** On the [SystemClock.elapsedRealtime] clock: changing the time on the TV does not move it. */
    val endsAt: StateFlow<Long?> = _endsAt

    fun set(minutes: Int?) {
        _endsAt.value = minutes?.let { SystemClock.elapsedRealtime() + it * 60_000L }
    }

    fun cancel() = set(null)

    /** Minutes left, rounded up; null when off. */
    fun minutesLeft(now: Long = SystemClock.elapsedRealtime()): Int? =
        _endsAt.value?.let { ((it - now).coerceAtLeast(0) + 59_999) / 60_000 }?.toInt()

    /** One remote button walks through the choices: off → 15 → 30 → 60 → 90 → 120 → off. */
    fun next(): Int? {
        val left = minutesLeft()
        val choice = if (left == null) STEPS.first() else STEPS.firstOrNull { it > left }
        set(choice)
        return choice
    }

    companion object {
        val STEPS = listOf(15, 30, 60, 90, 120)
        /** Putting the TV to sleep from the buttons service needs Android 9. */
        val supported: Boolean get() = Build.VERSION.SDK_INT >= Build.VERSION_CODES.P
        /** The warning comes this long before the end; any key in that minute cancels. */
        const val WARNING_MS = 60_000L
    }
}
