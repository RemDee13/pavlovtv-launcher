package io.github.remdee13.pavlovtv.data

import android.os.SystemClock
import java.security.MessageDigest
import java.security.SecureRandom

/**
 * The parental PIN, kept as "salt:sha256(salt + pin)". Four digits are easy to try one by one,
 * so the real guard is [PinGate] slowing down wrong guesses on the TV itself; the hash only keeps
 * the PIN from being read straight out of the settings file.
 */
object ParentalLock {
    const val LENGTH = 4

    fun hash(pin: String, salt: String = newSalt()): String = "$salt:${sha256(salt + pin)}"

    fun check(pin: String, stored: String?): Boolean {
        if (stored == null) return true
        val salt = stored.substringBefore(':', missingDelimiterValue = "")
        if (salt.isEmpty()) return false
        return MessageDigest.isEqual(hash(pin, salt).toByteArray(), stored.toByteArray())
    }

    fun valid(pin: String) = pin.length == LENGTH && pin.all { it in '0'..'9' }

    private fun newSalt(): String {
        val bytes = ByteArray(16).also { SecureRandom().nextBytes(it) }
        return bytes.joinToString("") { "%02x".format(it) }
    }

    private fun sha256(s: String) = MessageDigest.getInstance("SHA-256").digest(s.toByteArray()).joinToString("") { "%02x".format(it) }
}

/**
 * Wrong guesses and the short while after a right one. In memory: a restart of the TV clears it,
 * which takes about as long as the wait it would skip.
 */
class PinGate(private val clock: () -> Long = SystemClock::elapsedRealtime) {
    sealed interface Result {
        data object Ok : Result
        data object Wrong : Result
        data class Wait(val seconds: Int) : Result
    }

    private var fails = 0
    private var blockedUntil = 0L
    private var unlockedUntil = 0L

    /** The PIN was entered for the settings a moment ago: they open without asking again. */
    val unlocked: Boolean get() = clock() < unlockedUntil

    fun waitSeconds(): Int = ((blockedUntil - clock() + 999) / 1000).coerceAtLeast(0).toInt()

    fun attempt(pin: String, stored: String?): Result {
        waitSeconds().takeIf { it > 0 }?.let { return Result.Wait(it) }
        // Right: only the attempts are reset. Opening a locked app must not open the settings too;
        // the settings' own PIN dialog calls [unlock].
        if (ParentalLock.check(pin, stored)) {
            fails = 0
            return Result.Ok
        }
        fails++
        if (fails >= FREE_TRIES) {
            // 30 s after the fifth miss, a minute after the sixth, and so on up to five minutes.
            blockedUntil = clock() + (WAIT_MS * (fails - FREE_TRIES + 1)).coerceAtMost(MAX_WAIT_MS)
            return Result.Wait(waitSeconds())
        }
        return Result.Wrong
    }

    /** The PIN was typed to open the settings or the lock page (or a new one was just set). */
    fun unlock() {
        unlockedUntil = clock() + UNLOCK_MS
    }

    fun lock() {
        unlockedUntil = 0L
    }

    private companion object {
        const val FREE_TRIES = 5
        const val WAIT_MS = 30_000L
        const val MAX_WAIT_MS = 5 * 60_000L
        const val UNLOCK_MS = 10 * 60_000L
    }
}
