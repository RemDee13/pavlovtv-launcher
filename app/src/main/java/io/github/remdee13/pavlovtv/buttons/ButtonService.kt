package io.github.remdee13.pavlovtv.buttons

import android.accessibilityservice.AccessibilityService
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.os.Build
import android.os.PowerManager
import android.os.SystemClock
import android.view.KeyEvent
import android.view.accessibility.AccessibilityEvent
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.Alarm
import androidx.compose.material.icons.outlined.Bedtime
import androidx.compose.material.icons.outlined.Event
import androidx.compose.material.icons.outlined.Timer
import io.github.remdee13.pavlovtv.MainActivity
import io.github.remdee13.pavlovtv.R
import io.github.remdee13.pavlovtv.data.AppLocale
import io.github.remdee13.pavlovtv.data.DailyReminders
import io.github.remdee13.pavlovtv.data.Reminders
import io.github.remdee13.pavlovtv.graph
import io.github.remdee13.pavlovtv.ui.theme.Palette
import io.github.remdee13.pavlovtv.ui.timeText
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.MainScope
import kotlinx.coroutines.cancel
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.time.LocalDateTime
import java.time.ZoneId
import java.time.ZonedDateTime

/**
 * Lets the remote buttons the user tied to PavlovTV screens work over any app. Android hands it
 * every key press before the app in front sees it; it keeps only the assigned ones and passes
 * everything else on untouched. It reads no screen content and sends nothing anywhere.
 *
 * While it is on, it also draws what must reach the user over other apps: calendar reminders (if
 * turned on in Settings), the daily reminders, the kitchen timer and the sleep timer's last-minute
 * warning; and, at the end of the sleep timer or from the phone remote's power button, puts the TV
 * to sleep the way a short press of the power button does.
 * Runs on the app's main thread, like [MainActivity], so it can use [ButtonHub] directly.
 */
class ButtonService : AccessibilityService() {
    private var scope: CoroutineScope? = null
    private var card: OverlayCard? = null
    /** The kitchen timer's countdown, top left. */
    private var pill: OverlayCard? = null
    private var showing = Showing.NONE
    private var hideJob: Job? = null
    /** The key that cancelled the sleep timer: its release and repeats are ours too. */
    private var swallow: Int? = null
    private val reminders = Reminders()
    /** Daily reminders already shown, by [DailyReminders.key]. */
    private val dailyShown = LinkedHashSet<String>()
    /** The reminder on screen, to bring back after a short message covered it, and until when it stays. */
    private var reminderCard: Triple<String, String, String?>? = null
    private var reminderUntil = 0L
    private var refreshJob: Job? = null

    private val screenOff = object : BroadcastReceiver() {
        override fun onReceive(context: Context, intent: Intent) {
            // Turned off by hand: the timer has done its job. Left running, it could come due during
            // the standby and turn the TV off right after the next time it is switched on.
            graph.sleepTimer.cancel()
            // Whoever entered the PIN for the settings has gone too.
            graph.pinGate.lock()
            hide()
        }
    }

    override fun attachBaseContext(base: Context) {
        super.attachBaseContext(AppLocale.wrap(base))
    }

    override fun onServiceConnected() {
        super.onServiceConnected()
        val scope = MainScope().also { scope = it }
        card = OverlayCard(this)
        pill = OverlayCard(this, android.view.Gravity.TOP or android.view.Gravity.START)
        current = this
        runCatching { registerReceiver(screenOff, IntentFilter(Intent.ACTION_SCREEN_OFF)) }
        scope.launch { watchSleepTimer() }
        scope.launch { watchReminders() }
        scope.launch { watchKitchenTimer() }
        scope.launch { watchDaily() }
    }

    override fun onDestroy() {
        if (current === this) current = null
        scope?.cancel()
        scope = null
        runCatching { unregisterReceiver(screenOff) }
        card?.destroy()
        card = null
        pill?.destroy()
        pill = null
        super.onDestroy()
    }

