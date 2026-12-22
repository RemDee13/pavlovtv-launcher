package io.github.remdee13.pavlovtv.ui.tools

import android.content.Intent
import android.provider.Settings
import android.widget.Toast
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.Refresh
import androidx.compose.material.icons.outlined.Settings
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.lifecycle.repeatOnLifecycle
import androidx.tv.material3.Text
import io.github.remdee13.pavlovtv.R
import io.github.remdee13.pavlovtv.data.ScreenWeek
import io.github.remdee13.pavlovtv.graph
import io.github.remdee13.pavlovtv.ui.components.GlassButton
import io.github.remdee13.pavlovtv.ui.currentLocale
import io.github.remdee13.pavlovtv.ui.settings.Hint
import io.github.remdee13.pavlovtv.ui.settings.PageHeader
import io.github.remdee13.pavlovtv.ui.settings.SettingRow
import io.github.remdee13.pavlovtv.ui.theme.Palette
import io.github.remdee13.pavlovtv.ui.theme.Type
import java.time.format.TextStyle

/** How long each app was on screen today and this week, from Android's own usage history. */
@Composable
fun ScreenTimeScreen(onBack: () -> Unit) {
    val context = LocalContext.current
    val repo = context.graph.screenTime
    var access by remember { mutableStateOf(repo.hasAccess()) }
    var week by remember { mutableStateOf<ScreenWeek?>(null) }
    var reload by remember { mutableIntStateOf(0) }
    val lifecycle = LocalLifecycleOwner.current.lifecycle
    // Again on the way back from the TV's settings, where access is granted.
    LaunchedEffect(lifecycle, reload) {
        lifecycle.repeatOnLifecycle(Lifecycle.State.RESUMED) {
            access = repo.hasAccess()
            if (access) week = repo.week()
        }
    }
    val first = remember { FocusRequester() }
    val locale = currentLocale()
    PanelScreen(stringResource(R.string.screentime_title), onBack, first, width = 720.dp, subtitle = stringResource(R.string.screentime_hint)) {
        if (!access) {
            item(key = "no_access") { Hint(stringResource(R.string.screentime_no_access)) }
            item(key = "open") {
                SettingRow(
                    stringResource(R.string.screentime_open_settings),
                    onClick = {
                        val intents = listOf(Intent(Settings.ACTION_USAGE_ACCESS_SETTINGS), Intent(Settings.ACTION_SETTINGS))
                        if (intents.none { runCatching { context.startActivity(it.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)) }.isSuccess }) {
                            Toast.makeText(context, R.string.app_launch_failed, Toast.LENGTH_SHORT).show()
                        }
                    },
                    icon = Icons.Outlined.Settings,
                    subtitle = stringResource(R.string.screentime_path),
                    focusRequester = first,
                )
            }
            item(key = "adb") { Hint(stringResource(R.string.screentime_adb, context.packageName)) }
            return@PanelScreen
        }
        val w = week
        if (w == null) {
            item(key = "loading") { Hint(stringResource(R.string.weather_loading)) }
            return@PanelScreen
        }
        item(key = "totals") {
            Row(horizontalArrangement = Arrangement.spacedBy(36.dp), modifier = Modifier.padding(start = 6.dp)) {
                Column {
                    Text(durationText(context, w.days.lastOrNull()?.second ?: 0L), style = Type.bigNumber.copy(fontSize = 34.sp))
                    Text(stringResource(R.string.screentime_today), style = Type.small, color = Palette.TextTertiary)
                }
                Column {
                    Text(durationText(context, w.days.sumOf { it.second } / w.days.size.coerceAtLeast(1)), style = Type.bigNumber.copy(fontSize = 34.sp))
                    Text(stringResource(R.string.screentime_average), style = Type.small, color = Palette.TextTertiary)
                }
            }
        }
        item(key = "bars") {
            val max = (w.days.maxOfOrNull { it.second } ?: 0L).coerceAtLeast(60_000L)
            Row(Modifier.fillMaxWidth().padding(horizontal = 6.dp), horizontalArrangement = Arrangement.spacedBy(10.dp), verticalAlignment = Alignment.Bottom) {
                w.days.forEachIndexed { i, (day, ms) ->
                    val today = i == w.days.lastIndex
                    Column(Modifier.weight(1f), horizontalAlignment = Alignment.CenterHorizontally) {
                        Text(hoursShort(ms), style = Type.tiny, color = Palette.TextTertiary)
                        Spacer(Modifier.height(4.dp))
                        Box(
                            Modifier
                                .fillMaxWidth()
                                .height((110f * ms / max).coerceAtLeast(3f).dp)
                                .background(if (today) Palette.Accent else Color.White.copy(alpha = 0.35f), RoundedCornerShape(6.dp)),
                        )
                        Spacer(Modifier.height(6.dp))
                        Text(day.dayOfWeek.getDisplayName(TextStyle.SHORT, locale), style = Type.small, color = if (today) Palette.Accent else Palette.TextSecondary)
                    }
                }
            }
        }
        item(key = "today_header") { PageHeader(stringResource(R.string.screentime_today)) }
        if (w.today.isEmpty()) {
            item(key = "today_empty") {
                Column {
                    Hint(stringResource(R.string.screentime_empty))
                    GlassButton(stringResource(R.string.action_refresh), { reload++ }, icon = Icons.Outlined.Refresh, focusRequester = first)
                }
            }
        }
        itemsIndexed(w.today, key = { _, it -> "today_" + it.first }) { i, (pkg, ms) ->
            UsageRow(pkg, ms, if (i == 0) first else null)
        }
        item(key = "week_header") { PageHeader(stringResource(R.string.screentime_week)) }
        itemsIndexed(w.week.take(15), key = { _, it -> "week_" + it.first }) { _, (pkg, ms) -> UsageRow(pkg, ms, null) }
    }
}

@Composable
private fun UsageRow(packageName: String, ms: Long, focus: FocusRequester?) {
    val context = LocalContext.current
    val label = remember(packageName) {
        runCatching { context.packageManager.run { getApplicationLabel(getApplicationInfo(packageName, 0)).toString() } }.getOrDefault(packageName)
    }
    SettingRow(label, onClick = {}, focusRequester = focus, trailing = {
        Text(durationText(context, ms), style = Type.body, color = Palette.TextSecondary)
    })
}

/** "2.5" hours over a bar; minutes under an hour. */
private fun hoursShort(ms: Long): String {
    val minutes = ms / 60_000
    return if (minutes < 60) "${minutes}′" else "%.1f".format(minutes / 60f).removeSuffix(".0").removeSuffix(",0")
}
