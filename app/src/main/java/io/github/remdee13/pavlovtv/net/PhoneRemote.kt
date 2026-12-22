package io.github.remdee13.pavlovtv.net

import android.accessibilityservice.AccessibilityService
import android.content.Context
import android.content.IntentFilter
import android.content.BroadcastReceiver
import android.content.Intent
import android.graphics.Bitmap
import android.media.AudioManager
import android.net.Uri
import android.os.Build
import android.os.SystemClock
import android.util.Base64
import android.view.KeyEvent
import androidx.core.graphics.drawable.toBitmap
import io.github.remdee13.pavlovtv.Graph
import io.github.remdee13.pavlovtv.MainActivity
import io.github.remdee13.pavlovtv.R
import io.github.remdee13.pavlovtv.buttons.ButtonService
import io.github.remdee13.pavlovtv.buttons.KitchenTimer
import io.github.remdee13.pavlovtv.buttons.TypingService
import io.github.remdee13.pavlovtv.data.AppEntry
import io.github.remdee13.pavlovtv.data.AppLocale
import io.github.remdee13.pavlovtv.data.DailyReminders
import io.github.remdee13.pavlovtv.data.LauncherSettings
import io.github.remdee13.pavlovtv.data.Notes
import io.github.remdee13.pavlovtv.data.PhoneLinks
import io.github.remdee13.pavlovtv.net.LanServer.Response
import io.github.remdee13.pavlovtv.search.SearchTargets
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import java.io.ByteArrayOutputStream

/**
 * The phone as a remote: power, Back, Home, play/pause, volume, typing into the TV's text fields,
 * the kitchen timer, the notes, the daily reminders and the favorite apps, on one page opened from
 * a QR code. The page itself is res/raw/phone_remote.html; [page] puts its texts in.
 *
 * Unlike the other phone pages it keeps working after its screen on the TV is closed, because it is
 * meant for use over other apps. It still ends on its own: half an hour after the last thing the
 * phone sent, when the TV goes to standby, or with "Stop" on the TV. Apps under the parental lock
 * are neither listed nor opened, and links one of them would take are refused: those need the PIN
 * on the TV.
 */
class PhoneRemote(private val context: Context, private val graph: Graph, private val scope: CoroutineScope) {
    private var server: LanServer? = null
    private var idle: Job? = null
    /** App pictures for the phone, as data URIs, while the page runs; by key and cover version. */
    private val art = mutableMapOf<String, Art?>()

    private class Art(val uri: String, val wide: Boolean)
    private val _address = MutableStateFlow<String?>(null)
    /** The page's address while it runs, for the QR code. */
    val address: StateFlow<String?> = _address

    /** Standby ends the page even when the buttons service, which also watches for it, is off. */
    private val screenOff = object : BroadcastReceiver() {
        override fun onReceive(c: Context, intent: Intent) = stop()
    }

    /** Starts the page if it is not running yet. Null without a network. Main thread. */
    fun start(): String? {
        _address.value?.let {
            touch()
            return it
        }
        val lan = LanServer(MAX_BODY) { request -> handle(request) }
        val url = runCatching { lan.start(scope) }.getOrNull() ?: return null
        server = lan
        _address.value = url
        runCatching { context.registerReceiver(screenOff, IntentFilter(Intent.ACTION_SCREEN_OFF)) }
        touch()
        return url
    }

    fun stop() {
        idle?.cancel()
        idle = null
        if (server != null) runCatching { context.unregisterReceiver(screenOff) }
        server?.stop()
        server = null
        _address.value = null
        art.clear()
    }

    private fun touch() {
        idle?.cancel()
        idle = scope.launch {
            delay(IDLE_MS)
            withContext(Dispatchers.Main) { stop() }
        }
    }

