package io.github.remdee13.pavlovtv.net

import android.accessibilityservice.AccessibilityService
import android.content.Context
import android.content.Intent
import android.graphics.Bitmap
import android.media.AudioManager
import android.net.ConnectivityManager
import android.net.LinkProperties
import android.net.Network
import android.net.Uri
import android.os.Build
import android.os.PowerManager
import android.os.SystemClock
import android.util.Base64
import android.util.Log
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
import java.io.File

/**
 * The phone as a remote: arrows, OK, Back, Home, power, volume and playback, typing into the TV's
 * text fields, the kitchen timer, the notes, the daily reminders and the favorite apps, on one page.
 * The page itself is res/raw/phone_remote.html; [page] puts its texts in.
 *
 * Unlike the other phone pages it is there to stay: once the user has opened its QR code it runs
 * whenever the TV does, always at the same address ([PhoneRemoteStore], [LanName]), so a phone can
 * keep it on its home screen like an app. It ends with "Turn off" on the TV; "New link" locks out
 * the phones that had the old one. Apps under the parental lock are neither listed nor opened, and
 * links one of them would take are refused: those need the PIN on the TV.
 *
 * Arrows and OK work inside PavlovTV by themselves ([OwnKeys]). In other apps they need the TV's
 * debugging ([AdbLink]), which is up to the user; from Android 13 on, [ButtonService] will do.
 * Volume, playback, Back and Home work everywhere, the way Android lets any app do them.
 */
class PhoneRemote(private val context: Context, private val graph: Graph, private val scope: CoroutineScope) {
    private val store = PhoneRemoteStore(context)
    private val adb = AdbLink(File(context.noBackupFilesDir, "adb"), scope, context.applicationInfo.sourceDir) { Log.i("PavlovTV", it) }
    @Volatile private var server: LanServer? = null
    private var name: LanName? = null
    private var starting: Job? = null
    private var idle: Job? = null
    private var release: Job? = null
    /** App pictures for the phone, as data URIs, while it is in use; by key and cover version. */
    private val art = mutableMapOf<String, Art?>()

    private class Art(val uri: String, val wide: Boolean)

    private val _running = MutableStateFlow(false)
    val running: StateFlow<Boolean> = _running
    private val _address = MutableStateFlow<String?>(null)
    /** The page's address for the QR code, or null without a network. */
    val address: StateFlow<String?> = _address

    private val network = object : ConnectivityManager.NetworkCallback() {
        override fun onLinkPropertiesChanged(network: Network, properties: LinkProperties) = moved()
        override fun onLost(network: Network) = moved()
    }

    /** When the app starts, and so when the TV does: carries on if the user has it on. */
    fun resume() {
        if (store.enabled) start()
        // 0.9.0 kept a certificate for Google's remote service here, which turned out to refuse
        // the apps on the TV itself.
        scope.launch(Dispatchers.IO) { File(context.noBackupFilesDir, "tvremote").deleteRecursively() }
    }

    /** Turns the remote on, for good. Main thread. */
    fun start() {
        store.enabled = true
        if (_running.value) return
        _running.value = true
        val lan = LanServer(MAX_BODY, LanServer.Permanent(store.token, PORT)) { request -> handle(request) }
        server = lan
        starting = scope.launch(Dispatchers.IO) {
            // Right after an update the old copy may hold the port for a moment.
            while (!lan.listen(scope)) delay(RETRY_MS)
            // Turned off or given a new address at that very moment.
            if (server !== lan) lan.stop()
        }
        val connectivity = context.getSystemService(ConnectivityManager::class.java)
        if (runCatching { connectivity?.registerDefaultNetworkCallback(network) }.isFailure) moved()
        moved()
    }

    /** Turns the remote off until the user opens it on the TV again. */
    fun stop() {
        store.enabled = false
        halt()
    }

    /** A new address. The phones that have the old one can no longer control the TV. */
    fun renew() {
        halt()
        store.renew()
        start()
    }

    private fun halt() {
        if (!_running.value) return
        _running.value = false
        runCatching { context.getSystemService(ConnectivityManager::class.java)?.unregisterNetworkCallback(network) }
        starting?.cancel()
        server?.stop()
        server = null
        name?.stop()
        name = null
        _address.value = null
        rest()
    }

