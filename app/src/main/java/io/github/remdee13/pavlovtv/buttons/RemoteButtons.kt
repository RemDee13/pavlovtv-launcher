package io.github.remdee13.pavlovtv.buttons

import android.content.ComponentName
import android.content.Context
import android.os.SystemClock
import android.provider.Settings
import android.view.KeyEvent
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.SharedFlow
import kotlinx.serialization.Serializable
import java.util.Locale

/** What a remote button can open. */
@Serializable
enum class RemoteAction { ALL_APPS, SEARCH, NEWS, WEATHER, CLOCKS, RATES, CALENDAR, INPUTS, QUICK, SLEEP_TIMER, SETTINGS }

/**
 * A remote button tied to an action. [keyCode] is Android's; vendor keys Android has no name for
 * come as KEYCODE_UNKNOWN, and then only the remote's own [scanCode] tells them apart.
 * [action] is a [RemoteAction] name, kept as text: an action a later version drops must not
 * make the whole settings file unreadable.
 */
@Serializable
data class ButtonBinding(val action: String, val keyCode: Int, val scanCode: Int = 0) {
    val remoteAction: RemoteAction? get() = RemoteAction.entries.firstOrNull { it.name == action }
}

object RemoteButtons {
    /** Keys the remote cannot do without: moving around, OK, Back, Home, power and volume. */
    private val RESERVED = setOf(
        KeyEvent.KEYCODE_DPAD_UP, KeyEvent.KEYCODE_DPAD_DOWN, KeyEvent.KEYCODE_DPAD_LEFT, KeyEvent.KEYCODE_DPAD_RIGHT,
        KeyEvent.KEYCODE_DPAD_CENTER, KeyEvent.KEYCODE_ENTER, KeyEvent.KEYCODE_NUMPAD_ENTER,
        KeyEvent.KEYCODE_BACK, KeyEvent.KEYCODE_ESCAPE, KeyEvent.KEYCODE_HOME,
        KeyEvent.KEYCODE_POWER, KeyEvent.KEYCODE_TV_POWER, KeyEvent.KEYCODE_SLEEP, KeyEvent.KEYCODE_WAKEUP,
        KeyEvent.KEYCODE_VOLUME_UP, KeyEvent.KEYCODE_VOLUME_DOWN, KeyEvent.KEYCODE_VOLUME_MUTE,
    )

    /** Can be tied to an action: not one of the keys above, and recognizable later. */
    fun assignable(event: KeyEvent): Boolean =
        event.keyCode !in RESERVED && (event.keyCode != KeyEvent.KEYCODE_UNKNOWN || event.scanCode != 0)

    fun matches(binding: ButtonBinding, event: KeyEvent): Boolean =
        if (binding.keyCode != KeyEvent.KEYCODE_UNKNOWN) binding.keyCode == event.keyCode
        // A nameless vendor key: only nameless keys with the same scan code, never a real key of
        // another device (a keyboard) that happens to share it.
        else event.keyCode == KeyEvent.KEYCODE_UNKNOWN && binding.scanCode != 0 && binding.scanCode == event.scanCode

    fun find(bindings: List<ButtonBinding>, event: KeyEvent): RemoteAction? =
        if (bindings.isEmpty()) null else bindings.firstOrNull { matches(it, event) && it.remoteAction != null }?.remoteAction

    fun binding(action: RemoteAction, keyCode: Int, scanCode: Int) =
        ButtonBinding(action.name, keyCode, if (keyCode == KeyEvent.KEYCODE_UNKNOWN) scanCode else 0)

    /** Ties [action] to the pressed key, taking the key away from any other action. */
    fun assign(bindings: List<ButtonBinding>, action: RemoteAction, keyCode: Int, scanCode: Int): List<ButtonBinding> {
        val binding = binding(action, keyCode, scanCode)
        return bindings.filter { it.action != action.name && !sameKey(it, binding) } + binding
    }

    private fun sameKey(a: ButtonBinding, b: ButtonBinding) = a.keyCode == b.keyCode && a.scanCode == b.scanCode

