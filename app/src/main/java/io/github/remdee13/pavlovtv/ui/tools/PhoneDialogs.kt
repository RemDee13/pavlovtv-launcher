package io.github.remdee13.pavlovtv.ui.tools

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.AccessibilityNew
import androidx.compose.material.icons.outlined.Delete
import androidx.compose.material.icons.outlined.Edit
import androidx.compose.material.icons.outlined.Keyboard
import androidx.compose.material.icons.outlined.PhoneAndroid
import androidx.compose.material.icons.outlined.Refresh
import androidx.compose.material.icons.outlined.Stop
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.unit.dp
import androidx.tv.material3.Text
import io.github.remdee13.pavlovtv.R
import io.github.remdee13.pavlovtv.data.AppLocale
import io.github.remdee13.pavlovtv.data.GuestWifi
import io.github.remdee13.pavlovtv.data.WifiProblem
import io.github.remdee13.pavlovtv.data.WifiQr
import io.github.remdee13.pavlovtv.data.WifiSecurity
import io.github.remdee13.pavlovtv.graph
import io.github.remdee13.pavlovtv.net.LanServer
import io.github.remdee13.pavlovtv.net.LanServer.Companion.esc
import io.github.remdee13.pavlovtv.net.LanServer.Companion.js
import io.github.remdee13.pavlovtv.ui.components.GlassButton
import io.github.remdee13.pavlovtv.ui.components.GlassDialog
import io.github.remdee13.pavlovtv.ui.components.QrCode
import io.github.remdee13.pavlovtv.ui.settings.GlassTextField
import io.github.remdee13.pavlovtv.ui.settings.Hint
import io.github.remdee13.pavlovtv.ui.settings.SettingRow
import io.github.remdee13.pavlovtv.ui.settings.ToggleRow
import io.github.remdee13.pavlovtv.ui.settings.rememberServiceEnabled
import io.github.remdee13.pavlovtv.ui.settings.rememberTypingEnabled
import io.github.remdee13.pavlovtv.ui.theme.Palette
import io.github.remdee13.pavlovtv.ui.theme.Type
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.withContext
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive

/**
 * The QR code of the phone remote. Opening it turns the remote on for good; here it is also turned
 * off, or given a new address so that phones with the old one no longer control the TV.
 */
@Composable
fun PhoneRemoteDialog(onDismiss: () -> Unit, openAccessibility: () -> Unit) {
    val remote = LocalContext.current.graph.phoneRemote
    val address by remote.address.collectAsState()
    var failed by remember { mutableStateOf(false) }
    var renewing by remember { mutableStateOf(false) }
    LaunchedEffect(Unit) {
        remote.start()
        delay(NETWORK_WAIT_MS)
        failed = true
    }
    val buttons = rememberServiceEnabled()
    val typing = rememberTypingEnabled()
    val done = remember { FocusRequester() }
    GlassDialog(onDismiss = onDismiss, modifier = Modifier.width(760.dp), initialFocus = done) {
        Text(stringResource(R.string.remote_title), style = Type.title)
        Text(stringResource(R.string.remote_hint), style = Type.small, color = Palette.TextTertiary)
        val url = address
        if (url == null) {
            Text(stringResource(if (failed) R.string.upload_no_network else R.string.weather_loading), style = Type.body, color = Palette.TextSecondary)
        } else {
            Row(verticalAlignment = Alignment.CenterVertically) {
                QrCode(url, Modifier.size(170.dp))
                Spacer(Modifier.width(24.dp))
                Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    Text(stringResource(R.string.upload_step1), style = Type.body)
                    Text(stringResource(R.string.upload_step2), style = Type.body)
                    Text(stringResource(R.string.remote_step3), style = Type.body)
                    Spacer(Modifier.height(2.dp))
                    Text(if (renewing) stringResource(R.string.remote_renew_confirm) else url, style = Type.small, color = Palette.Accent)
                }
            }
        }
        if (!buttons) {
            SettingRow(
                stringResource(R.string.remote_buttons_off),
                onClick = openAccessibility,
                icon = Icons.Outlined.AccessibilityNew,
                subtitle = stringResource(R.string.remote_buttons_off_hint),
            )
        }
        SettingRow(
            stringResource(R.string.remote_typing_title),
            onClick = openAccessibility,
            icon = Icons.Outlined.Keyboard,
            subtitle = stringResource(if (typing) R.string.remote_typing_on else R.string.remote_typing_hint),
        )
        Row(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
            GlassButton(stringResource(R.string.action_done), onDismiss, accent = true, focusRequester = done)
            if (url != null) {
                GlassButton(
                    stringResource(R.string.remote_renew),
                    {
                        // Twice: the phones in use now would have to scan the code again.
                        if (renewing) remote.renew()
                        renewing = !renewing
                    },
                    icon = Icons.Outlined.Refresh,
                )
            }
            GlassButton(stringResource(R.string.remote_stop), { remote.stop(); onDismiss() }, icon = Icons.Outlined.Stop)
        }
    }
}