    override fun onKeyEvent(event: KeyEvent): Boolean {
        val graph = applicationContext.graph
        swallow?.let { code ->
            if (event.keyCode == code) {
                if (event.action == KeyEvent.ACTION_UP) swallow = null
                return true
            }
        }
        // A card that any button answers. A fresh press only: a key already held down when the card
        // came up belongs to the app below.
        if (event.action == KeyEvent.ACTION_DOWN && event.repeatCount == 0 && event.keyCode !in POWER_KEYS && answerCard()) {
            swallow = event.keyCode
            return true
        }
        val hub = graph.buttons
        // Settings is waiting for a key to assign: take it here, before the TV's own shortcuts can.
        hub.captureKey(event)?.let { return it }
        val action = RemoteButtons.find(graph.settings.current.buttons, event) ?: return false
        if (event.action == KeyEvent.ACTION_DOWN && event.repeatCount == 0) {
            when {
                // Over any app, PavlovTV's own screen included: one button walks through the times.
                action == RemoteAction.SLEEP_TIMER -> stepSleepTimer()
                // PavlovTV is in front: no need to start it again (that would pause and refresh it).
                hub.resumed -> hub.perform(action)
                // The TV's own input list, over whatever is playing: cancelling it goes back there.
                action == RemoteAction.INPUTS -> graph.inputs.openPicker(this)
                else -> {
                    hub.perform(action)
                    // A plain start: what to open went through the hub, not through the intent.
                    runCatching { startActivity(Intent(this, MainActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)) }
                }
            }
        }
        // The release, the repeats: all ours, so the app below never gets half a key press.
        return true
    }

    /**
     * "Any button" on a card that waits for one: it puts away the kitchen timer's and the daily
     * reminder's, and in the last minute of the sleep timer it means "still watching". True when
     * there was such a card, and the press goes no further. The phone remote asks too: its presses
     * do not come through [onKeyEvent].
     */
    fun answerCard(): Boolean = when (showing) {
        Showing.ALARM, Showing.DAILY -> {
            hide()
            true
        }
        Showing.SLEEP_WARNING -> {
            graph.sleepTimer.cancel()
            flash(getString(R.string.sleep_title), getString(R.string.sleep_cancelled))
            true
        }
        else -> false
    }

    private fun stepSleepTimer() {
        if (!SleepTimer.supported) {
            flash(getString(R.string.sleep_title), getString(R.string.sleep_unsupported))
            return
        }
        val minutes = graph.sleepTimer.next()
        flash(getString(R.string.sleep_title), if (minutes != null) getString(R.string.sleep_in, minutes) else getString(R.string.sleep_off))
    }

    /** Puts the TV to sleep at the end; a minute before, says so over whatever is on screen. */
    private suspend fun watchSleepTimer() {
        graph.sleepTimer.endsAt.collectLatest { end ->
            if (showing == Showing.SLEEP_WARNING) hide()
            if (end == null) return@collectLatest
            while (true) {
                val left = end - SystemClock.elapsedRealtime()
                if (left <= 0) break
                if (left <= SleepTimer.WARNING_MS && showing != Showing.SLEEP_WARNING) {
                    show(Showing.SLEEP_WARNING, getString(R.string.sleep_title), getString(R.string.sleep_warning), getString(R.string.sleep_warning_hint), Palette.Warm)
                }
                delay(left.coerceAtMost(TICK_MS))
            }
            hide()
            if (getSystemService(PowerManager::class.java)?.isInteractive != false && Build.VERSION.SDK_INT >= Build.VERSION_CODES.P) {
                performGlobalAction(GLOBAL_ACTION_LOCK_SCREEN)
            }
            // Last: clearing the timer ends this very block.
            graph.sleepTimer.cancel()
        }
    }

