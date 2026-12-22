package io.github.remdee13.pavlovtv.ui.tools

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.items
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.Add
import androidx.compose.material.icons.outlined.AddAlarm
import androidx.compose.material.icons.outlined.Alarm
import androidx.compose.material.icons.outlined.AlarmOff
import androidx.compose.material.icons.outlined.Check
import androidx.compose.material.icons.outlined.CheckBox
import androidx.compose.material.icons.outlined.CheckBoxOutlineBlank
import androidx.compose.material.icons.outlined.DeleteSweep
import androidx.compose.material.icons.outlined.PhoneAndroid
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import androidx.tv.material3.Text
import io.github.remdee13.pavlovtv.R
import io.github.remdee13.pavlovtv.data.DailyReminder
import io.github.remdee13.pavlovtv.data.DailyReminders
import io.github.remdee13.pavlovtv.data.Notes
import io.github.remdee13.pavlovtv.ui.LauncherViewModel
import io.github.remdee13.pavlovtv.ui.components.GlassButton
import io.github.remdee13.pavlovtv.ui.components.GlassDialog
import io.github.remdee13.pavlovtv.ui.components.TogglePill
import io.github.remdee13.pavlovtv.ui.settings.GlassTextField
import io.github.remdee13.pavlovtv.ui.settings.Hint
import io.github.remdee13.pavlovtv.ui.settings.PageHeader
import io.github.remdee13.pavlovtv.ui.settings.SettingRow
import io.github.remdee13.pavlovtv.ui.settings.StepperRow
import io.github.remdee13.pavlovtv.ui.settings.TextInputDialog
import io.github.remdee13.pavlovtv.ui.settings.ToggleRow
import io.github.remdee13.pavlovtv.ui.theme.Type
import java.time.LocalTime
import java.time.format.DateTimeFormatter

/**
 * The notes and shopping list: OK ticks a line off, a long press removes it. Below them the daily
 * reminders: OK changes one, a long press turns it off or on.
 */
