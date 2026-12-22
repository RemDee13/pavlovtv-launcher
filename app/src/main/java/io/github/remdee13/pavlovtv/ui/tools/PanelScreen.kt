package io.github.remdee13.pavlovtv.ui.tools

import android.content.Context
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyListScope
import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.tv.material3.Text
import io.github.remdee13.pavlovtv.R
import io.github.remdee13.pavlovtv.ui.components.GlassPanel
import io.github.remdee13.pavlovtv.ui.components.ScreenLayer
import io.github.remdee13.pavlovtv.ui.settings.Hint
import io.github.remdee13.pavlovtv.ui.theme.Type

/** A tall glass panel in the middle of the screen with a scrolling list: notes, radio, screen time. */
@Composable
fun PanelScreen(
    title: String,
    onBack: () -> Unit,
    initialFocus: FocusRequester?,
    width: Dp = 760.dp,
    subtitle: String? = null,
    state: LazyListState = rememberLazyListState(),
    content: LazyListScope.() -> Unit,
) {
    ScreenLayer(onBack = onBack, scrim = Color.Black.copy(alpha = 0.5f), initialFocus = initialFocus) {
        GlassPanel(
            Modifier.align(Alignment.Center).width(width).fillMaxHeight().padding(vertical = 28.dp),
            shape = RoundedCornerShape(30.dp),
            strength = 1f,
        ) {
            LazyColumn(
                Modifier.fillMaxSize(),
                state = state,
                contentPadding = PaddingValues(24.dp),
                verticalArrangement = Arrangement.spacedBy(10.dp),
            ) {
                item(key = "panel_title") {
                    Column(Modifier.padding(start = 6.dp, bottom = 4.dp)) {
                        Text(title, style = Type.title.copy(fontSize = 22.sp))
                        if (subtitle != null) Hint(subtitle, Modifier.padding(top = 4.dp))
                    }
                }
                content()
            }
        }
    }
}

/** "2 h 15 min", "45 min", "<1 min". */
fun durationText(context: Context, ms: Long): String {
    val minutes = ms / 60_000
    return when {
        minutes < 1 -> context.getString(R.string.duration_less_minute)
        minutes < 60 -> context.getString(R.string.duration_m, minutes.toInt())
        else -> context.getString(R.string.duration_hm, (minutes / 60).toInt(), (minutes % 60).toInt())
    }
}