    /** The countdown in the corner while the kitchen timer runs; at the end a card and a few beeps. */
    private suspend fun watchKitchenTimer() {
        val timer = graph.kitchenTimer
        timer.endsAt.collectLatest { end ->
            pill?.hide()
            if (end == null) return@collectLatest
            pill?.show { TimerPill(end) }
            val left = end - SystemClock.elapsedRealtime()
            if (left > 0) delay(left)
            pill?.hide()
            val minutes = timer.minutes
            // Last: clearing the timer ends this very block.
            timer.cancel()
            show(
                Showing.ALARM,
                getString(R.string.timer_title),
                getString(R.string.timer_done, minutes),
                getString(R.string.timer_done_hint),
                Palette.Warm,
                hideAfter = ALARM_MS,
            )
            scope?.launch { beep(Showing.ALARM, rounds = 3) }
        }
    }

    /** Three short beeps, [rounds] times, while the card is up. Through the media volume: the TV may have no other. */
    private suspend fun beep(kind: Showing, rounds: Int) {
        val tone = runCatching { android.media.ToneGenerator(android.media.AudioManager.STREAM_MUSIC, 90) }.getOrNull() ?: return
        try {
            repeat(rounds) { round ->
                if (showing != kind) return
                repeat(3) {
                    tone.startTone(android.media.ToneGenerator.TONE_PROP_BEEP, 180)
                    delay(320)
                }
                if (round < rounds - 1) delay(BEEP_PAUSE_MS)
            }
        } finally {
            tone.release()
        }
    }

    /** Every half minute while the screen is on, when reminders are turned on. */
    private suspend fun watchReminders() {
        graph.settings.flow.map { it.calendarReminders }.distinctUntilChanged().collectLatest { on ->
            if (!on) return@collectLatest
            coroutineScope {
                var refreshedAt = 0L
                while (true) {
                    if (getSystemService(PowerManager::class.java)?.isInteractive != false) {
                        // PavlovTV may stay in the background for hours: keep the calendars current from here.
                        // On its own, so a slow download never holds up a reminder that is due.
                        if (refreshJob?.isActive != true && (refreshedAt == 0L || SystemClock.elapsedRealtime() - refreshedAt > REFRESH_MS)) {
                            refreshedAt = SystemClock.elapsedRealtime()
                            refreshJob = launch { quietly { graph.calendar.refresh(AppLocale.effectiveLanguage(this@ButtonService)) } }
                        }
                        // The sleep timer's warning keeps the corner; reminders wait for it to go.
                        if (showing !in URGENT) quietly { remind() }
                    }
                    delay(CHECK_MS)
                }
            }
        }
    }

    /** Every half minute while the screen is on, as long as a daily reminder is on. */
    private suspend fun watchDaily() {
        graph.settings.flow.map { s -> s.dailyReminders.any { it.on } }.distinctUntilChanged().collectLatest { any ->
            if (!any) return@collectLatest
            while (true) {
                if (getSystemService(PowerManager::class.java)?.isInteractive != false && showing !in URGENT) quietly { remindDaily() }
                delay(CHECK_MS)
            }
        }
    }

    private fun remindDaily() {
        val settings = graph.settings.current
        val zone = ZoneId.systemDefault()
        val now = LocalDateTime.now(zone)
        val due = DailyReminders.due(settings.dailyReminders, now, zone, dailyShown)
        val first = due.firstOrNull() ?: return
        val locale = resources.configuration.locales[0]
        val title = getString(R.string.daily_card_title, DailyReminders.clock(first.minute, settings.use24h, locale))
        val text = due.joinToString(" · ") { it.text }
        show(Showing.DAILY, title, text, getString(R.string.timer_done_hint), Palette.Accent, hideAfter = ALARM_MS)
        if (showing == Showing.DAILY) {
            due.forEach { dailyShown += DailyReminders.key(it, DailyReminders.occurrenceDay(it, now)) }
            while (dailyShown.size > MAX_DAILY_SHOWN) dailyShown.remove(dailyShown.first())
            scope?.launch { beep(Showing.DAILY, rounds = 1) }
        }
    }