    private suspend fun handle(request: LanServer.Request): Response {
        touch()
        val body = request.body.toString(Charsets.UTF_8).trim()
        return withContext(Dispatchers.Main) {
            when {
                request.method == "GET" && request.path == "" -> Response.html(page())
                request.method == "GET" && request.path == "apps" -> Response.json(apps().toString())
                request.method == "GET" && request.path == "timer" -> Response.json(timerState().toString())
                request.method == "GET" && request.path == "notes" -> Response.json(notes(graph.settings.current).toString())
                request.method == "GET" && request.path == "daily" -> Response.json(daily(graph.settings.current).toString())
                request.method != "POST" -> Response.text(404, "not found")
                request.path == "key" -> answer(key(body))
                request.path == "type" -> answer(type(body))
                request.path == "enter" -> answer(enter())
                request.path == "youtube" -> answer(youtube(body))
                request.path == "open" -> answer(open(body))
                request.path == "launch" -> answer(launch(body))
                request.path == "timer" -> answer(timer(body))
                request.path.startsWith("daily-") -> {
                    val s = graph.settings.latest()
                    val list = when (request.path) {
                        "daily-add" -> {
                            val minute = DailyReminders.parseTime(body.substringBefore('\n'))
                            val text = body.substringAfter('\n', "").take(MAX_NOTE_BODY)
                            minute?.let { DailyReminders.add(s.dailyReminders, text, it) }
                        }
                        "daily-toggle" -> body.toLongOrNull()?.let { DailyReminders.toggle(s.dailyReminders, it) }
                        "daily-remove" -> body.toLongOrNull()?.let { DailyReminders.remove(s.dailyReminders, it) }
                        else -> null
                    } ?: return@withContext Response.text(400, "bad request")
                    graph.settings.update { it.copy(dailyReminders = list) }
                    Response.json(daily(s.copy(dailyReminders = list)).toString())
                }
                request.path.startsWith("note") -> {
                    val s = graph.settings.latest()
                    val notes = when (request.path) {
                        "note-add" -> Notes.add(s.notes, body.take(MAX_NOTE_BODY))
                        "note-toggle" -> body.toLongOrNull()?.let { Notes.toggle(s.notes, it) }
                        "note-remove" -> body.toLongOrNull()?.let { Notes.remove(s.notes, it) }
                        "note-clear" -> Notes.clearDone(s.notes)
                        else -> null
                    } ?: return@withContext Response.text(400, "bad request")
                    graph.settings.update { it.copy(notes = notes) }
                    Response.json(notes(s.copy(notes = notes)).toString())
                }
                else -> Response.text(404, "not found")
            }
        }
    }

    /** What the phone page shows after a button: done, or which text explains why not. */
    private enum class Outcome(val text: Int?) {
        OK(null),
        NEEDS_BUTTONS(R.string.remote_needs_buttons),
        NEEDS_TYPING(R.string.remote_needs_typing),
        NO_FIELD(R.string.remote_no_field),
        LOCKED(R.string.remote_locked),
        FAILED(R.string.remote_failed),
    }

    private fun answer(outcome: Outcome): Response {
        val text = outcome.text?.let { localized().getString(it) }
        val fields = mutableMapOf<String, JsonElement>("ok" to JsonPrimitive(outcome == Outcome.OK))
        if (text != null) fields["text"] = JsonPrimitive(text)
        return Response.json(JsonObject(fields).toString())
    }

