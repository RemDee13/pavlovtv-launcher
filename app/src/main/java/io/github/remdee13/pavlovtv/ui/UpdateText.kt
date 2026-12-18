package io.github.remdee13.pavlovtv.ui

import androidx.compose.runtime.Composable
import androidx.compose.ui.res.stringResource
import io.github.remdee13.pavlovtv.R
import io.github.remdee13.pavlovtv.update.UpdateError
import io.github.remdee13.pavlovtv.update.UpdatePhase
import io.github.remdee13.pavlovtv.update.UpdateState
import kotlin.math.roundToInt

/** Text of the home screen's update button, or null when there is nothing to update. */
@Composable
fun updateButtonText(state: UpdateState): String? {
    val version = state.release?.version ?: return null
    return when (state.phase) {
        UpdatePhase.AVAILABLE, UpdatePhase.NEEDS_PERMISSION, UpdatePhase.FAILED -> stringResource(R.string.update_button, version)
        UpdatePhase.DOWNLOADING -> stringResource(R.string.update_downloading, (state.progress * 100).roundToInt())
        UpdatePhase.INSTALLING -> stringResource(R.string.update_installing)
        UpdatePhase.IDLE, UpdatePhase.CHECKING, UpdatePhase.UP_TO_DATE -> null
    }
}

/** Title and subtitle of the update row in Settings → About. */
@Composable
fun updateStatusText(state: UpdateState): Pair<String, String?> {
    val version = state.release?.version
    return when (state.phase) {
        UpdatePhase.IDLE -> stringResource(R.string.update_check) to null
        UpdatePhase.CHECKING -> stringResource(R.string.update_checking) to null
        UpdatePhase.UP_TO_DATE -> stringResource(R.string.update_latest) to null
        UpdatePhase.AVAILABLE -> stringResource(R.string.update_button, version.orEmpty()) to null
        UpdatePhase.DOWNLOADING -> stringResource(R.string.update_downloading, (state.progress * 100).roundToInt()) to null
        UpdatePhase.INSTALLING -> stringResource(R.string.update_installing) to stringResource(R.string.update_installing_hint)
        UpdatePhase.NEEDS_PERMISSION -> stringResource(R.string.update_permission) to stringResource(R.string.update_permission_hint)
        UpdatePhase.FAILED -> {
            val title = if (version != null) stringResource(R.string.update_button, version) else stringResource(R.string.update_check)
            val error = when (state.error) {
                UpdateError.BAD_FILE -> R.string.update_error_file
                UpdateError.SIGNATURE -> R.string.update_error_signature
                UpdateError.INSTALL -> R.string.update_error_install
                UpdateError.NETWORK, null -> R.string.update_error_network
            }
            title to stringResource(error)
        }
    }
}
