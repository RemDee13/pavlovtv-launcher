package io.github.remdee13.pavlovtv.data

import android.app.AppOpsManager
import android.app.usage.UsageEvents
import android.app.usage.UsageStatsManager
import android.content.Context
import android.os.Build
import android.os.Process
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.time.Instant
import java.time.LocalDate
import java.time.ZoneId

/** One entry of Android's usage history: an app came to the front, left it, or the screen went off. */
data class UsageEvent(val time: Long, val kind: Kind, val packageName: String = "") {
    enum class Kind { FRONT, AWAY, SCREEN_OFF }
}

/** How long each app was on screen, day by day. */
data class ScreenWeek(
    /** Oldest first, today last. */
    val days: List<Pair<LocalDate, Long>>,
    val today: List<Pair<String, Long>>,
    val week: List<Pair<String, Long>>,
)

/** Adds up the time each app was in front from Android's usage events. No network, nothing stored. */
object ScreenTimeCalc {
    /**
     * Milliseconds per app per day from [from] to [now]. An app already in front when the history
     * starts counts from [from]; the app in front now counts up to [now]. [ignore]: PavlovTV itself
     * (the home screen and the screensaver are not watching anything).
     */
    fun perDay(events: List<UsageEvent>, from: Long, now: Long, zone: ZoneId, ignore: Set<String>): Map<LocalDate, Map<String, Long>> {
        val result = HashMap<LocalDate, HashMap<String, Long>>()
        fun add(pkg: String, start: Long, end: Long) {
            if (pkg in ignore || end <= start) return
            var t = start.coerceAtLeast(from)
            val stop = end.coerceAtMost(now)
            while (t < stop) {
                val day = Instant.ofEpochMilli(t).atZone(zone).toLocalDate()
                val dayEnd = day.plusDays(1).atStartOfDay(zone).toInstant().toEpochMilli()
                val part = minOf(stop, dayEnd) - t
                val map = result.getOrPut(day) { HashMap() }
                map[pkg] = (map[pkg] ?: 0L) + part
                t += part
            }
        }
        var current: Pair<String, Long>? = null
        var seenAny = false
        for (e in events.sortedBy { it.time }) {
            if (e.time > now) break
            when (e.kind) {
                UsageEvent.Kind.FRONT -> {
                    val open = current
                    if (open == null || open.first != e.packageName) {
                        if (open != null) add(open.first, open.second, e.time)
                        current = e.packageName to e.time
                    }
                }
                UsageEvent.Kind.AWAY -> {
                    val open = current
                    when {
                        open != null && open.first == e.packageName -> {
                            add(open.first, open.second, e.time)
                            current = null
                        }
                        // In front since before the history starts.
                        open == null && !seenAny -> add(e.packageName, from, e.time)
                    }
                }
                UsageEvent.Kind.SCREEN_OFF -> {
                    current?.let { add(it.first, it.second, e.time) }
                    current = null
                }
            }
            seenAny = true
        }
        current?.let { add(it.first, it.second, now) }
        return result
    }

    /** Biggest first. */
    fun top(map: Map<String, Long>, minMs: Long = 60_000L): List<Pair<String, Long>> =
        map.filterValues { it >= minMs }.toList().sortedByDescending { it.second }
}

/**
 * Android keeps the usage history; reading it needs "Usage access", which the user grants in the
 * TV's settings (or with adb). PavlovTV only reads it, on this screen, and keeps nothing.
 */
class ScreenTimeRepository(private val context: Context) {
    fun hasAccess(): Boolean = runCatching {
        val ops = context.getSystemService(AppOpsManager::class.java)
        val mode = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
            ops.unsafeCheckOpNoThrow(AppOpsManager.OPSTR_GET_USAGE_STATS, Process.myUid(), context.packageName)
        } else {
            @Suppress("DEPRECATION")
            ops.checkOpNoThrow(AppOpsManager.OPSTR_GET_USAGE_STATS, Process.myUid(), context.packageName)
        }
        mode == AppOpsManager.MODE_ALLOWED
    }.getOrDefault(false)

    /** The last seven days, today included. Null without access. */
    suspend fun week(zone: ZoneId = ZoneId.systemDefault()): ScreenWeek? = withContext(Dispatchers.IO) {
        if (!hasAccess()) return@withContext null
        val stats = context.getSystemService(UsageStatsManager::class.java) ?: return@withContext null
        val today = LocalDate.now(zone)
        val first = today.minusDays(DAYS - 1L)
        val from = first.atStartOfDay(zone).toInstant().toEpochMilli()
        val now = System.currentTimeMillis()
        val events = ArrayList<UsageEvent>()
        runCatching {
            val raw = stats.queryEvents(from, now)
            val e = UsageEvents.Event()
            while (raw.hasNextEvent()) {
                raw.getNextEvent(e)
                val kind = when (e.eventType) {
                    UsageEvents.Event.MOVE_TO_FOREGROUND -> UsageEvent.Kind.FRONT
                    UsageEvents.Event.MOVE_TO_BACKGROUND -> UsageEvent.Kind.AWAY
                    SCREEN_NON_INTERACTIVE, DEVICE_SHUTDOWN -> UsageEvent.Kind.SCREEN_OFF
                    else -> null
                } ?: continue
                events += UsageEvent(e.timeStamp, kind, e.packageName.orEmpty())
            }
        }
        val perDay = ScreenTimeCalc.perDay(events, from, now, zone, setOf(context.packageName))
        val week = HashMap<String, Long>()
        perDay.values.forEach { day -> day.forEach { (pkg, ms) -> week[pkg] = (week[pkg] ?: 0L) + ms } }
        ScreenWeek(
            days = (0 until DAYS).map { first.plusDays(it.toLong()) }.map { it to (perDay[it]?.values?.sum() ?: 0L) },
            today = ScreenTimeCalc.top(perDay[today].orEmpty()),
            week = ScreenTimeCalc.top(week),
        )
    }

    private companion object {
        const val DAYS = 7
        /** UsageEvents.Event.SCREEN_NON_INTERACTIVE and DEVICE_SHUTDOWN (Android 9 and later). */
        const val SCREEN_NON_INTERACTIVE = 16
        const val DEVICE_SHUTDOWN = 26
    }
}