private enum class WifiStep { SHOW, CHOOSE, PHONE, TYPE }

/**
 * Wi-Fi for guests: a QR code their phone camera joins the network with. The details come from
 * the owner's phone or are typed here once, and stay on this TV only.
 */
@Composable
fun GuestWifiDialog(onDismiss: () -> Unit) {
    val store = LocalContext.current.graph.guestWifi
    val wifi by store.wifi.collectAsState()
    var step by remember { mutableStateOf(if (store.wifi.value == null) WifiStep.CHOOSE else WifiStep.SHOW) }
    val first = remember { FocusRequester() }
    val current = wifi
    when {
        step == WifiStep.SHOW && current != null -> GlassDialog(onDismiss = onDismiss, modifier = Modifier.width(720.dp), initialFocus = first) {
            Text(stringResource(R.string.wifi_title), style = Type.title)
            Row(verticalAlignment = Alignment.CenterVertically) {
                QrCode(WifiQr.payload(current), Modifier.size(240.dp))
                Spacer(Modifier.width(28.dp))
                Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                    Text(stringResource(R.string.wifi_scan_hint), style = Type.body)
                    Text(stringResource(R.string.wifi_name), style = Type.small, color = Palette.TextTertiary)
                    Text(current.ssid, style = Type.title)
                    if (current.security != WifiSecurity.OPEN) {
                        Text(stringResource(R.string.wifi_password), style = Type.small, color = Palette.TextTertiary)
                        Text(current.password, style = Type.title)
                    } else {
                        Text(stringResource(R.string.wifi_open), style = Type.body, color = Palette.TextSecondary)
                    }
                }
            }
            Row(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                GlassButton(stringResource(R.string.action_done), onDismiss, accent = true, focusRequester = first)
                GlassButton(stringResource(R.string.wifi_edit), { step = WifiStep.CHOOSE }, icon = Icons.Outlined.Edit)
                GlassButton(stringResource(R.string.action_remove), { store.save(null); step = WifiStep.CHOOSE }, icon = Icons.Outlined.Delete)
            }
        }
        step == WifiStep.PHONE -> WifiPhoneDialog(onSaved = { step = WifiStep.SHOW }, onDismiss = { step = if (current != null) WifiStep.SHOW else WifiStep.CHOOSE })
        step == WifiStep.TYPE -> WifiTypeDialog(current, onSaved = { step = WifiStep.SHOW }, onDismiss = { step = if (current != null) WifiStep.SHOW else WifiStep.CHOOSE })
        else -> GlassDialog(onDismiss = onDismiss, modifier = Modifier.width(620.dp), initialFocus = first) {
            Text(stringResource(R.string.wifi_title), style = Type.title)
            Text(stringResource(R.string.wifi_setup_hint), style = Type.body, color = Palette.TextSecondary)
            SettingRow(stringResource(R.string.wifi_from_phone), onClick = { step = WifiStep.PHONE }, icon = Icons.Outlined.PhoneAndroid, focusRequester = first)
            SettingRow(stringResource(R.string.wifi_type_here), onClick = { step = WifiStep.TYPE }, icon = Icons.Outlined.Keyboard)
            GlassButton(stringResource(R.string.action_cancel), { if (current != null) step = WifiStep.SHOW else onDismiss() })
        }
    }
}

@Composable
private fun WifiTypeDialog(initial: GuestWifi?, onSaved: () -> Unit, onDismiss: () -> Unit) {
    val store = LocalContext.current.graph.guestWifi
    var name by remember { mutableStateOf(initial?.ssid.orEmpty()) }
    var password by remember { mutableStateOf(initial?.password.orEmpty()) }
    var open by remember { mutableStateOf(initial?.security == WifiSecurity.OPEN) }
    var problem by remember { mutableStateOf<WifiProblem?>(null) }
    val field = remember { FocusRequester() }
    fun save() {
        val wifi = GuestWifi(name.trim(), password, if (open) WifiSecurity.OPEN else WifiSecurity.WPA)
        problem = wifi.problem
        if (problem == null) {
            store.save(wifi)
            onSaved()
        }
    }
    GlassDialog(onDismiss = onDismiss, modifier = Modifier.width(600.dp), initialFocus = field) {
        Text(stringResource(R.string.wifi_title), style = Type.title)
        GlassTextField(name, { name = it }, stringResource(R.string.wifi_name), focusRequester = field)
        if (!open) GlassTextField(password, { password = it }, stringResource(R.string.wifi_password), keyboardType = KeyboardType.Password, onAction = ::save)
        ToggleRow(stringResource(R.string.wifi_open), open, { open = it })
        problem?.let { Hint(stringResource(problemText(it))) }
        Row(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
            GlassButton(stringResource(R.string.action_save), ::save, accent = true)
            GlassButton(stringResource(R.string.action_cancel), onDismiss)
        }
    }
}

