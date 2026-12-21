package io.github.remdee13.pavlovtv.ui.settings

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyListScope
import androidx.compose.foundation.lazy.items
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.AccessibilityNew
import androidx.compose.material.icons.outlined.Add
import androidx.compose.material.icons.outlined.Delete
import androidx.compose.material.icons.outlined.Event
import androidx.compose.material.icons.outlined.Link
import androidx.compose.material.icons.outlined.PhoneAndroid
import androidx.compose.material.icons.outlined.Refresh
import androidx.tv.material3.Icon
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.unit.dp
import androidx.tv.material3.Text
import io.github.remdee13.pavlovtv.R
import io.github.remdee13.pavlovtv.data.CalendarRepository
import io.github.remdee13.pavlovtv.data.LauncherSettings
import io.github.remdee13.pavlovtv.data.Reminders
import io.github.remdee13.pavlovtv.net.FeedPageText
import io.github.remdee13.pavlovtv.ui.LauncherViewModel
import io.github.remdee13.pavlovtv.ui.calendar.countryLabel
import io.github.remdee13.pavlovtv.ui.components.GlassButton
import io.github.remdee13.pavlovtv.ui.components.GlassDialog
import io.github.remdee13.pavlovtv.ui.currentLocale
import io.github.remdee13.pavlovtv.ui.theme.Palette
import io.github.remdee13.pavlovtv.ui.theme.Type
import kotlinx.coroutines.launch

/** Holidays of the cities' countries, the calendars added by link, and the widget switch. */
internal fun LazyListScope.calendarPage(vm: LauncherViewModel, s: LauncherSettings, onType: () -> Unit, onPhone: () -> Unit, openAccessibility: () -> Unit) {
    item {
        ToggleRow(
            stringResource(R.string.home_show_widget), s.showCalendar, { v -> vm.update { it.copy(showCalendar = v) } },
            subtitle = stringResource(R.string.calendar_widget_hint),
        )
    }

    // Off unless asked for: a card over whatever is on screen.
    item { PageHeader(stringResource(R.string.reminders_title)) }
    item {
        ToggleRow(
            stringResource(R.string.reminders_toggle), s.calendarReminders, { v -> vm.update { it.copy(calendarReminders = v) } },
            subtitle = stringResource(R.string.reminders_hint),
        )
    }
    if (s.calendarReminders) {
        item {
            val choices = Reminders.CHOICES
            val i = choices.indexOf(s.reminderMinutes).coerceAtLeast(0)
            StepperRow(
                stringResource(R.string.reminders_before),
                stringResource(R.string.reminders_minutes, s.reminderMinutes),
                onDecrease = { vm.update { it.copy(reminderMinutes = choices[(i - 1).coerceAtLeast(0)]) } },
                onIncrease = { vm.update { it.copy(reminderMinutes = choices[(i + 1) % choices.size]) } },
            )
        }
        item {
            // Reminders come from the remote buttons service: without it there is nothing to draw them.
            if (!rememberServiceEnabled()) {
                SettingRow(
                    stringResource(R.string.buttons_turn_on), openAccessibility,
                    subtitle = stringResource(R.string.reminders_needs_service), icon = Icons.Outlined.AccessibilityNew,
                )
            }
        }
    }

    item { PageHeader(stringResource(R.string.calendar_holidays)) }
    item {
        ToggleRow(
            stringResource(R.string.calendar_show_holidays), s.showHolidays, { v -> vm.update { it.copy(showHolidays = v) } },
            subtitle = stringResource(R.string.calendar_holidays_hint),
        )
    }
    if (s.showHolidays) {
        val countries = vm.holidayCountries()
        items(countries, key = { "country_$it" }) { code ->
            val on = code !in s.hiddenHolidayCountries
            ToggleRow(countryLabel(code, currentLocale()), on, { v ->
                vm.update { st -> st.copy(hiddenHolidayCountries = if (v) st.hiddenHolidayCountries - code else (st.hiddenHolidayCountries + code).distinct()) }
            })
        }
    }

    item { PageHeader(stringResource(R.string.calendar_mine, s.calendars.size, CalendarRepository.MAX_CALENDARS)) }
    items(s.calendars, key = { "calendar_" + it.url }) { feed ->
        val failed by vm.calendarFailed.collectAsState()
        // The address is a secret key to the calendar: only its site is shown.
        val host = runCatching { java.net.URI(feed.url.replaceFirst("webcal://", "https://")).host }.getOrNull().orEmpty()
        val state = if (feed.url in failed) stringResource(R.string.calendar_feed_failed) + " · " else ""
        SettingRow(
            title = feed.name,
            subtitle = state + host + " · " + stringResource(R.string.tap_to_remove),
            onClick = { vm.update { st -> st.copy(calendars = st.calendars.filter { it.url != feed.url }) } },
            icon = Icons.Outlined.Event,
            trailing = { Icon(Icons.Outlined.Delete, contentDescription = null, tint = Palette.TextTertiary) },
        )
    }
    if (s.calendars.size < CalendarRepository.MAX_CALENDARS) {
        item {
            SettingRow(
                stringResource(R.string.calendar_add_from_phone), onClick = onPhone, icon = Icons.Outlined.PhoneAndroid,
                subtitle = stringResource(R.string.calendar_add_from_phone_hint),
            )
        }
        item { SettingRow(stringResource(R.string.calendar_add_link), onClick = onType, icon = Icons.Outlined.Link) }
    }
    if (s.calendars.isNotEmpty()) {
        item { SettingRow(stringResource(R.string.action_refresh), onClick = { vm.refreshCalendar() }, icon = Icons.Outlined.Refresh) }
    }
    item { Hint(stringResource(R.string.calendar_how_google)) }
    item { Hint(stringResource(R.string.calendar_how_apple)) }
    item { Hint(stringResource(R.string.calendar_how_outlook)) }
    item { Hint(stringResource(R.string.calendar_attribution)) }
}

