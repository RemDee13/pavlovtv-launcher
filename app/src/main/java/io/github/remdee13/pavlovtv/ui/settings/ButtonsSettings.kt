package io.github.remdee13.pavlovtv.ui.settings

import android.widget.Toast
import androidx.annotation.StringRes
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyListScope
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.AccessibilityNew
import androidx.compose.material.icons.outlined.Apps
import androidx.compose.material.icons.outlined.Bedtime
import androidx.compose.material.icons.outlined.ToggleOn
import androidx.compose.material.icons.outlined.Close
import androidx.compose.material.icons.outlined.CalendarMonth
import androidx.compose.material.icons.outlined.CurrencyExchange
import androidx.compose.material.icons.outlined.Input
import androidx.compose.material.icons.outlined.Mic
import androidx.compose.material.icons.outlined.Newspaper
import androidx.compose.material.icons.outlined.Schedule
import androidx.compose.material.icons.outlined.Tune
import androidx.compose.material.icons.outlined.WbSunny
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.lifecycle.repeatOnLifecycle
import androidx.tv.material3.Text
import io.github.remdee13.pavlovtv.R
import io.github.remdee13.pavlovtv.buttons.RemoteAction
import io.github.remdee13.pavlovtv.buttons.RemoteButtons
import io.github.remdee13.pavlovtv.data.LauncherSettings
import io.github.remdee13.pavlovtv.graph
import io.github.remdee13.pavlovtv.ui.LauncherViewModel
import io.github.remdee13.pavlovtv.ui.components.GlassButton
import io.github.remdee13.pavlovtv.ui.components.GlassDialog
import io.github.remdee13.pavlovtv.ui.theme.Palette
import io.github.remdee13.pavlovtv.ui.theme.Type

@get:StringRes
internal val RemoteAction.title: Int
    get() = when (this) {
        RemoteAction.ALL_APPS -> R.string.button_all_apps
        RemoteAction.SEARCH -> R.string.button_search
        RemoteAction.NEWS -> R.string.button_news
        RemoteAction.WEATHER -> R.string.button_weather
        RemoteAction.CLOCKS -> R.string.button_clocks
        RemoteAction.RATES -> R.string.button_rates
        RemoteAction.CALENDAR -> R.string.button_calendar
        RemoteAction.INPUTS -> R.string.button_inputs
        RemoteAction.QUICK -> R.string.button_quick
        RemoteAction.SLEEP_TIMER -> R.string.button_sleep
        RemoteAction.SETTINGS -> R.string.button_settings
    }

private val RemoteAction.icon: ImageVector
    get() = when (this) {
        RemoteAction.ALL_APPS -> Icons.Outlined.Apps
        RemoteAction.SEARCH -> Icons.Outlined.Mic
        RemoteAction.NEWS -> Icons.Outlined.Newspaper
        RemoteAction.WEATHER -> Icons.Outlined.WbSunny
        RemoteAction.CLOCKS -> Icons.Outlined.Schedule
        RemoteAction.RATES -> Icons.Outlined.CurrencyExchange
        RemoteAction.CALENDAR -> Icons.Outlined.CalendarMonth
        RemoteAction.INPUTS -> Icons.Outlined.Input
        RemoteAction.QUICK -> Icons.Outlined.ToggleOn
        RemoteAction.SLEEP_TIMER -> Icons.Outlined.Bedtime
        RemoteAction.SETTINGS -> Icons.Outlined.Tune
    }