private fun problemText(problem: WifiProblem) = when (problem) {
    WifiProblem.NAME -> R.string.wifi_bad_name
    WifiProblem.PASSWORD -> R.string.wifi_bad_password
}

/** A page on the owner's phone with the network name, the password and the kind of security. */
@Composable
private fun WifiPhoneDialog(onSaved: () -> Unit, onDismiss: () -> Unit) {
    val context = LocalContext.current
    val store = context.graph.guestWifi
    val scope = rememberCoroutineScope()
    var address by remember { mutableStateOf<String?>(null) }
    var failed by remember { mutableStateOf(false) }
    val saved by androidx.compose.runtime.rememberUpdatedState(onSaved)
    val server = remember {
        val c = AppLocale.wrap(context)
        LanServer(MAX_WIFI_BODY) { request ->
            when {
                request.method == "GET" && request.path == "" -> LanServer.Response.html(wifiPage(c))
                request.method == "POST" && request.path == "save" -> {
                    // Three lines: security, name, password.
                    val lines = request.body.toString(Charsets.UTF_8).split('\n')
                    val security = runCatching { WifiSecurity.valueOf(lines.getOrNull(0).orEmpty().trim()) }.getOrDefault(WifiSecurity.WPA)
                    val wifi = GuestWifi(lines.getOrNull(1).orEmpty().trim(), lines.getOrNull(2).orEmpty().trimEnd('\r'), security)
                    val problem = wifi.problem
                    if (problem == null) withContext(Dispatchers.Main) {
                        store.save(wifi)
                        saved()
                    }
                    val answer = mutableMapOf<String, kotlinx.serialization.json.JsonElement>("ok" to JsonPrimitive(problem == null))
                    if (problem != null) answer["text"] = JsonPrimitive(c.getString(problemText(problem)))
                    LanServer.Response.json(JsonObject(answer).toString())
                }
                else -> LanServer.Response.text(404, "not found")
            }
        }
    }
    DisposableEffect(Unit) {
        address = runCatching { server.start(scope) }.getOrNull()
        failed = address == null
        onDispose { server.stop() }
    }
    GlassDialog(onDismiss = onDismiss, modifier = Modifier.width(640.dp)) {
        Text(stringResource(R.string.wifi_title), style = Type.title)
        val url = address
        if (url == null) {
            Text(stringResource(if (failed) R.string.upload_no_network else R.string.weather_loading), style = Type.body, color = Palette.TextSecondary)
        } else {
            Row(verticalAlignment = Alignment.CenterVertically) {
                QrCode(url, Modifier.size(180.dp))
                Spacer(Modifier.width(24.dp))
                Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    Text(stringResource(R.string.upload_step1), style = Type.body)
                    Text(stringResource(R.string.upload_step2), style = Type.body)
                    Text(stringResource(R.string.wifi_step3), style = Type.body)
                    Spacer(Modifier.height(4.dp))
                    Text(url, style = Type.small, color = Palette.Accent)
                }
            }
        }
        GlassButton(stringResource(R.string.action_cancel), onDismiss)
    }
}

private fun wifiPage(c: android.content.Context): String {
    val title = esc(c.getString(R.string.wifi_title))
    return """
<!doctype html><html><head><meta charset="utf-8"><meta name="viewport" content="width=device-width,initial-scale=1">
<title>$title</title><style>${LanServer.PAGE_STYLE}
select{box-sizing:border-box;width:100%;margin-top:16px;padding:15px 18px;border-radius:16px;border:1px solid rgba(255,255,255,.4);background:rgba(0,0,0,.25);color:#fff;font-size:16px}
option{color:#000}</style></head><body><div class="card">
<h1>$title</h1><p>${esc(c.getString(R.string.wifi_page_hint))}</p>
<form id="f"><input id="n" type="text" autocapitalize="off" autocorrect="off" spellcheck="false" placeholder="${esc(c.getString(R.string.wifi_name))}">
<input id="p" type="text" autocapitalize="off" autocorrect="off" spellcheck="false" placeholder="${esc(c.getString(R.string.wifi_password))}">
<select id="k"><option value="WPA">WPA / WPA2 / WPA3</option><option value="WEP">WEP</option><option value="OPEN">${esc(c.getString(R.string.wifi_open))}</option></select>
<button type="submit">${esc(c.getString(R.string.action_save))}</button></form><div id="s"></div></div>
<script>
const f=document.getElementById('f'),s=document.getElementById('s');
f.onsubmit=async(e)=>{e.preventDefault();const b=[document.getElementById('k').value,document.getElementById('n').value,document.getElementById('p').value].join('\n');
try{const r=await fetch(location.pathname.replace(/\/+$/,'')+'/save',{method:'POST',body:b});const d=await r.json();s.textContent=d.ok?'${js(c.getString(R.string.wifi_page_saved))}':d.text}catch(err){s.textContent='${js(c.getString(R.string.remote_failed))}'}};
</script></body></html>
""".trimIndent()
}

private const val MAX_WIFI_BODY = 1024
private const val NETWORK_WAIT_MS = 2_000L