    private suspend fun remind() {
        val settings = graph.settings.current
        val zone = ZoneId.systemDefault()
        val now = ZonedDateTime.now(zone)
        val items = withContext(Dispatchers.Default) { graph.calendar.items(now.toLocalDate(), now.toLocalDate().plusDays(1), settings, zone) }
        val due = reminders.due(items, now, settings.reminderMinutes)
        val first = due.firstOrNull() ?: return
        val minutes = ((first.start.toEpochSecond() - now.toEpochSecond() + 59) / 60).coerceAtLeast(1)
        val locale = resources.configuration.locales[0]
        val title = getString(R.string.reminder_in, minutes.toInt(), timeText(first.start, settings.use24h, locale))
        val text = due.joinToString(" · ") { it.title.ifEmpty { "—" } }
        val hint = first.location.takeIf { due.size == 1 && it.isNotBlank() }
        show(Showing.REMINDER, title, text, hint, Palette.Accent, hideAfter = REMINDER_MS)
        if (showing == Showing.REMINDER) {
            reminders.markShown(due)
            reminderCard = Triple(title, text, hint)
            reminderUntil = SystemClock.elapsedRealtime() + REMINDER_MS
        }
    }

    /** A short message; a reminder it covers comes back afterwards for the rest of its time. */
    private fun flash(title: String, text: String) {
        show(Showing.INFO, title, text, null, Palette.Accent, hideAfter = INFO_MS) {
            val card = reminderCard
            val left = reminderUntil - SystemClock.elapsedRealtime()
            if (card != null && left > 1_000) show(Showing.REMINDER, card.first, card.second, card.third, Palette.Accent, hideAfter = left) else hide()
        }
    }

    private fun show(
        kind: Showing,
        title: String,
        text: String,
        hint: String?,
        accent: androidx.compose.ui.graphics.Color,
        hideAfter: Long? = null,
        afterwards: () -> Unit = ::hide,
    ) {
        val card = card ?: return
        hideJob?.cancel()
        val icon = when (kind) {
            Showing.REMINDER -> Icons.Outlined.Event
            Showing.ALARM -> Icons.Outlined.Timer
            Showing.DAILY -> Icons.Outlined.Alarm
            else -> Icons.Outlined.Bedtime
        }
        card.show { OverlayMessage(icon, title, text, accent, hint) }
        showing = if (card.showing) kind else Showing.NONE
        if (hideAfter != null && showing != Showing.NONE) {
            hideJob = scope?.launch {
                delay(hideAfter)
                afterwards()
            }
        }
    }

    private fun hide() {
        hideJob?.cancel()
        hideJob = null
        card?.hide()
        if (showing == Showing.REMINDER) reminderCard = null
        showing = Showing.NONE
    }

    /** A failure here must never take the service (and the remote buttons) down. */
    private suspend fun quietly(block: suspend () -> Unit) {
        try {
            block()
        } catch (e: CancellationException) {
            throw e
        } catch (_: Exception) {
        }
    }

    override fun onAccessibilityEvent(event: AccessibilityEvent?) = Unit

    override fun onInterrupt() = Unit

    private enum class Showing { NONE, INFO, REMINDER, SLEEP_WARNING, ALARM, DAILY }

    companion object {
        /** The running service, for the phone remote's Back and Home. Main thread only. */
        var current: ButtonService? = null
            private set

        /** Cards that wait for the user: nothing else takes their place. */
        private val URGENT = setOf(Showing.SLEEP_WARNING, Showing.ALARM, Showing.DAILY)
        private val POWER_KEYS = setOf(KeyEvent.KEYCODE_POWER, KeyEvent.KEYCODE_TV_POWER, KeyEvent.KEYCODE_SLEEP, KeyEvent.KEYCODE_WAKEUP)
        private const val TICK_MS = 5_000L
        private const val CHECK_MS = 30_000L
        private const val REFRESH_MS = 15 * 60_000L
        private const val REMINDER_MS = 20_000L
        private const val INFO_MS = 3_000L
        private const val ALARM_MS = 60_000L
        private const val BEEP_PAUSE_MS = 15_000L
        private const val MAX_DAILY_SHOWN = 100
    }
}