    /** "KEYCODE_TV_AUDIO_DESCRIPTION" → "Tv Audio Description"; an unnamed vendor key by its scan code. */
    fun keyName(binding: ButtonBinding): String {
        if (binding.keyCode == KeyEvent.KEYCODE_UNKNOWN) return "#${binding.scanCode}"
        return KeyEvent.keyCodeToString(binding.keyCode).removePrefix("KEYCODE_").split('_')
            .joinToString(" ") { word -> word.lowercase(Locale.ROOT).replaceFirstChar { it.titlecase(Locale.ROOT) } }
    }

    /** The accessibility service is on, so buttons work over other apps too. */
    fun serviceEnabled(context: Context): Boolean = enabled(context, ButtonService::class.java)

    /** "Typing from the phone" is turned on. */
    fun typingEnabled(context: Context): Boolean = enabled(context, TypingService::class.java)

    private fun enabled(context: Context, service: Class<*>): Boolean {
        val enabled = Settings.Secure.getString(context.contentResolver, Settings.Secure.ENABLED_ACCESSIBILITY_SERVICES).orEmpty()
        val ours = ComponentName(context, service)
        return enabled.split(':').any { ComponentName.unflattenFromString(it) == ours }
    }
}

/** [toggle]: PavlovTV was on screen, so the same button again closes what it opened. */
data class ButtonPress(val action: RemoteAction, val toggle: Boolean)

/**
 * Between the places that hear keys (the activity, the accessibility service) and the screen that
 * acts on them. Everything here runs on the main thread. Nothing outside the app can reach it:
 * the service hands presses over in-process, never through an intent another app could send.
 */
class ButtonHub {
    /** Set while Settings waits for "press a button": that key goes there and opens nothing. */
    var capture: ((KeyEvent) -> Unit)? = null

    /** keyCode to scanCode of the key just captured: its release is swallowed too. */
    var captured: Pair<Int, Int>? = null

    /** PavlovTV is on screen: the service hands presses straight over instead of starting it. */
    var resumed = false

    /**
     * The "press a button" dialog and the release that follows. True: the event is used up here.
     * False: let it go on (arrows, OK and Back still move around the dialog). Null: not capturing.
     * Called by the accessibility service first when it is on: many TVs take their special buttons
     * (all apps, media, picture mode) before any app sees them, but not before the service.
     */
    fun captureKey(event: KeyEvent): Boolean? {
        captured?.let { (keyCode, scanCode) ->
            if (event.keyCode == keyCode && event.scanCode == scanCode) {
                // Its release and repeats belong to the press just assigned; a fresh press is a new one.
                if (event.action == KeyEvent.ACTION_UP || event.repeatCount > 0) {
                    if (event.action == KeyEvent.ACTION_UP) captured = null
                    return true
                }
                captured = null
            }
        }
        val capture = capture ?: return null
        if (!RemoteButtons.assignable(event)) return false
        if (event.action == KeyEvent.ACTION_DOWN && event.repeatCount == 0) {
            captured = event.keyCode to event.scanCode
            capture(event)
        }
        return true
    }

    private val _presses = MutableSharedFlow<ButtonPress>(extraBufferCapacity = 4)
    val presses: SharedFlow<ButtonPress> = _presses
    private var pending: RemoteAction? = null
    private var pendingAt = 0L

    fun perform(action: RemoteAction) {
        if (_presses.subscriptionCount.value > 0) {
            _presses.tryEmit(ButtonPress(action, toggle = resumed))
        } else {
            // Before the home screen exists (cold start from another app), keep it for when it does.
            pending = action
            pendingAt = SystemClock.elapsedRealtime()
        }
    }

    private val _searches = MutableSharedFlow<String>(extraBufferCapacity = 2)
    /** Words sent from the phone remote, for PavlovTV's search. */
    val searches: SharedFlow<String> = _searches
    private var pendingSearch: String? = null

    fun search(words: String) {
        if (_searches.subscriptionCount.value > 0) _searches.tryEmit(words) else pendingSearch = words
    }

    fun takePendingSearch(): String? = pendingSearch.also { pendingSearch = null }

    /** A press made just before the home screen appeared; a stale one is dropped. */
    fun takePending(): RemoteAction? {
        val action = pending
        pending = null
        return action?.takeIf { SystemClock.elapsedRealtime() - pendingAt < PENDING_MS }
    }

    private companion object {
        const val PENDING_MS = 10_000L
    }
}