internal fun LazyListScope.buttonsPage(vm: LauncherViewModel, s: LauncherSettings, actions: SettingsActions, onCapture: (RemoteAction) -> Unit) {
    // First: without it the TV keeps most special buttons to itself and the rows below never hear them.
    item {
        val enabled = rememberServiceEnabled()
        SettingRow(
            stringResource(R.string.buttons_everywhere),
            onClick = actions.openAccessibility,
            icon = Icons.Outlined.AccessibilityNew,
            subtitle = stringResource(if (enabled) R.string.buttons_everywhere_on else R.string.buttons_everywhere_off),
        )
    }
    item { Hint(stringResource(R.string.buttons_everywhere_note)) }
    item { PageHeader(stringResource(R.string.settings_buttons)) }
    item { Hint(stringResource(R.string.buttons_hint)) }
    RemoteAction.entries.forEach { action ->
        item(key = "button_${action.name}") {
            val context = LocalContext.current
            val binding = s.buttons.firstOrNull { it.action == action.name }
            SettingRow(
                stringResource(action.title),
                onClick = { onCapture(action) },
                icon = action.icon,
                subtitle = binding?.let(RemoteButtons::keyName) ?: stringResource(R.string.buttons_not_set),
                onLongClick = {
                    if (binding != null) {
                        vm.update { it.copy(buttons = it.buttons.filter { b -> b.action != action.name }) }
                        Toast.makeText(context, R.string.buttons_cleared, Toast.LENGTH_SHORT).show()
                    }
                },
            )
        }
    }
}

/** The accessibility service is on; checked again on the way back from the TV's Accessibility screen. */
@Composable
internal fun rememberServiceEnabled(): Boolean = rememberEnabled(RemoteButtons::serviceEnabled)

/** "Typing from the phone" is on; checked again the same way. */
@Composable
internal fun rememberTypingEnabled(): Boolean = rememberEnabled(RemoteButtons::typingEnabled)

@Composable
private fun rememberEnabled(check: (android.content.Context) -> Boolean): Boolean {
    val context = LocalContext.current
    var enabled by remember { mutableStateOf(check(context)) }
    val lifecycle = LocalLifecycleOwner.current.lifecycle
    LaunchedEffect(lifecycle) {
        lifecycle.repeatOnLifecycle(Lifecycle.State.RESUMED) { enabled = check(context) }
    }
    return enabled
}

/** Waits for one press of the remote and ties it to [action]. */
@Composable
internal fun ButtonCaptureDialog(vm: LauncherViewModel, s: LauncherSettings, action: RemoteAction, openAccessibility: () -> Unit, onDismiss: () -> Unit) {
    val context = LocalContext.current
    val hub = context.graph.buttons
    val dismiss by rememberUpdatedState(onDismiss)
    val cancel = remember { FocusRequester() }
    DisposableEffect(hub, action) {
        // The activity (or the accessibility service) hands the next assignable key here instead of acting on it.
        hub.capture = { event ->
            hub.capture = null
            vm.update { it.copy(buttons = RemoteButtons.assign(it.buttons, action, event.keyCode, event.scanCode)) }
            val name = RemoteButtons.keyName(RemoteButtons.binding(action, event.keyCode, event.scanCode))
            Toast.makeText(context, context.getString(R.string.buttons_assigned, name), Toast.LENGTH_SHORT).show()
            dismiss()
        }
        onDispose { hub.capture = null }
    }
    val binding = s.buttons.firstOrNull { it.action == action.name }
    GlassDialog(onDismiss = onDismiss, modifier = Modifier.width(560.dp), initialFocus = cancel) {
        Text(stringResource(R.string.buttons_press_title, stringResource(action.title)), style = Type.title)
        Text(stringResource(R.string.buttons_press_hint), style = Type.body, color = Palette.TextSecondary)
        val serviceOn = rememberServiceEnabled()
        if (!serviceOn) Text(stringResource(R.string.buttons_capture_service_hint), style = Type.body, color = Palette.TextSecondary)
        Row(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
            GlassButton(stringResource(R.string.action_cancel), onDismiss, focusRequester = cancel)
            if (!serviceOn) {
                GlassButton(stringResource(R.string.buttons_turn_on), {
                    onDismiss()
                    openAccessibility()
                }, icon = Icons.Outlined.AccessibilityNew)
            }
            if (binding != null) {
                GlassButton(stringResource(R.string.buttons_clear), {
                    vm.update { it.copy(buttons = it.buttons.filter { b -> b.action != action.name }) }
                    onDismiss()
                }, icon = Icons.Outlined.Close)
            }
        }
    }
}