    /** The TV joined a network, left it, or got another address. */
    private fun moved() {
        scope.launch(Dispatchers.Main) {
            if (!_running.value) return@launch
            val lan = withContext(Dispatchers.IO) { LanServer.localAddress() }
            val url = lan?.let { "http://${it.hostAddress}:$PORT/${store.token}" }
            if (!_running.value || (url == _address.value && name != null)) return@launch
            _address.value = url
            name?.stop()
            name = lan?.let { LanName(context, store.name).apply { start(scope, it) } }
        }
    }

    /** Nobody has used the phone for a while: keep only the page itself. */
    private fun rest() {
        idle?.cancel()
        idle = null
        scope.launch(Dispatchers.IO) { adb.close() }
        art.clear()
    }

    private fun touch() {
        idle?.cancel()
        idle = scope.launch {
            delay(IDLE_MS)
            withContext(Dispatchers.Main) { rest() }
        }
    }

    private suspend fun handle(request: LanServer.Request): Response {
        touch()
        val body = request.body.toString(Charsets.UTF_8).trim()
        return withContext(Dispatchers.Main) {
            when {
                // Kept by the phone, so the remote opens even while the TV is off, and waits for it.
                // The page itself notices a newer version of PavlovTV and loads again.
                request.method == "GET" && request.path == "" -> Response.html(page(), keepSeconds = PAGE_KEEP_S)
                request.method == "GET" && request.path == "state" -> Response.json(state().toString())
                request.method == "GET" && request.path == "manifest.json" -> Response.json(manifest().toString())
                request.method == "GET" && request.path in ICONS -> icon(ICONS.getValue(request.path))
                request.method == "GET" && request.path == "apps" -> Response.json(apps().toString())
                request.method == "GET" && request.path == "timer" -> Response.json(timerState().toString())
                request.method == "GET" && request.path == "notes" -> Response.json(notes(graph.settings.current).toString())
                request.method == "GET" && request.path == "daily" -> Response.json(daily(graph.settings.current).toString())
                request.method != "POST" -> Response.text(404, "not found")
                request.path == "key" -> answer(key(body))
                request.path == "allow" -> {
                    adb.ask()
                    answer(Outcome.OK)
                }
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
        NEEDS_DEBUGGING(R.string.remote_needs_debugging),
        KEYBOARD(R.string.remote_keyboard),
        FAILED(R.string.remote_failed),
    }

    private fun answer(outcome: Outcome): Response {
        val text = outcome.text?.let { localized().getString(it) }
        val fields = mutableMapOf<String, JsonElement>("ok" to JsonPrimitive(outcome == Outcome.OK))
        if (text != null) fields["text"] = JsonPrimitive(text)
        return Response.json(JsonObject(fields).toString())
    }

    /** What the page needs to know every few seconds; asking also tells it the TV is there. */
    private suspend fun state(): JsonObject {
        val arrows = if (OwnKeys.window() != null) {
            "ready"
        } else {
            val link = adb.state()
            scope.launch { adb.warmUp() }
            when {
                link == AdbLink.State.READY || (dpad && ButtonService.current != null) -> "ready"
                link == AdbLink.State.ASK -> "ask"
                link == AdbLink.State.ASKING -> "asking"
                else -> "off"
            }
        }
        return JsonObject(
            mapOf(
                "v" to JsonPrimitive(version()),
                "arrows" to JsonPrimitive(arrows),
                "awake" to JsonPrimitive(awake()),
                "inputs" to JsonPrimitive(graph.inputs.hasPicker()),
            ),
        )
    }

    private fun awake() = context.getSystemService(PowerManager::class.java)?.isInteractive != false

    private suspend fun key(name: String): Outcome {
        // A reminder or a timer on the TV waits for "any button": this one counts.
        if (name != "power" && name != "ok-up" && ButtonService.current?.answerCard() == true) return Outcome.OK
        if (name == "input") return if (graph.inputs.openPicker(context)) Outcome.OK else Outcome.FAILED
        // Only a real power button wakes the TV up.
        if (name == "power" && !awake()) return if (adb.press(KeyEvent.KEYCODE_WAKEUP, Press.SHORT)) Outcome.OK else Outcome.FAILED
        val code = KEYS[name] ?: return Outcome.FAILED
        val press = when (name) {
            "ok-down" -> Press.DOWN
            "ok-up" -> Press.UP
            else -> Press.SHORT
        }
        if (name !in ARROWS) {
            if (name == "back" && OwnKeys.press(code, press)) return Outcome.OK
            val done = plainKey(name)
            return if (done == Outcome.OK || !adb.press(code, press)) done else Outcome.OK
        }
        val done = navigate(code, press)
        release?.cancel()
        // The phone may lose the network with OK held down: the TV must not hold it forever.
        if (done && press == Press.DOWN) release = scope.launch(Dispatchers.Main) {
            delay(MAX_HOLD_MS)
            navigate(code, Press.UP)
        }
        return when {
            done || press == Press.UP -> Outcome.OK
            // Our own text field with the TV's keyboard over it: there is a better way to type.
            OwnKeys.window() != null -> Outcome.KEYBOARD
            // Allowed, and yet it did not work.
            adb.state() == AdbLink.State.READY -> Outcome.FAILED
            else -> plainKey(name)
        }
    }

    private suspend fun navigate(code: Int, press: Press) = OwnKeys.press(code, press) || adb.press(code, press)

    /** What Android lets any app do, whatever is on the screen. */
    private fun plainKey(name: String): Outcome {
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
            "home" -> when {
                ButtonService.current != null -> global(AccessibilityService.GLOBAL_ACTION_HOME)
                OwnKeys.window() != null -> start(Intent(Intent.ACTION_MAIN).addCategory(Intent.CATEGORY_HOME))
                else -> Outcome.NEEDS_BUTTONS
            }
            "playpause" -> media(KeyEvent.KEYCODE_MEDIA_PLAY_PAUSE)
            "rewind" -> media(KeyEvent.KEYCODE_MEDIA_REWIND)
            "forward" -> media(KeyEvent.KEYCODE_MEDIA_FAST_FORWARD)
            "volup" -> volume(AudioManager.ADJUST_RAISE)
            "voldown" -> volume(AudioManager.ADJUST_LOWER)
            "mute" -> volume(AudioManager.ADJUST_TOGGLE_MUTE)
            // Standby, as a short press of the power button.
            "power" -> if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.P) global(AccessibilityService.GLOBAL_ACTION_LOCK_SCREEN) else Outcome.FAILED
            // Arrows and OK through the service exist from Android 13 only, and without holding.
            "up" -> if (dpad) global(GLOBAL_ACTION_DPAD_UP) else Outcome.NEEDS_DEBUGGING
            "down" -> if (dpad) global(GLOBAL_ACTION_DPAD_DOWN) else Outcome.NEEDS_DEBUGGING
            "left" -> if (dpad) global(GLOBAL_ACTION_DPAD_LEFT) else Outcome.NEEDS_DEBUGGING
            "right" -> if (dpad) global(GLOBAL_ACTION_DPAD_RIGHT) else Outcome.NEEDS_DEBUGGING
            "ok", "ok-down" -> if (dpad) global(GLOBAL_ACTION_DPAD_CENTER) else Outcome.NEEDS_DEBUGGING
            "ok-up" -> Outcome.OK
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

    /** Changes with every install and language: a phone with an older page loads it again. */
    private fun version(): String {
        val installed = runCatching { context.packageManager.getPackageInfo(context.packageName, 0).lastUpdateTime }.getOrDefault(0L)
        return installed.toString(36) + "-" + AppLocale.effectiveLanguage(context)
    }

    /** The page from res/raw with its texts and address put in. */
    private fun page(): String {
        val c = localized()
        val texts = TEXTS.mapValues { (_, id) -> JsonPrimitive(c.getString(id)) } +
            ("lang" to JsonPrimitive(AppLocale.effectiveLanguage(context)))
        val home = "http://${store.name}.local:$PORT/${store.token}"
        val data = "const T=${JsonObject(texts)},V=${JsonPrimitive(version())},HOME=${JsonPrimitive(home)},STEPS=${KitchenTimer.STEPS};"
        val template = context.resources.openRawResource(R.raw.phone_remote).use { it.readBytes().toString(Charsets.UTF_8) }
        return template.replace("/*DATA*/", data).replace("{{base}}", "/${store.token}").replace("{{title}}", LanServer.esc(c.getString(R.string.remote_app_name)))
    }

    /** Tells the phone's browser how to put the page on the home screen as an app of its own. */
    private fun manifest(): JsonObject {
        val base = "/${store.token}"
        val c = localized()
        fun picture(file: String, size: Int, purpose: String) = JsonObject(
            mapOf(
                "src" to JsonPrimitive("$base/$file"),
                "sizes" to JsonPrimitive("${size}x$size"),
                "type" to JsonPrimitive("image/png"),
                "purpose" to JsonPrimitive(purpose),
            ),
        )
        return JsonObject(
            mapOf(
                "name" to JsonPrimitive(c.getString(R.string.remote_page_title)),
                "short_name" to JsonPrimitive(c.getString(R.string.remote_app_name)),
                "start_url" to JsonPrimitive(base),
                "scope" to JsonPrimitive(base),
                "display" to JsonPrimitive("standalone"),
                "orientation" to JsonPrimitive("portrait"),
                "background_color" to JsonPrimitive("#0A1222"),
                "theme_color" to JsonPrimitive("#0A1222"),
                "icons" to JsonArray(
                    listOf(
                        picture("icon-192.png", 192, "any"),
                        picture("icon-512.png", 512, "any"),
                        picture("icon-512.png", 512, "maskable"),
                    ),
                ),
            ),
        )
    }

    private fun icon(resource: Int) =
        Response(200, "image/png", context.resources.openRawResource(resource).use { it.readBytes() }, keepSeconds = ICON_KEEP_S)

    private companion object {
        const val MAX_BODY = 8 * 1024
        const val MAX_TEXT = 500
        const val MAX_NOTE_BODY = 4000
        const val PORT = 8766
        const val RETRY_MS = 3_000L
        const val IDLE_MS = 5 * 60_000L
        const val MAX_HOLD_MS = 5_000L
        const val PAGE_KEEP_S = 365 * 24 * 3600
        const val ICON_KEEP_S = 24 * 3600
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

        /** What only a real remote can press in another app. */
        val ARROWS = setOf("up", "down", "left", "right", "ok", "ok-down", "ok-up")

        /** The page's buttons as remote keys. */
        val KEYS = mapOf(
            "up" to KeyEvent.KEYCODE_DPAD_UP,
            "down" to KeyEvent.KEYCODE_DPAD_DOWN,
            "left" to KeyEvent.KEYCODE_DPAD_LEFT,
            "right" to KeyEvent.KEYCODE_DPAD_RIGHT,
            "ok" to KeyEvent.KEYCODE_DPAD_CENTER,
            "ok-down" to KeyEvent.KEYCODE_DPAD_CENTER,
            "ok-up" to KeyEvent.KEYCODE_DPAD_CENTER,
            "back" to KeyEvent.KEYCODE_BACK,
            "home" to KeyEvent.KEYCODE_HOME,
            "volup" to KeyEvent.KEYCODE_VOLUME_UP,
            "voldown" to KeyEvent.KEYCODE_VOLUME_DOWN,
            "mute" to KeyEvent.KEYCODE_VOLUME_MUTE,
            "playpause" to KeyEvent.KEYCODE_MEDIA_PLAY_PAUSE,
            "rewind" to KeyEvent.KEYCODE_MEDIA_REWIND,
            "forward" to KeyEvent.KEYCODE_MEDIA_FAST_FORWARD,
            "power" to KeyEvent.KEYCODE_POWER,
        )

        val ICONS = mapOf(
            "icon-180.png" to R.raw.remote_icon_180,
            "icon-192.png" to R.raw.remote_icon_192,
            "icon-512.png" to R.raw.remote_icon_512,
        )

        /** Texts the page needs, by the name it uses. */
        val TEXTS = mapOf(
            "title" to R.string.remote_page_title,
            "offline" to R.string.remote_offline,
            "waiting" to R.string.remote_waiting,
            "gone" to R.string.remote_gone,
            "arrows_title" to R.string.remote_arrows_title,
            "arrows_ask" to R.string.remote_arrows_ask,
            "arrows_ask_button" to R.string.remote_arrows_ask_button,
            "arrows_asking" to R.string.remote_arrows_asking,
            "arrows_done" to R.string.remote_arrows_done,
            "arrows_off" to R.string.remote_arrows_off,
            "add_title" to R.string.remote_add_title,
            "add_iphone" to R.string.remote_add_iphone,
            "add_android" to R.string.remote_add_android,
            "add_done" to R.string.action_done,
            "power_on" to R.string.remote_power_on,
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
            "input" to R.string.remote_input,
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
