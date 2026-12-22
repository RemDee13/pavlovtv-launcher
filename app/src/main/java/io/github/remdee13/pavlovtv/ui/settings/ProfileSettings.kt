package io.github.remdee13.pavlovtv.ui.settings

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyListScope
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.Delete
import androidx.compose.material.icons.outlined.Edit
import androidx.compose.material.icons.outlined.PersonAdd
import androidx.compose.material.icons.outlined.SwapHoriz
import androidx.compose.material.icons.outlined.Tune
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.tv.material3.Text
import io.github.remdee13.pavlovtv.R
import io.github.remdee13.pavlovtv.data.LauncherSettings
import io.github.remdee13.pavlovtv.data.Profile
import io.github.remdee13.pavlovtv.data.Profiles
import io.github.remdee13.pavlovtv.ui.LauncherViewModel
import io.github.remdee13.pavlovtv.ui.components.GlassButton
import io.github.remdee13.pavlovtv.ui.components.GlassDialog
import io.github.remdee13.pavlovtv.ui.theme.Type

private val AvatarColors = listOf(
    Color(0xFF8AB4FF), Color(0xFFFFC46B), Color(0xFF9BE39B), Color(0xFFFF8FB1), Color(0xFFB89CFF), Color(0xFF6ED8D0),
)

/** A round badge with the profile's first letter. */
@Composable
fun ProfileAvatar(profile: Profile, size: Dp = 28.dp) {
    Box(
        Modifier.size(size).background(AvatarColors[profile.color.mod(AvatarColors.size)], CircleShape),
        contentAlignment = Alignment.Center,
    ) {
        Text(
            profile.name.take(1).uppercase(),
            style = Type.body.copy(fontWeight = FontWeight.SemiBold, fontSize = (size.value * 0.5f).sp),
            color = Color(0xFF0B1A33),
        )
    }
}

internal fun LazyListScope.profilesPage(s: LauncherSettings, onAdd: () -> Unit, onOptions: (Int) -> Unit) {
    item { Hint(stringResource(R.string.profiles_hint)) }
    itemsIndexed(s.profiles, key = { i, p -> "profile_$i" + p.name }) { i, profile ->
        SettingRow(
            profile.name,
            onClick = { onOptions(i) },
            subtitle = if (i == s.activeProfile) stringResource(R.string.profiles_active) else null,
            trailing = { ProfileAvatar(profile) },
        )
    }
    if (s.profiles.size < Profiles.MAX) {
        item {
            SettingRow(
                stringResource(R.string.profiles_add),
                onClick = onAdd,
                icon = Icons.Outlined.PersonAdd,
                subtitle = stringResource(if (s.profiles.isEmpty()) R.string.profiles_add_first_hint else R.string.profiles_add_hint),
            )
        }
    }
}

@Composable
internal fun ProfileOptionsDialog(vm: LauncherViewModel, s: LauncherSettings, index: Int, onRename: () -> Unit, onDismiss: () -> Unit) {
    val profile = s.profiles.getOrNull(index) ?: return onDismiss()
    val first = remember { FocusRequester() }
    GlassDialog(onDismiss = onDismiss, modifier = Modifier.width(520.dp), initialFocus = first) {
        Text(profile.name, style = Type.title)
        if (index != s.activeProfile) {
            SettingRow(stringResource(R.string.profiles_switch), onClick = { vm.update { Profiles.switch(it, index) }; onDismiss() }, icon = Icons.Outlined.SwapHoriz, focusRequester = first)
        }
        SettingRow(stringResource(R.string.profiles_rename), onClick = onRename, icon = Icons.Outlined.Edit, focusRequester = if (index == s.activeProfile) first else null)
        SettingRow(
            stringResource(R.string.profiles_delete),
            onClick = { vm.update { Profiles.remove(it, index) }; onDismiss() },
            icon = Icons.Outlined.Delete,
            subtitle = stringResource(R.string.profiles_delete_hint),
        )
        GlassButton(stringResource(R.string.action_cancel), onDismiss)
    }
}

/** "Who is watching?": from the profile button on home and from the quick panel. */
@Composable
fun ProfilePickerDialog(vm: LauncherViewModel, s: LauncherSettings, onManage: () -> Unit, onDismiss: () -> Unit) {
    val first = remember { FocusRequester() }
    GlassDialog(onDismiss = onDismiss, modifier = Modifier.width(480.dp), initialFocus = first) {
        Text(stringResource(R.string.profiles_pick), style = Type.title)
        s.profiles.forEachIndexed { i, profile ->
            SettingRow(
                profile.name,
                onClick = {
                    vm.update { Profiles.switch(it, i) }
                    onDismiss()
                },
                subtitle = if (i == s.activeProfile) stringResource(R.string.profiles_active) else null,
                focusRequester = if (i == s.activeProfile) first else null,
                trailing = { ProfileAvatar(profile) },
            )
        }
        SettingRow(stringResource(R.string.profiles_manage), onClick = onManage, icon = Icons.Outlined.Tune)
    }
}
