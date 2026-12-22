package io.github.remdee13.pavlovtv.ui.quick

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.AccessibilityNew
import androidx.compose.material.icons.outlined.Bluetooth
import androidx.compose.material.icons.outlined.Checklist
import androidx.compose.material.icons.outlined.HourglassBottom
import androidx.compose.material.icons.outlined.People
import androidx.compose.material.icons.outlined.QrCode2
import androidx.compose.material.icons.outlined.Radio
import androidx.compose.material.icons.outlined.SettingsRemote
import androidx.compose.material.icons.outlined.Input
import androidx.compose.material.icons.outlined.PhoneAndroid
import androidx.compose.material.icons.outlined.Settings
import androidx.compose.material.icons.outlined.SettingsBrightness
import androidx.compose.material.icons.outlined.Tune
import androidx.compose.material.icons.outlined.Wifi
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import androidx.tv.material3.Text
import io.github.remdee13.pavlovtv.R
import io.github.remdee13.pavlovtv.buttons.SleepTimer
import io.github.remdee13.pavlovtv.buttons.KitchenTimer
import io.github.remdee13.pavlovtv.graph
import io.github.remdee13.pavlovtv.ui.components.GlassButton
import io.github.remdee13.pavlovtv.ui.components.GlassPanel
import io.github.remdee13.pavlovtv.ui.components.ScreenLayer
import io.github.remdee13.pavlovtv.ui.components.rememberNow
import io.github.remdee13.pavlovtv.ui.currentLocale
import io.github.remdee13.pavlovtv.ui.settings.Hint
import io.github.remdee13.pavlovtv.ui.settings.PageHeader
import io.github.remdee13.pavlovtv.ui.settings.SettingRow
import io.github.remdee13.pavlovtv.ui.settings.rememberServiceEnabled
import io.github.remdee13.pavlovtv.ui.theme.Palette
import io.github.remdee13.pavlovtv.ui.theme.Type
import io.github.remdee13.pavlovtv.ui.timeText
import java.time.Instant
import java.time.ZoneId

class QuickActions(
    val openNetwork: () -> Unit,
    val openAccessories: () -> Unit,
    val openPicture: () -> Unit,
    val openInputs: () -> Unit,
    val openSystemSettings: () -> Unit,
    val openLauncherSettings: () -> Unit,
    val sendFromPhone: () -> Unit,
    val openAccessibility: () -> Unit,
    val openRemote: () -> Unit,
    val openNotes: () -> Unit,
    val openRadio: () -> Unit,
    val openScreenTime: () -> Unit,
    val openWifi: () -> Unit,
    /** Null while the TV has a single profile. */
    val openProfiles: (() -> Unit)?,
)

/**
 * A panel on the right: the sleep timer and shortcuts to the TV's own screens that people look for
 * most (network, remotes and Bluetooth, picture). An app may not switch those itself; it can only
 * open the right screen.
 */
