package io.github.remdee13.pavlovtv.ui.settings

import android.widget.Toast
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.lifecycle.lifecycleScope
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import androidx.tv.material3.Text
import io.github.remdee13.pavlovtv.R
import io.github.remdee13.pavlovtv.data.AppLocale
import io.github.remdee13.pavlovtv.data.SettingsBackup
import io.github.remdee13.pavlovtv.graph
import io.github.remdee13.pavlovtv.net.BackupPageText
import io.github.remdee13.pavlovtv.net.BackupServer
import io.github.remdee13.pavlovtv.ui.components.GlassButton
import io.github.remdee13.pavlovtv.ui.components.GlassDialog
import io.github.remdee13.pavlovtv.ui.components.QrCode
import io.github.remdee13.pavlovtv.ui.theme.Palette
import io.github.remdee13.pavlovtv.ui.theme.Type
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import java.io.File

/**
 * Settings to and from a phone: the QR code opens a page there that downloads them as a file
 * or sends a saved file back. A restored language restarts the screen in that language.
 */
@Composable
internal fun BackupDialog(onLanguage: (String) -> Unit, onDismiss: () -> Unit) {
    val context = LocalContext.current
    val graph = context.graph
    val scope = rememberCoroutineScope()
    // The restart after a restore must happen even if the dialog is closed during its short wait.
    val screenScope = LocalLifecycleOwner.current.lifecycleScope
    var address by remember { mutableStateOf<String?>(null) }
    var failed by remember { mutableStateOf(false) }
    var restored by remember { mutableStateOf(false) }
    DisposableEffect(Unit) {
        val text = BackupPageText(
            title = context.getString(R.string.backup_page_title),
            saveHint = context.getString(R.string.backup_page_save_hint),
            save = context.getString(R.string.backup_page_save),
            restoreHint = context.getString(R.string.backup_page_restore_hint),
            restore = context.getString(R.string.backup_page_restore),
            confirm = context.getString(R.string.backup_page_confirm),
            restoring = context.getString(R.string.backup_page_restoring),
            done = context.getString(R.string.backup_page_done),
            bad = context.getString(R.string.backup_page_bad),
        )
        val files = context.filesDir.canonicalPath + File.separator
        val server = BackupServer(
            text,
            export = { SettingsBackup.export(graph.settings.current, AppLocale.stored(context)) },
            restore = restore@{ body ->
                // Only a picture this app keeps, and only if it is still here.
                val backup = SettingsBackup.parse(body) { path ->
                    runCatching { File(path).let { it.isFile && it.canonicalPath.startsWith(files) } }.getOrDefault(false)
                } ?: return@restore false
                graph.settings.update { SettingsBackup.applied(it, backup.settings) }
                val newLanguage = backup.language != AppLocale.stored(context)
                // Stored now, so it holds even if the dialog closes before the restart below.
                if (newLanguage) AppLocale.store(context, backup.language)
                screenScope.launch {
                    restored = true
                    Toast.makeText(context, R.string.backup_restored, Toast.LENGTH_SHORT).show()
                    if (newLanguage) {
                        // Let the phone show its answer before the TV screen restarts in that language.
                        delay(1500)
                        onLanguage(backup.language)
                    }
                }
                true
            },
        )
        address = runCatching { server.start(scope) }.getOrNull()
        failed = address == null
        onDispose { server.stop() }
    }
    GlassDialog(onDismiss = onDismiss, modifier = Modifier.width(680.dp)) {
        Text(stringResource(R.string.backup_title), style = Type.title)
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
                    Text(stringResource(R.string.backup_step3), style = Type.body)
                    Spacer(Modifier.height(4.dp))
                    Text(url, style = Type.small, color = Palette.Accent)
                    if (restored) Text(stringResource(R.string.backup_restored), style = Type.small, color = Palette.Warm)
                }
            }
        }
        Text(stringResource(R.string.backup_note), style = Type.small, color = Palette.TextTertiary)
        GlassButton(stringResource(R.string.action_done), onDismiss, accent = true)
    }
}
