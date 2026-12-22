package io.github.remdee13.pavlovtv.ui.tools

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.lazy.items
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.Add
import androidx.compose.material.icons.outlined.CheckBox
import androidx.compose.material.icons.outlined.CheckBoxOutlineBlank
import androidx.compose.material.icons.outlined.DeleteSweep
import androidx.compose.material.icons.outlined.PhoneAndroid
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import io.github.remdee13.pavlovtv.R
import io.github.remdee13.pavlovtv.data.Notes
import io.github.remdee13.pavlovtv.ui.LauncherViewModel
import io.github.remdee13.pavlovtv.ui.components.GlassButton
import io.github.remdee13.pavlovtv.ui.settings.Hint
import io.github.remdee13.pavlovtv.ui.settings.SettingRow
import io.github.remdee13.pavlovtv.ui.settings.TextInputDialog

/** The notes and shopping list: OK ticks a line off, a long press removes it. */
@OptIn(ExperimentalLayoutApi::class)
@Composable
fun NotesScreen(vm: LauncherViewModel, onBack: () -> Unit, openRemote: () -> Unit) {
    val s by vm.settings.collectAsState()
    var adding by remember { mutableStateOf(false) }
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