/** Type a calendar's iCal address with the remote; it is read once before it is kept. */
@Composable
internal fun AddCalendarDialog(add: suspend (String) -> String?, onDismiss: () -> Unit) {
    var text by remember { mutableStateOf("") }
    var status by remember { mutableStateOf<String?>(null) }
    var checking by remember { mutableStateOf(false) }
    val scope = rememberCoroutineScope()
    val field = remember { FocusRequester() }
    val context = LocalContext.current
    fun submit() {
        val input = text.trim()
        if (input.isEmpty() || checking) return
        checking = true
        status = context.getString(R.string.calendar_checking)
        scope.launch {
            val name = add(input)
            checking = false
            status = if (name != null) {
                text = ""
                context.getString(R.string.calendar_added, name)
            } else {
                context.getString(R.string.calendar_not_found)
            }
        }
    }
    GlassDialog(onDismiss = onDismiss, modifier = Modifier.width(620.dp), initialFocus = field) {
        Text(stringResource(R.string.calendar_add_link), style = Type.title)
        Text(stringResource(R.string.calendar_how_google), style = Type.small, color = Palette.TextTertiary)
        GlassTextField(text, { text = it }, "webcal://… / https://….ics", focusRequester = field, keyboardType = KeyboardType.Uri, onAction = ::submit)
        status?.let { Text(it, style = Type.body, color = if (checking) Palette.TextSecondary else Palette.Accent) }
        Row(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
            GlassButton(stringResource(R.string.news_add), ::submit, icon = Icons.Outlined.Add, accent = true)
            GlassButton(stringResource(R.string.action_done), onDismiss)
        }
    }
}

/** The phone opens a page where the calendar's secret link is pasted: no typing it with the remote. */
@Composable
internal fun PhoneCalendarDialog(add: suspend (String) -> String?, onDismiss: () -> Unit) {
    val context = LocalContext.current
    PhoneLinkDialog(
        title = stringResource(R.string.calendar_add_from_phone),
        step3 = stringResource(R.string.calendar_phone_step3),
        page = {
            FeedPageText(
                title = context.getString(R.string.calendar_phone_page_title),
                hint = context.getString(R.string.calendar_phone_page_hint),
                placeholder = "webcal://… / https://….ics",
                add = context.getString(R.string.news_add),
                checking = context.getString(R.string.calendar_checking),
                added = context.getString(R.string.calendar_added, "{name}"),
                notFound = context.getString(R.string.calendar_not_found),
            )
        },
        add = add,
        onDismiss = onDismiss,
    )
}
