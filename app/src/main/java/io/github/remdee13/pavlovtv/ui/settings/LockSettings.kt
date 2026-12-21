package io.github.remdee13.pavlovtv.ui.settings

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.lazy.LazyListScope
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.Lock
import androidx.compose.material.icons.outlined.LockOpen
import androidx.compose.material.icons.outlined.Password
import androidx.compose.material.icons.outlined.Pin
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import io.github.remdee13.pavlovtv.R
import io.github.remdee13.pavlovtv.data.LauncherSettings
import io.github.remdee13.pavlovtv.ui.LauncherViewModel

/**
 * Parental lock: chosen apps (and, if wanted, these settings) open only with a four-digit PIN.
 * Everything but the explanation stays hidden until the PIN is entered.
 */
internal fun LazyListScope.lockPage(vm: LauncherViewModel, s: LauncherSettings, unlocked: Boolean, onSetPin: () -> Unit, onUnlock: () -> Unit) {
    item { Hint(stringResource(R.string.lock_hint)) }
    if (s.pinHash == null) {
        item { SettingRow(stringResource(R.string.lock_set_pin), onSetPin, icon = Icons.Outlined.Pin) }
        item { Hint(stringResource(R.string.lock_limits)) }
        return
    }
    if (!unlocked) {
        item { SettingRow(stringResource(R.string.lock_enter_to_change), onUnlock, icon = Icons.Outlined.Lock) }
        return
    }
    item {
        ToggleRow(
            stringResource(R.string.lock_settings), s.lockSettings, { v -> vm.update { it.copy(lockSettings = v) } },
            subtitle = stringResource(R.string.lock_settings_hint),
        )
    }
    item { PageHeader(stringResource(R.string.lock_apps, s.lockedApps.size)) }
    item {
        val apps by vm.allApps.collectAsState()
        Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
            apps.forEach { app ->
                ToggleRow(app.label, app.key in s.lockedApps, { on ->
                    vm.update { st -> st.copy(lockedApps = if (on) (st.lockedApps + app.key).distinct() else st.lockedApps - app.key) }
                })
            }
        }
    }
    item { PageHeader(stringResource(R.string.lock_pin)) }
    item { SettingRow(stringResource(R.string.lock_change_pin), onSetPin, icon = Icons.Outlined.Password) }
    item {
        SettingRow(
            stringResource(R.string.lock_turn_off),
            { vm.update { it.copy(pinHash = null, lockedApps = emptyList(), lockSettings = false) } },
            icon = Icons.Outlined.LockOpen,
        )
    }
    item { Hint(stringResource(R.string.lock_limits)) }
    item { Hint(stringResource(R.string.lock_forgot)) }
}
