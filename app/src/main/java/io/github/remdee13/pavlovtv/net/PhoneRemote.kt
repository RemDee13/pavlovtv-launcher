package io.github.remdee13.pavlovtv.net

import android.accessibilityservice.AccessibilityService
import android.content.Context
import android.content.IntentFilter
import android.content.BroadcastReceiver
import android.content.Intent
import android.media.AudioManager
import android.net.Uri
import android.os.Build
import android.os.SystemClock
import android.view.KeyEvent
import io.github.remdee13.pavlovtv.Graph
import io.github.remdee13.pavlovtv.MainActivity
import io.github.remdee13.pavlovtv.R
import io.github.remdee13.pavlovtv.buttons.ButtonService
import io.github.remdee13.pavlovtv.buttons.KitchenTimer
import io.github.remdee13.pavlovtv.buttons.TypingService
import io.github.remdee13.pavlovtv.data.AppLocale
import io.github.remdee13.pavlovtv.data.LauncherSettings
import io.github.remdee13.pavlovtv.data.Notes
import io.github.remdee13.pavlovtv.data.PhoneLinks
import io.github.remdee13.pavlovtv.net.LanServer.Companion.esc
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
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive

/**
 * The phone as a remote: Back, Home, play/pause, volume, typing into the TV's text fields, the
 * kitchen timer, the notes and the favorite apps, on one page opened from a QR code.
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
                request.method == "GET" && request.path == "notes" -> Response.json(notes(graph.settings.current).toString())
                request.method != "POST" -> Response.text(404, "not found")
                request.path == "key" -> answer(key(body))
                request.path == "type" -> answer(type(body))
                request.path == "enter" -> answer(enter())
                request.path == "youtube" -> answer(youtube(body))
                request.path == "open" -> answer(open(body))
                request.path == "launch" -> answer(launch(body))
                request.path == "timer" -> answer(timer(body))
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
        val fields = mutableMapOf<String, kotlinx.serialization.json.JsonElement>("ok" to JsonPrimitive(outcome == Outcome.OK))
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

    /** The favorite apps, in their home order, without the locked ones. */
    private fun apps(): JsonArray {
        val s = graph.settings.current
        val all = graph.apps.apps.value
        val byKey = all.associateBy { it.key }
        val keys = s.favorites ?: all.filter { it.isTv }.take(DEFAULT_APPS).map { it.key }
        return JsonArray(
            keys.mapNotNull { byKey[it] }
                .filter { it.key !in s.hidden && !locked(s, it.packageName) }
                .map { JsonObject(mapOf("key" to JsonPrimitive(it.key), "label" to JsonPrimitive(it.label))) },
        )
    }

    private fun notes(s: LauncherSettings) = JsonArray(
        s.notes.map { JsonObject(mapOf("id" to JsonPrimitive(it.id), "text" to JsonPrimitive(it.text), "done" to JsonPrimitive(it.done))) },
    )

    private fun localized(): Context = AppLocale.wrap(context)

    private val dpad: Boolean get() = Build.VERSION.SDK_INT >= 33

    private fun page(): String {
        val c = localized()
        val t = JsonObject(
            TEXTS.mapValues { (_, id) -> JsonPrimitive(c.getString(id)) } +
                mapOf("minutes" to JsonPrimitive(c.getString(R.string.remote_minutes))),
        )
        val title = esc(c.getString(R.string.remote_page_title))
        fun b(key: String, label: Int, wide: Boolean = false) =
            """<button class="k${if (wide) " w" else ""}" data-k="$key">${esc(c.getString(label))}</button>"""
        val arrows = if (!dpad) "" else """
<div class="pad"><span></span>${b("up", R.string.remote_up)}<span></span>${b("left", R.string.remote_left)}${b("ok", R.string.remote_ok)}${b("right", R.string.remote_right)}<span></span>${b("down", R.string.remote_down)}<span></span></div>"""
        val timers = KitchenTimer.STEPS.filter { it in setOf(5, 10, 15, 20, 30, 60) }
            .joinToString("") { """<button class="t" data-m="$it">${esc(c.getString(R.string.remote_minutes).replace("{n}", "$it"))}</button>""" }
        return """
<!doctype html><html><head><meta charset="utf-8"><meta name="viewport" content="width=device-width,initial-scale=1,user-scalable=no">
<title>$title</title>
<style>${LanServer.PAGE_STYLE}
body{align-items:flex-start}.card{margin:16px auto;padding:20px}
h2{font-size:15px;margin:22px 0 4px;opacity:.75;text-transform:uppercase;letter-spacing:.06em}
.g{display:grid;grid-template-columns:repeat(3,1fr);gap:10px}.g button,.pad button{margin:0;padding:14px 6px;font-size:15px}
.pad{display:grid;grid-template-columns:repeat(3,1fr);gap:10px;margin-bottom:10px}
.row{display:flex;flex-wrap:wrap;gap:8px}.row button{width:auto;flex:1 1 auto;margin:6px 0 0;padding:12px 14px;font-size:15px}
.t{flex:0 0 auto!important}
.sec{background:rgba(255,255,255,.18);color:#fff}
#n li,#a li{list-style:none;display:flex;align-items:center;gap:10px;padding:10px 4px;border-bottom:1px solid rgba(255,255,255,.15)}
#n,#a{padding:0}#n li span{flex:1}#n li.d span{text-decoration:line-through;opacity:.55}
#n input[type=checkbox]{width:22px;height:22px}
#n li b,#a li b{cursor:pointer;opacity:.7;padding:0 6px}#a li{cursor:pointer}
#s{position:sticky;top:0;padding:6px 0}
</style></head><body><div class="card">
<h1>$title</h1><div id="s"></div>
<h2>${esc(c.getString(R.string.remote_section_remote))}</h2>$arrows
<div class="g">${b("back", R.string.remote_back)}${b("home", R.string.remote_home)}${b("playpause", R.string.remote_play)}
${b("rewind", R.string.remote_rewind)}${b("previous", R.string.remote_previous)}${b("forward", R.string.remote_forward)}
${b("voldown", R.string.remote_vol_down)}${b("mute", R.string.remote_mute)}${b("volup", R.string.remote_vol_up)}</div>
<h2>${esc(c.getString(R.string.remote_section_type))}</h2>
<input id="x" type="text" autocomplete="off" placeholder="${esc(c.getString(R.string.remote_type_placeholder))}">
<div class="row"><button id="tv">${esc(c.getString(R.string.remote_type))}</button><button id="en" class="sec">${esc(c.getString(R.string.remote_enter))}</button></div>
<div class="row"><button id="yt" class="sec">${esc(c.getString(R.string.remote_youtube))}</button><button id="op" class="sec">${esc(c.getString(R.string.remote_open))}</button></div>
<p style="font-size:13px">${esc(c.getString(R.string.remote_type_hint))}</p>
<h2>${esc(c.getString(R.string.remote_section_timer))}</h2>
<div class="row">$timers<button class="t sec" data-m="0">${esc(c.getString(R.string.remote_timer_stop))}</button></div>
<h2>${esc(c.getString(R.string.remote_section_notes))}</h2>
<form id="nf"><input id="ni" type="text" autocomplete="off" placeholder="${esc(c.getString(R.string.remote_note_placeholder))}"><button type="submit">${esc(c.getString(R.string.remote_note_add))}</button></form>
<ul id="n"></ul><div class="row"><button id="nc" class="sec">${esc(c.getString(R.string.remote_note_clear))}</button></div>
<h2>${esc(c.getString(R.string.remote_section_apps))}</h2><ul id="a"></ul>
</div>
<script>
const T=$t,P=location.pathname.replace(/\/+$/,'');
const s=document.getElementById('s');let st;
function say(m){s.textContent=m||'';clearTimeout(st);if(m)st=setTimeout(()=>s.textContent='',4000)}
async function post(p,b){try{const r=await fetch(P+'/'+p,{method:'POST',body:b==null?'':String(b)});return await r.json()}catch(e){return{ok:false,text:T.failed}}}
async function go(p,b,okText){const d=await post(p,b);say(d.ok?(okText||''):(d.text||T.failed));return d}
document.querySelectorAll('.k').forEach(e=>e.onclick=()=>go('key',e.dataset.k));
const x=document.getElementById('x');let tt;
x.oninput=()=>{clearTimeout(tt);tt=setTimeout(()=>go('type',x.value),300)};
document.getElementById('tv').onclick=()=>go('type',x.value,T.typed);
document.getElementById('en').onclick=()=>go('enter','');
document.getElementById('yt').onclick=()=>{if(x.value.trim())go('youtube',x.value,T.opened)};
document.getElementById('op').onclick=()=>{if(x.value.trim())go('open',x.value,T.opened)};
document.querySelectorAll('.t').forEach(e=>e.onclick=()=>{const m=+e.dataset.m;go('timer',m,m?T.minutes.replace('{n}',m):T.timer_off)});
const n=document.getElementById('n');
function notes(list){n.innerHTML='';list.forEach(it=>{const li=document.createElement('li');if(it.done)li.className='d';
const c=document.createElement('input');c.type='checkbox';c.checked=it.done;c.onchange=async()=>notes(await post('note-toggle',it.id));
const t=document.createElement('span');t.textContent=it.text;const r=document.createElement('b');r.textContent='✕';r.onclick=async()=>notes(await post('note-remove',it.id));
li.append(c,t,r);n.appendChild(li)})}
document.getElementById('nf').onsubmit=async(e)=>{e.preventDefault();const v=document.getElementById('ni');if(!v.value.trim())return;notes(await post('note-add',v.value));v.value=''};
document.getElementById('nc').onclick=async()=>notes(await post('note-clear',''));
fetch(P+'/notes').then(r=>r.json()).then(notes).catch(()=>{});
const a=document.getElementById('a');
fetch(P+'/apps').then(r=>r.json()).then(list=>list.forEach(it=>{const li=document.createElement('li');li.textContent=it.label;li.onclick=()=>go('launch',it.key,T.opened);a.appendChild(li)})).catch(()=>{});
</script></body></html>
""".trimIndent()
    }

    private companion object {
        const val MAX_BODY = 8 * 1024
        const val MAX_TEXT = 500
        const val MAX_NOTE_BODY = 4000
        const val IDLE_MS = 30 * 60_000L
        const val DEFAULT_APPS = 8
        /** AccessibilityService.GLOBAL_ACTION_DPAD_* (Android 13). */
        const val GLOBAL_ACTION_DPAD_UP = 16
        const val GLOBAL_ACTION_DPAD_DOWN = 17
        const val GLOBAL_ACTION_DPAD_LEFT = 18
        const val GLOBAL_ACTION_DPAD_RIGHT = 19
        const val GLOBAL_ACTION_DPAD_CENTER = 20

        /** Texts the page's script needs, by the name it uses. */
        val TEXTS = mapOf(
            "failed" to R.string.remote_failed,
            "typed" to R.string.remote_typed,
            "opened" to R.string.remote_opened,
            "timer_off" to R.string.remote_timer_off,
        )
    }
}