@OptIn(ExperimentalLayoutApi::class)
@Composable
fun NotesScreen(vm: LauncherViewModel, onBack: () -> Unit, openRemote: () -> Unit) {
    val s by vm.settings.collectAsState()
    var adding by remember { mutableStateOf(false) }
    var addingDaily by remember { mutableStateOf(false) }
    var editing by remember { mutableStateOf<DailyReminder?>(null) }
    val locale = LocalConfiguration.current.locales[0]
    val first = remember { FocusRequester() }
    PanelScreen(stringResource(R.string.notes_title), onBack, first, width = 680.dp, subtitle = stringResource(R.string.notes_hint)) {
        item(key = "actions") {
            FlowRow(horizontalArrangement = Arrangement.spacedBy(10.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                GlassButton(stringResource(R.string.notes_add), { adding = true }, icon = Icons.Outlined.Add, focusRequester = first, accent = true)
                GlassButton(stringResource(R.string.notes_from_phone), openRemote, icon = Icons.Outlined.PhoneAndroid)
                if (s.notes.any { it.done }) {
                    GlassButton(stringResource(R.string.notes_clear_done), { vm.update { it.copy(notes = Notes.clearDone(it.notes)) } }, icon = Icons.Outlined.DeleteSweep)
                }
            }
        }
        if (s.notes.isEmpty()) {
            item(key = "empty") { Hint(stringResource(R.string.notes_empty)) }
        }
        items(s.notes, key = { it.id }) { note ->
            SettingRow(
                note.text,
                onClick = { vm.update { it.copy(notes = Notes.toggle(it.notes, note.id)) } },
                onLongClick = { vm.update { it.copy(notes = Notes.remove(it.notes, note.id)) } },
                icon = if (note.done) Icons.Outlined.CheckBox else Icons.Outlined.CheckBoxOutlineBlank,
            )
        }
        item(key = "daily_header") {
            Column {
                PageHeader(stringResource(R.string.daily_section))
                Hint(stringResource(R.string.daily_hint))
            }
        }
        items(s.dailyReminders, key = { "daily_${it.id}" }) { r ->
            val time = DailyReminders.clock(r.minute, s.use24h, locale)
            SettingRow(
                r.text,
                onClick = { editing = r },
                onLongClick = { vm.update { it.copy(dailyReminders = DailyReminders.toggle(it.dailyReminders, r.id)) } },
                subtitle = if (r.on) time else stringResource(R.string.daily_off, time),
                icon = if (r.on) Icons.Outlined.Alarm else Icons.Outlined.AlarmOff,
                trailing = { TogglePill(r.on) },
            )
        }
        if (s.dailyReminders.size < DailyReminders.MAX) {
            item(key = "daily_add") {
                GlassButton(stringResource(R.string.daily_add), { addingDaily = true }, icon = Icons.Outlined.AddAlarm)
            }
        }
    }
    if (addingDaily) {
        DailyReminderDialog(
            initial = null,
            use24h = s.use24h,
            onSave = { text, minute, _ -> vm.update { it.copy(dailyReminders = DailyReminders.add(it.dailyReminders, text, minute)) } },
            onRemove = null,
            onDismiss = { addingDaily = false },
        )
    }
    editing?.let { r ->
        DailyReminderDialog(
            initial = r,
            use24h = s.use24h,
            onSave = { text, minute, on -> vm.update { it.copy(dailyReminders = DailyReminders.edit(it.dailyReminders, r.id, text, minute, on)) } },
            onRemove = { vm.update { it.copy(dailyReminders = DailyReminders.remove(it.dailyReminders, r.id)) } },
            onDismiss = { editing = null },
        )
    }
    if (adding) {
        TextInputDialog(
            title = stringResource(R.string.notes_add),
            initial = "",
            placeholder = stringResource(R.string.notes_placeholder),
            onDismiss = { adding = false },
            onDone = { text -> if (text.isNotBlank()) vm.update { it.copy(notes = Notes.add(it.notes, text)) } },
        )
    }
}

/** What to remind of and when: left and right change the hour and the minutes. */
@Composable
private fun DailyReminderDialog(
    initial: DailyReminder?,
    use24h: Boolean,
    onSave: (text: String, minute: Int, on: Boolean) -> Unit,
    onRemove: (() -> Unit)?,
    onDismiss: () -> Unit,
) {
    val locale = LocalConfiguration.current.locales[0]
    var text by remember { mutableStateOf(initial?.text.orEmpty()) }
    var minute by remember { mutableIntStateOf(initial?.minute ?: DailyReminders.nextHour(LocalTime.now())) }
    var on by remember { mutableStateOf(initial?.on ?: true) }
    val field = remember { FocusRequester() }
    val hour = minute / 60
    val hourText = if (use24h) "%02d".format(hour) else LocalTime.of(hour, 0).format(DateTimeFormatter.ofPattern("h a", locale))
    fun stepMinutes(by: Int) {
        minute = hour * 60 + ((minute % 60 + by) % 60 + 60) % 60
    }
    fun save() {
        if (text.isBlank()) return
        onSave(text, minute, on)
        onDismiss()
    }
    GlassDialog(onDismiss = onDismiss, modifier = Modifier.width(600.dp), initialFocus = field) {
        Text(stringResource(if (initial == null) R.string.daily_add else R.string.daily_edit), style = Type.title)
        GlassTextField(text, { text = it }, stringResource(R.string.daily_placeholder), focusRequester = field)
        StepperRow(stringResource(R.string.daily_hour), hourText, { minute = DailyReminders.wrap(minute - 60) }, { minute = DailyReminders.wrap(minute + 60) })
        StepperRow(stringResource(R.string.daily_minutes), "%02d".format(minute % 60), { stepMinutes(-5) }, { stepMinutes(5) })
        if (initial != null) ToggleRow(stringResource(R.string.daily_enabled), on, { on = it })
        Hint(stringResource(R.string.daily_every_day, DailyReminders.clock(minute, use24h, locale)))
        Row(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
            GlassButton(stringResource(R.string.action_save), ::save, icon = Icons.Outlined.Check, accent = true)
            if (onRemove != null) GlassButton(stringResource(R.string.action_remove), { onRemove(); onDismiss() })
            GlassButton(stringResource(R.string.action_cancel), onDismiss)
        }
    }
}
