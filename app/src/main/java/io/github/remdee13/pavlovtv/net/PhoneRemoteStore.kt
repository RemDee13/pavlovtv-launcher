package io.github.remdee13.pavlovtv.net

import android.content.Context

/**
 * The phone remote's address, the same for good: whoever has it can control the TV, so like the
 * guest Wi-Fi it stays on this TV, apart from the settings and out of every backup.
 */
class PhoneRemoteStore(context: Context) {
    private val prefs = context.getSharedPreferences(FILE, Context.MODE_PRIVATE)

    /** On from the first time the user opens the remote's QR code until they turn it off. */
    var enabled: Boolean
        get() = prefs.getBoolean("enabled", false)
        set(value) = prefs.edit().putBoolean("enabled", value).apply()

    val token: String get() = prefs.getString("token", null) ?: renew()

    /** The TV's name on the network ([LanName]). Partly random: a neighbor may have PavlovTV too. */
    val name: String
        get() = prefs.getString("name", null) ?: "pavlovtv-${LanServer.randomToken(4)}".also { prefs.edit().putString("name", it).apply() }

    /** A new address: phones with the old one lose the TV. */
    fun renew(): String = LanServer.randomToken(TOKEN_LENGTH).also { prefs.edit().putString("token", it).apply() }

    companion object {
        /** Also left out of Android's own cloud backup (res/xml backup rules). */
        const val FILE = "phone_remote"
        private const val TOKEN_LENGTH = 16
    }
}
