package io.github.remdee13.pavlovtv.net

import android.annotation.SuppressLint
import android.os.Build
import android.os.SystemClock
import android.view.InputDevice
import android.view.KeyCharacterMap
import android.view.KeyEvent
import android.view.View
import android.view.inspector.WindowInspector
import androidx.core.view.ViewCompat
import androidx.core.view.WindowInsetsCompat
import java.lang.ref.WeakReference

/** How a button is pressed. DOWN is a long press that lasts until UP. */
enum class Press { DOWN, UP, SHORT }

/**
 * Buttons from the phone inside PavlovTV itself: its screens, its dialogs, its screensaver. An app
 * may press keys in its own windows without asking anyone, so here the arrows always work, with
 * nothing to set up. Main thread only.
 */
object OwnKeys {
    /** The window that got [Press.DOWN]: the release belongs to it, even if a menu has opened since. */
    private var held: WeakReference<View>? = null

    /** PavlovTV's window in front, or null when another app has the screen. */
    fun window(): View? = windows().firstOrNull { it.hasWindowFocus() }

    /** The TV's keyboard is open over this window. It takes the arrows first, and it is not ours. */
    fun keyboardOver(window: View): Boolean =
        ViewCompat.getRootWindowInsets(window)?.isVisible(WindowInsetsCompat.Type.ime()) == true

    /** False when the key has to go some other way. */
    fun press(code: Int, press: Press): Boolean {
        if (press == Press.UP) {
            val window = held?.get()
            held = null
            window?.takeIf { it.isAttachedToWindow }?.send(code, KeyEvent.ACTION_UP)
            return window != null
        }
        val window = window()?.takeUnless { keyboardOver(it) } ?: return false
        window.send(code, KeyEvent.ACTION_DOWN)
        if (press == Press.DOWN) {
            held = WeakReference(window)
            window.send(code, KeyEvent.ACTION_DOWN, repeat = 1)
        } else {
            window.send(code, KeyEvent.ACTION_UP)
        }
        return true
    }

    private fun View.send(code: Int, action: Int, repeat: Int = 0) {
        val now = SystemClock.uptimeMillis()
        val flags = if (repeat > 0) KeyEvent.FLAG_LONG_PRESS else 0
        dispatchKeyEvent(KeyEvent(now, now, action, code, repeat, 0, KeyCharacterMap.VIRTUAL_KEYBOARD, 0, flags, InputDevice.SOURCE_KEYBOARD))
    }

    /** All of PavlovTV's windows: a dialog is one of its own. */
    @SuppressLint("PrivateApi", "DiscouragedPrivateApi")
    private fun windows(): List<View> = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
        WindowInspector.getGlobalWindowViews()
    } else {
        // Android 8 and 9 have the same list, only without a public name.
        runCatching {
            val global = Class.forName("android.view.WindowManagerGlobal")
            val views = global.getDeclaredField("mViews").apply { isAccessible = true }.get(global.getMethod("getInstance").invoke(null))
            (views as List<*>).filterIsInstance<View>()
        }.getOrDefault(emptyList())
    }
}
