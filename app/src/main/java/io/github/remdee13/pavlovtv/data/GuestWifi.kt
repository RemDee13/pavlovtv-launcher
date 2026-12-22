package io.github.remdee13.pavlovtv.data

import android.content.Context
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow

enum class WifiSecurity { WPA, WEP, OPEN }

/** The Wi-Fi a guest's phone joins by scanning the code on the TV. */
data class GuestWifi(val ssid: String, val password: String, val security: WifiSecurity) {
    /** Null when it can be saved, or what is wrong with it. */
    val problem: WifiProblem?
        get() = when {
            ssid.isBlank() || ssid.toByteArray().size > 32 -> WifiProblem.NAME
            security == WifiSecurity.WPA && password.length !in 8..63 -> WifiProblem.PASSWORD
            security == WifiSecurity.WEP && password.length !in setOf(5, 10, 13, 26) -> WifiProblem.PASSWORD
            else -> null
        }
}

enum class WifiProblem { NAME, PASSWORD }

/**
 * The text of a "join this Wi-Fi" QR code, the format phone cameras understand
 * (WIFI:T:WPA;S:name;P:password;;). Backslash, ; , : and " are escaped.
 */
object WifiQr {
    fun payload(wifi: GuestWifi): String = buildString {
        append("WIFI:T:")
        append(
            when (wifi.security) {
                WifiSecurity.WPA -> "WPA"
                WifiSecurity.WEP -> "WEP"
                WifiSecurity.OPEN -> "nopass"
            },
        )
        append(";S:").append(escape(wifi.ssid)).append(';')
        if (wifi.security != WifiSecurity.OPEN) append("P:").append(escape(wifi.password)).append(';')
        append(';')
    }

    private fun escape(s: String) = buildString {
        s.forEach { c ->
            if (c in "\\;,:\"") append('\\')
            append(c)
        }
    }
}

/**
 * Kept on this TV only, apart from the settings: a settings backup taken to a phone or another TV
 * must not carry the Wi-Fi password with it.
 */
class GuestWifiStore(context: Context) {
    private val prefs = context.getSharedPreferences(FILE, Context.MODE_PRIVATE)
    private val _wifi = MutableStateFlow(read())
    val wifi: StateFlow<GuestWifi?> = _wifi

    private fun read(): GuestWifi? {
        val ssid = prefs.getString("ssid", null) ?: return null
        val security = runCatching { WifiSecurity.valueOf(prefs.getString("security", null) ?: "") }.getOrDefault(WifiSecurity.WPA)
        return GuestWifi(ssid, prefs.getString("password", null).orEmpty(), security)
    }

    fun save(wifi: GuestWifi?) {
        prefs.edit().apply {
            if (wifi == null) {
                clear()
            } else {
                putString("ssid", wifi.ssid)
                putString("password", if (wifi.security == WifiSecurity.OPEN) "" else wifi.password)
                putString("security", wifi.security.name)
            }
        }.apply()
        _wifi.value = wifi?.let { if (it.security == WifiSecurity.OPEN) it.copy(password = "") else it }
    }

    companion object {
        /** Also left out of Android's own cloud backup (res/xml backup rules). */
        const val FILE = "guest_wifi"
    }
}