@OptIn(ExperimentalLayoutApi::class)
@Composable
fun QuickPanel(use24h: Boolean, onBack: () -> Unit, actions: QuickActions, profileName: String? = null) {
    val context = LocalContext.current
    val timer = context.graph.sleepTimer
    val endsAt by timer.endsAt.collectAsState()
    val kitchen = context.graph.kitchenTimer
    val kitchenEnd by kitchen.endsAt.collectAsState()
    // Seconds matter only in the last minute; a coarse tick keeps "in 28 min" current.
    val now by rememberNow(15_000L)
    val canSleep = SleepTimer.supported && rememberServiceEnabled()
    val first = remember { FocusRequester() }
    val locale = currentLocale()
    ScreenLayer(onBack = onBack, scrim = Color.Black.copy(alpha = 0.45f), initialFocus = first) {
        GlassPanel(
            Modifier.align(Alignment.CenterEnd).fillMaxHeight().width(440.dp).padding(vertical = 28.dp, horizontal = 28.dp),
            shape = RoundedCornerShape(30.dp),
            strength = 1f,
        ) {
            LazyColumn(Modifier.fillMaxSize(), contentPadding = PaddingValues(20.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                item { Text(stringResource(R.string.quick_title), style = Type.title, modifier = Modifier.padding(start = 6.dp, bottom = 4.dp)) }

                item { PageHeader(stringResource(R.string.sleep_title)) }
                item {
                    val end = endsAt
                    val left = end?.let { timer.minutesLeft() }
                    val status = if (end == null || left == null) {
                        stringResource(R.string.sleep_off)
                    } else {
                        val at = Instant.ofEpochMilli(now + (end - android.os.SystemClock.elapsedRealtime()).coerceAtLeast(0)).atZone(ZoneId.systemDefault())
                        stringResource(R.string.sleep_at, timeText(at, use24h, locale), left)
                    }
                    Text(status, style = Type.body, color = if (left != null) Palette.Warm else Palette.TextSecondary, modifier = Modifier.padding(start = 6.dp))
                }
                if (canSleep) {
                    item {
                        val left = endsAt?.let { timer.minutesLeft() }
                        FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                            GlassButton(stringResource(R.string.sleep_choice_off), { timer.cancel() }, accent = left == null, focusRequester = first)
                            SleepTimer.STEPS.forEach { minutes ->
                                GlassButton(stringResource(R.string.sleep_choice, minutes), { timer.set(minutes) })
                            }
                        }
                    }
                    item { Hint(stringResource(R.string.sleep_hint)) }
                } else {
                    item {
                        Hint(stringResource(if (SleepTimer.supported) R.string.sleep_needs_service else R.string.sleep_unsupported))
                    }
                    if (SleepTimer.supported) {
                        item {
                            Box(Modifier.padding(start = 2.dp)) {
                                GlassButton(stringResource(R.string.buttons_turn_on), actions.openAccessibility, icon = Icons.Outlined.AccessibilityNew, focusRequester = first)
                            }
                        }
                    }
                }

                item { PageHeader(stringResource(R.string.timer_title)) }
                item {
                    val text = if (kitchenEnd == null) {
                        stringResource(R.string.sleep_off)
                    } else {
                        // The quick panel ticks every 15 s: enough for "about how long".
                        stringResource(R.string.timer_left, KitchenTimer.clock(kitchen.secondsLeft() ?: 0L))
                    }
                    Text(text, style = Type.body, color = if (kitchenEnd != null) Palette.Warm else Palette.TextSecondary, modifier = Modifier.padding(start = 6.dp))
                }
                item {
                    FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                        if (kitchenEnd != null) GlassButton(stringResource(R.string.sleep_choice_off), { kitchen.cancel() }, accent = true)
                        KitchenTimer.STEPS.forEach { minutes ->
                            GlassButton(stringResource(R.string.sleep_choice, minutes), { kitchen.set(minutes) })
                        }
                    }
                }
                if (!canSleep && SleepTimer.supported) item { Hint(stringResource(R.string.timer_needs_service)) }

                item { PageHeader(stringResource(R.string.quick_tv)) }
                item { SettingRow(stringResource(R.string.quick_network), actions.openNetwork, icon = Icons.Outlined.Wifi, focusRequester = if (!canSleep && !SleepTimer.supported) first else null) }
                item { SettingRow(stringResource(R.string.quick_accessories), actions.openAccessories, icon = Icons.Outlined.Bluetooth) }
                item { SettingRow(stringResource(R.string.quick_picture), actions.openPicture, icon = Icons.Outlined.SettingsBrightness) }
                item { SettingRow(stringResource(R.string.quick_inputs), actions.openInputs, icon = Icons.Outlined.Input) }
                item { SettingRow(stringResource(R.string.action_system_settings), actions.openSystemSettings, icon = Icons.Outlined.Settings) }

                item { PageHeader(stringResource(R.string.app_name)) }
                actions.openProfiles?.let { open ->
                    item { SettingRow(stringResource(R.string.profiles_current, profileName.orEmpty()), open, icon = Icons.Outlined.People) }
                }
                item { SettingRow(stringResource(R.string.remote_title), actions.openRemote, subtitle = stringResource(R.string.remote_short), icon = Icons.Outlined.SettingsRemote) }
                item { SettingRow(stringResource(R.string.send_title), actions.sendFromPhone, subtitle = stringResource(R.string.send_hint), icon = Icons.Outlined.PhoneAndroid) }
                item { SettingRow(stringResource(R.string.radio_title), actions.openRadio, icon = Icons.Outlined.Radio) }
                item { SettingRow(stringResource(R.string.notes_title), actions.openNotes, icon = Icons.Outlined.Checklist) }
                item { SettingRow(stringResource(R.string.wifi_title), actions.openWifi, subtitle = stringResource(R.string.wifi_short), icon = Icons.Outlined.QrCode2) }
                item { SettingRow(stringResource(R.string.screentime_title), actions.openScreenTime, icon = Icons.Outlined.HourglassBottom) }
                item { SettingRow(stringResource(R.string.action_launcher_settings), actions.openLauncherSettings, icon = Icons.Outlined.Tune) }
            }
        }
    }
}