    private fun key(name: String): Outcome {
        val audio = context.getSystemService(AudioManager::class.java) ?: return Outcome.FAILED
        fun media(code: Int): Outcome {
            val time = SystemClock.uptimeMillis()
            audio.dispatchMediaKeyEvent(KeyEvent(time, time, KeyEvent.ACTION_DOWN, code, 0))
            audio.dispatchMediaKeyEvent(KeyEvent(time, time, KeyEvent.ACTION_UP, code, 0))
            return Outcome.OK
        }
        fun volume(direction: Int): Outcome {
            audio.adjustStreamVolume(AudioManager.STREAM_MUSIC, direction, AudioManager.FLAG_SHOW_UI)
            return Outcome.OK
        }
        fun global(action: Int): Outcome {
            val service = ButtonService.current ?: return Outcome.NEEDS_BUTTONS
            return if (service.performGlobalAction(action)) Outcome.OK else Outcome.FAILED
        }
        return when (name) {
            "back" -> global(AccessibilityService.GLOBAL_ACTION_BACK)
            "home" -> global(AccessibilityService.GLOBAL_ACTION_HOME)
            "playpause" -> media(KeyEvent.KEYCODE_MEDIA_PLAY_PAUSE)
            "rewind" -> media(KeyEvent.KEYCODE_MEDIA_REWIND)
            "forward" -> media(KeyEvent.KEYCODE_MEDIA_FAST_FORWARD)
            "previous" -> media(KeyEvent.KEYCODE_MEDIA_PREVIOUS)
            "next" -> media(KeyEvent.KEYCODE_MEDIA_NEXT)
            "volup" -> volume(AudioManager.ADJUST_RAISE)
            "voldown" -> volume(AudioManager.ADJUST_LOWER)
            "mute" -> volume(AudioManager.ADJUST_TOGGLE_MUTE)
            // Standby, as a short press of the power button. Waking the TV again is beyond any app:
            // in standby it stops this page too.
            "power" -> if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.P) global(AccessibilityService.GLOBAL_ACTION_LOCK_SCREEN) else Outcome.FAILED
            // Arrows and OK through the service exist from Android 13 only.
            "up" -> if (dpad) global(GLOBAL_ACTION_DPAD_UP) else Outcome.FAILED
            "down" -> if (dpad) global(GLOBAL_ACTION_DPAD_DOWN) else Outcome.FAILED
            "left" -> if (dpad) global(GLOBAL_ACTION_DPAD_LEFT) else Outcome.FAILED
            "right" -> if (dpad) global(GLOBAL_ACTION_DPAD_RIGHT) else Outcome.FAILED
            "ok" -> if (dpad) global(GLOBAL_ACTION_DPAD_CENTER) else Outcome.FAILED
            else -> Outcome.FAILED
        }
    }

    private fun type(text: String): Outcome {
        val service = TypingService.current ?: return Outcome.NEEDS_TYPING
        return if (service.type(text.take(MAX_TEXT)) == TypingService.Result.TYPED) Outcome.OK else Outcome.NO_FIELD
    }

    private fun enter(): Outcome {
        val service = TypingService.current ?: return Outcome.NEEDS_TYPING
        return if (service.enter()) Outcome.OK else Outcome.NO_FIELD
    }

    private fun youtube(words: String): Outcome {
        val query = words.take(MAX_TEXT).trim()
        if (query.isEmpty()) return Outcome.FAILED
        val intent = SearchTargets.youtube(context, query) ?: return Outcome.FAILED
        if (lockedFor(intent)) return Outcome.LOCKED
        return start(intent)
    }

    /** A link opens in its app; words open PavlovTV's search, as on the "send from phone" page. */
    private fun open(input: String): Outcome {
        val link = PhoneLinks.parse(input)
        if (link == null) {
            val words = input.trim().take(MAX_TEXT)
            if (words.isEmpty()) return Outcome.FAILED
            graph.buttons.search(words)
            if (!graph.buttons.resumed) start(Intent(context, MainActivity::class.java))
            return Outcome.OK
        }
        val view = Intent(Intent.ACTION_VIEW, Uri.parse(link)).addCategory(Intent.CATEGORY_BROWSABLE)
        if (lockedFor(view)) return Outcome.LOCKED
        return start(view)
    }

    private fun launch(key: String): Outcome {
        val app = graph.apps.apps.value.firstOrNull { it.key == key } ?: return Outcome.FAILED
        if (locked(graph.settings.current, app.packageName)) return Outcome.LOCKED
        return if (graph.apps.launch(context, app)) Outcome.OK else Outcome.FAILED
    }

    private fun timer(minutes: String): Outcome {
        val m = minutes.toIntOrNull() ?: return Outcome.FAILED
        graph.kitchenTimer.set(m.takeIf { it > 0 })
        return if (m > 0 && ButtonService.current == null) Outcome.NEEDS_BUTTONS else Outcome.OK
    }

    /** Seconds left and the length it was set for, so the phone can count down on its own. */
    private fun timerState(): JsonObject {
        val left = graph.kitchenTimer.secondsLeft()
        return JsonObject(
            mapOf(
                "left" to (left?.let { JsonPrimitive(it) } ?: JsonNull),
                "total" to JsonPrimitive(if (left == null) 0 else graph.kitchenTimer.minutes * 60),
            ),
        )
    }

    private fun start(intent: Intent): Outcome =
        if (runCatching { context.startActivity(intent.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)) }.isSuccess) Outcome.OK else Outcome.FAILED

    private fun locked(s: LauncherSettings, packageName: String) = s.pinHash != null && packageName in s.lockedApps

    private fun lockedFor(intent: Intent): Boolean {
        val s = graph.settings.current
        if (s.pinHash == null || s.lockedApps.isEmpty()) return false
        val named = setOfNotNull(intent.`package`, intent.component?.packageName)
        val handlers = named.ifEmpty {
            runCatching {
                context.packageManager.queryIntentActivities(intent, android.content.pm.PackageManager.MATCH_DEFAULT_ONLY).map { it.activityInfo.packageName }.toSet()
            }.getOrDefault(emptySet())
        }
        return handlers.any { it in s.lockedApps }
    }

    /** The favorite apps, in their home order, without the locked ones, each with its TV banner or icon. */
    private suspend fun apps(): JsonArray {
        val s = graph.settings.current
        val all = graph.apps.apps.value
        val byKey = all.associateBy { it.key }
        val keys = s.favorites ?: all.filter { it.isTv }.take(DEFAULT_APPS).map { it.key }
        val list = keys.mapNotNull { byKey[it] }.filter { it.key !in s.hidden && !locked(s, it.packageName) }
        fun artKey(app: AppEntry) = "${app.key}|${graph.covers.version(app.key)}"
        val missing = list.filter { artKey(it) !in art }
        if (missing.isNotEmpty()) {
            val drawn = withContext(Dispatchers.IO) { missing.associate { artKey(it) to runCatching { draw(it) }.getOrNull() } }
            art.putAll(drawn)
        }
        return JsonArray(
            list.map { app ->
                val fields = mutableMapOf<String, JsonElement>("key" to JsonPrimitive(app.key), "label" to JsonPrimitive(app.label))
                art[artKey(app)]?.let {
                    fields["art"] = JsonPrimitive(it.uri)
                    fields["wide"] = JsonPrimitive(it.wide)
                }
                JsonObject(fields)
            },
        )
    }

    /** The user's cover, the app's TV banner, or its icon when it has neither, small enough to send with the list. */
    private fun draw(app: AppEntry): Art? {
        graph.covers.load(app.key, BANNER_W, BANNER_H)?.let { return Art(encode(it, Bitmap.CompressFormat.JPEG, "image/jpeg"), wide = true) }
        val pm = context.packageManager
        val info = runCatching { pm.getActivityInfo(app.component, 0) }.getOrNull()
        val banner = info?.let { runCatching { it.loadBanner(pm) }.getOrNull() }
            ?: runCatching { pm.getApplicationBanner(app.packageName) }.getOrNull()
        if (banner != null) {
            val bitmap = banner.toBitmap(BANNER_W, BANNER_H, Bitmap.Config.ARGB_8888)
            return Art(encode(bitmap, Bitmap.CompressFormat.JPEG, "image/jpeg"), wide = true)
        }
        val icon = info?.let { runCatching { it.loadIcon(pm) }.getOrNull() }
            ?: runCatching { pm.getApplicationIcon(app.packageName) }.getOrNull()
            ?: return null
        return Art(encode(icon.toBitmap(ICON_SIZE, ICON_SIZE, Bitmap.Config.ARGB_8888), Bitmap.CompressFormat.PNG, "image/png"), wide = false)
    }

    private fun encode(bitmap: Bitmap, format: Bitmap.CompressFormat, type: String): String {
        val out = ByteArrayOutputStream()
        // No recycle: toBitmap can hand back the drawable's own bitmap, which the system may share.
        bitmap.compress(format, 85, out)
        return "data:$type;base64," + Base64.encodeToString(out.toByteArray(), Base64.NO_WRAP)
    }

    private fun notes(s: LauncherSettings) = JsonArray(
        s.notes.map { JsonObject(mapOf("id" to JsonPrimitive(it.id), "text" to JsonPrimitive(it.text), "done" to JsonPrimitive(it.done))) },
    )

    private fun daily(s: LauncherSettings): JsonArray {
        val locale = localized().resources.configuration.locales[0]
        return JsonArray(
            s.dailyReminders.map {
                JsonObject(
                    mapOf(
                        "id" to JsonPrimitive(it.id),
                        "text" to JsonPrimitive(it.text),
                        "time" to JsonPrimitive(DailyReminders.clock(it.minute, s.use24h, locale)),
                        "on" to JsonPrimitive(it.on),
                    ),
                )
            },
        )
    }

    private fun localized(): Context = AppLocale.wrap(context)

    private val dpad: Boolean get() = Build.VERSION.SDK_INT >= 33

    /** The page from res/raw with its texts and this TV's buttons put in. */
    private fun page(): String {
        val c = localized()
        val texts = TEXTS.mapValues { (_, id) -> JsonPrimitive(c.getString(id)) } +
            ("lang" to JsonPrimitive(AppLocale.effectiveLanguage(context)))
        val data = "const T=${JsonObject(texts)},DPAD=$dpad,STEPS=${KitchenTimer.STEPS};"
        val template = context.resources.openRawResource(R.raw.phone_remote).use { it.readBytes().toString(Charsets.UTF_8) }
        return template.replace("/*DATA*/", data)
    }

    private companion object {
        const val MAX_BODY = 8 * 1024
        const val MAX_TEXT = 500
        const val MAX_NOTE_BODY = 4000
        const val IDLE_MS = 30 * 60_000L
        const val DEFAULT_APPS = 8
        const val BANNER_W = 320
        const val BANNER_H = 180
        const val ICON_SIZE = 96
        /** AccessibilityService.GLOBAL_ACTION_DPAD_* (Android 13). */
        const val GLOBAL_ACTION_DPAD_UP = 16
        const val GLOBAL_ACTION_DPAD_DOWN = 17
        const val GLOBAL_ACTION_DPAD_LEFT = 18
        const val GLOBAL_ACTION_DPAD_RIGHT = 19
        const val GLOBAL_ACTION_DPAD_CENTER = 20

        /** Texts the page needs, by the name it uses. */
        val TEXTS = mapOf(
            "title" to R.string.remote_page_title,
            "offline" to R.string.remote_offline,
            "back" to R.string.remote_back,
            "home" to R.string.remote_home,
            "ok" to R.string.remote_ok,
            "up" to R.string.remote_up,
            "down" to R.string.remote_down,
            "left" to R.string.remote_left,
            "right" to R.string.remote_right,
            "volup" to R.string.remote_vol_up,
            "voldown" to R.string.remote_vol_down,
            "mute" to R.string.remote_mute,
            "playpause" to R.string.remote_play,
            "rewind" to R.string.remote_rewind,
            "forward" to R.string.remote_forward,
            "previous" to R.string.remote_previous,
            "next" to R.string.remote_next,
            "power" to R.string.remote_power,
            "power_confirm" to R.string.remote_power_confirm,
            "power_done" to R.string.remote_power_done,
            "tab_remote" to R.string.remote_tab_remote,
            "tab_type" to R.string.remote_tab_type,
            "tab_timer" to R.string.remote_tab_timer,
            "tab_notes" to R.string.remote_tab_notes,
            "tab_apps" to R.string.remote_tab_apps,
            "section_type" to R.string.remote_section_type,
            "type_placeholder" to R.string.remote_type_placeholder,
            "type_hint" to R.string.remote_type_hint,
            "enter" to R.string.remote_enter,
            "youtube" to R.string.remote_youtube,
            "open" to R.string.remote_open,
            "section_timer" to R.string.remote_section_timer,
            "minutes" to R.string.remote_minutes,
            "timer_set" to R.string.remote_timer_set,
            "timer_custom" to R.string.remote_timer_custom,
            "timer_start" to R.string.remote_timer_start,
            "timer_stop" to R.string.remote_timer_stop,
            "timer_off" to R.string.remote_timer_off,
            "note_placeholder" to R.string.remote_note_placeholder,
            "note_add" to R.string.remote_note_add,
            "note_clear" to R.string.remote_note_clear,
            "notes_empty" to R.string.remote_notes_empty,
            "daily_section" to R.string.daily_section,
            "daily_hint" to R.string.remote_daily_hint,
            "daily_placeholder" to R.string.daily_placeholder,
            "daily_add" to R.string.daily_add,
            "daily_enabled" to R.string.daily_enabled,
            "typed" to R.string.remote_typed,
            "opened" to R.string.remote_opened,
            "failed" to R.string.remote_failed,
        )
    }
}
