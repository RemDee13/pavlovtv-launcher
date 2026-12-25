package io.github.remdee13.pavlovtv.net

import android.os.SystemClock
import android.view.InputDevice
import android.view.InputEvent
import android.view.KeyCharacterMap
import android.view.KeyEvent

/**
 * Presses keys in whatever app is in front. Not a part of the running app: [AdbLink] starts it as
 * a small program of its own through the TV's debugging, the only place from where Android lets
 * this be done. The TV's own `input` command does the same, but takes over a second to start for
 * every press; this one starts once and then waits for the next line.
 *
 * It knows one thing, "key code, how to press it", and ends when the link does.
 */
object KeyHelper {
    const val READY = "pavlovtv-keys"
    const val DONE = "ok"
    const val REFUSED = "no"

    @JvmStatic
    fun main(args: Array<String>) {
        val press = runCatching { injector() }.getOrElse {
            println("$REFUSED $it")
            return
        }
        println(READY)
        var down = 0L
        while (true) {
            val (code, how) = readlnOrNull()?.let(::parse) ?: break
            val now = SystemClock.uptimeMillis()
            fun send(action: Int, repeat: Int = 0): Boolean {
                val flags = if (repeat > 0) KeyEvent.FLAG_LONG_PRESS else 0
                return press(KeyEvent(down, now, action, code, repeat, 0, KeyCharacterMap.VIRTUAL_KEYBOARD, 0, flags, InputDevice.SOURCE_KEYBOARD))
            }
            if (how != Press.UP) down = now
            val taken = runCatching {
                when (how) {
                    Press.SHORT -> send(KeyEvent.ACTION_DOWN) && send(KeyEvent.ACTION_UP)
                    Press.DOWN -> send(KeyEvent.ACTION_DOWN) && send(KeyEvent.ACTION_DOWN, repeat = 1)
                    Press.UP -> send(KeyEvent.ACTION_UP)
                }
            }
            println(if (taken.getOrDefault(false)) DONE else "$REFUSED ${taken.exceptionOrNull()?.cause ?: ""}")
        }
    }

    fun line(code: Int, press: Press) = "$code ${press.name}\n"

    fun parse(line: String): Pair<Int, Press>? {
        val code = line.substringBefore(' ').toIntOrNull() ?: return null
        val how = Press.entries.firstOrNull { it.name == line.substringAfter(' ').trim() } ?: return null
        return code to how
    }

    /** Android keeps this call to itself and to the shell, which is who we are here. */
    private fun injector(): (InputEvent) -> Boolean {
        val type = runCatching { Class.forName("android.hardware.input.InputManagerGlobal") }
            .getOrElse { Class.forName("android.hardware.input.InputManager") }
        val manager = type.getMethod("getInstance").invoke(null)
        val inject = type.getMethod("injectInputEvent", InputEvent::class.java, Int::class.javaPrimitiveType)
        return { inject.invoke(manager, it, 0) as Boolean }
    }
}
