package io.github.remdee13.pavlovtv.ui.home

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.Restore
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import androidx.tv.material3.Text
import coil.compose.AsyncImage
import coil.request.ImageRequest
import io.github.remdee13.pavlovtv.R
import io.github.remdee13.pavlovtv.data.AppEntry
import io.github.remdee13.pavlovtv.graph
import io.github.remdee13.pavlovtv.ui.components.GlassButton
import io.github.remdee13.pavlovtv.ui.components.GlassCard
import io.github.remdee13.pavlovtv.ui.components.GlassDialog
import io.github.remdee13.pavlovtv.ui.components.QrCode
import io.github.remdee13.pavlovtv.ui.settings.Hint
import io.github.remdee13.pavlovtv.ui.theme.Palette
import io.github.remdee13.pavlovtv.ui.theme.Type
import io.github.remdee13.pavlovtv.wallpaper.UploadPageText
import io.github.remdee13.pavlovtv.wallpaper.UploadServer
import kotlinx.coroutines.launch

private val ThumbShape = RoundedCornerShape(14.dp)
/** Enough to choose from without loading a whole library of thumbnails on a small TV. */
private const val MAX_THUMBS = 40

/**
 * A picture of the user's own for an app's tile: sent from the phone through a QR code, or one of
 * the favorite pictures already on the TV. It is cropped to 16:9 around the middle.
 */
@Composable
fun AppCoverDialog(app: AppEntry, onDismiss: () -> Unit) {
    val context = LocalContext.current
    val covers = context.graph.covers
    val photos by context.graph.photos.photos.collectAsState()
    val versions by covers.versions.collectAsState()
    val scope = rememberCoroutineScope()
    var address by remember { mutableStateOf<String?>(null) }
    var noNetwork by remember { mutableStateOf(false) }
    var message by remember { mutableStateOf<String?>(null) }
    val done = remember { FocusRequester() }
    DisposableEffect(app.key) {
        val text = UploadPageText(
            title = context.getString(R.string.cover_title, app.label),
            hint = context.getString(R.string.cover_page_hint, app.label),
            choose = context.getString(R.string.cover_page_choose),
            sending = context.getString(R.string.upload_page_sending),
            done = context.getString(R.string.cover_page_done),
            failed = context.getString(R.string.upload_page_failed),
        )
        val server = UploadServer(text, multiple = false, save = { bytes -> covers.save(app.key, bytes) }) {
            scope.launch { message = context.getString(R.string.cover_saved) }
        }
        address = runCatching { server.start(scope) }.getOrNull()
        noNetwork = address == null
        onDispose { server.stop() }
    }
    GlassDialog(onDismiss = onDismiss, modifier = Modifier.width(780.dp), initialFocus = done) {
        Text(stringResource(R.string.cover_title, app.label), style = Type.title)
        val url = address
        if (url == null) {
            Text(stringResource(if (noNetwork) R.string.upload_no_network else R.string.weather_loading), style = Type.body, color = Palette.TextSecondary)
        } else {
            Row(verticalAlignment = Alignment.CenterVertically) {
                QrCode(url, Modifier.size(150.dp))
                Spacer(Modifier.width(24.dp))
                Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                    Text(stringResource(R.string.upload_step1), style = Type.body)
                    Text(stringResource(R.string.upload_step2), style = Type.body)
                    Text(stringResource(R.string.cover_step3), style = Type.body)
                    Text(url, style = Type.small, color = Palette.Accent)
                }
            }
        }
        Text(stringResource(R.string.cover_favorites), style = Type.body, color = Palette.TextSecondary)
        if (photos.isEmpty()) {
            Hint(stringResource(R.string.cover_no_favorites))
        } else {
            LazyRow(horizontalArrangement = Arrangement.spacedBy(12.dp), contentPadding = PaddingValues(horizontal = 6.dp, vertical = 8.dp)) {
                items(photos.take(MAX_THUMBS), key = { it.path }) { file ->
                    GlassCard(
                        onClick = {
                            scope.launch {
                                // Chosen on the TV: back to the tile at once, where the new cover shows.
                                if (covers.save(app.key, file) != null) onDismiss() else message = context.getString(R.string.cover_failed)
                            }
                        },
                        modifier = Modifier.size(160.dp, 90.dp),
                        shape = ThumbShape,
                        focusedScale = 1.08f,
                        rimOnTop = true,
                    ) {
                        AsyncImage(
                            model = remember(file) { ImageRequest.Builder(context).data(file).size(320, 180).build() },
                            contentDescription = null,
                            contentScale = ContentScale.Crop,
                            modifier = Modifier.fillMaxSize().clip(ThumbShape),
                        )
                    }
                }
            }
        }
        message?.let { Text(it, style = Type.small, color = Palette.Warm) }
        Row(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
            GlassButton(stringResource(R.string.action_done), onDismiss, accent = true, focusRequester = done)
            if (app.key in versions) {
                GlassButton(
                    stringResource(R.string.cover_reset),
                    {
                        covers.remove(app.key)
                        message = null
                    },
                    icon = Icons.Outlined.Restore,
                )
            }
        }
    }
}
