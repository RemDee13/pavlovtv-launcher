package io.github.remdee13.pavlovtv.buttons

import android.accessibilityservice.AccessibilityService
import android.graphics.PixelFormat
import android.view.Gravity
import android.view.WindowManager
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.Timer
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.produceState
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.ComposeView
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleOwner
import androidx.lifecycle.LifecycleRegistry
import androidx.lifecycle.setViewTreeLifecycleOwner
import androidx.savedstate.SavedStateRegistry
import androidx.savedstate.SavedStateRegistryController
import androidx.savedstate.SavedStateRegistryOwner
import androidx.savedstate.setViewTreeSavedStateRegistryOwner
import androidx.tv.material3.Icon
import androidx.tv.material3.Text
import io.github.remdee13.pavlovtv.ui.theme.Palette
import io.github.remdee13.pavlovtv.ui.theme.PavlovTheme
import io.github.remdee13.pavlovtv.ui.theme.Type

/**
 * One small card in the top corner, over whatever app is on screen. Drawn by the accessibility
 * service (an accessibility overlay needs no other permission); it never takes focus or touches,
 * so the remote keeps driving the app below. Main thread only.
 */
class OverlayCard(
    private val service: AccessibilityService,
    /** The top right corner by default; the kitchen timer sits top left, out of the cards' way. */
    private val corner: Int = Gravity.TOP or Gravity.END,
) : LifecycleOwner, SavedStateRegistryOwner {
    private val lifecycleRegistry = LifecycleRegistry(this)
    private val savedState = SavedStateRegistryController.create(this)
    private var view: ComposeView? = null
    override val lifecycle: Lifecycle get() = lifecycleRegistry
    override val savedStateRegistry: SavedStateRegistry get() = savedState.savedStateRegistry

    init {
        savedState.performRestore(null)
        lifecycleRegistry.currentState = Lifecycle.State.CREATED
    }

    val showing: Boolean get() = view != null

    fun show(content: @Composable () -> Unit) {
        hide()
        val windows = service.getSystemService(WindowManager::class.java) ?: return
        val card = ComposeView(service).apply {
            setViewTreeLifecycleOwner(this@OverlayCard)
            setViewTreeSavedStateRegistryOwner(this@OverlayCard)
            setContent { PavlovTheme { content() } }
        }
        val density = service.resources.displayMetrics.density
        val params = WindowManager.LayoutParams(
            WindowManager.LayoutParams.WRAP_CONTENT,
            WindowManager.LayoutParams.WRAP_CONTENT,
            WindowManager.LayoutParams.TYPE_ACCESSIBILITY_OVERLAY,
            WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE or WindowManager.LayoutParams.FLAG_NOT_TOUCHABLE or
                WindowManager.LayoutParams.FLAG_LAYOUT_IN_SCREEN,
            PixelFormat.TRANSLUCENT,
        ).apply {
            gravity = corner
            x = (40 * density).toInt()
            y = (32 * density).toInt()
        }
        if (runCatching { windows.addView(card, params) }.isSuccess) {
            view = card
            lifecycleRegistry.currentState = Lifecycle.State.RESUMED
        }
    }

    fun hide() {
        val card = view ?: return
        view = null
        lifecycleRegistry.currentState = Lifecycle.State.CREATED
        runCatching { service.getSystemService(WindowManager::class.java)?.removeViewImmediate(card) }
    }

    fun destroy() {
        hide()
        lifecycleRegistry.currentState = Lifecycle.State.DESTROYED
    }
}

/** The look of every overlay card: solid (there is no wallpaper to blur over another app), an icon, two lines. */
@Composable
fun OverlayMessage(icon: ImageVector, title: String, text: String, accent: Color = Palette.Accent, hint: String? = null) {
    val shape = RoundedCornerShape(20.dp)
    Row(
        Modifier
            .widthIn(max = 460.dp)
            .background(Palette.SolidSheet.copy(alpha = 0.96f), shape)
            .border(1.dp, Palette.SolidStroke, shape)
            .padding(horizontal = 20.dp, vertical = 16.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Icon(icon, contentDescription = null, tint = accent, modifier = Modifier.size(30.dp))
        Spacer(Modifier.width(16.dp))
        Column {
            Text(title, style = Type.small.copy(fontWeight = FontWeight.SemiBold), color = accent, maxLines = 1)
            Text(text, style = Type.title, maxLines = 2, overflow = TextOverflow.Ellipsis)
            if (hint != null) Text(hint, style = Type.small, color = Palette.TextTertiary, maxLines = 2)
        }
    }
}

/** The kitchen timer while it runs: a small pill with the time left, ticking every second. */
@Composable
fun TimerPill(endsAt: Long) {
    val left by produceState(0L, endsAt) {
        while (true) {
            val ms = (endsAt - android.os.SystemClock.elapsedRealtime()).coerceAtLeast(0)
            value = (ms + 999) / 1000
            if (ms <= 0) break
            kotlinx.coroutines.delay(ms % 1000 + 5)
        }
    }
    val shape = RoundedCornerShape(50)
    Row(
        Modifier
            .background(Palette.SolidSheet.copy(alpha = 0.9f), shape)
            .border(1.dp, Palette.SolidStroke, shape)
            .padding(horizontal = 16.dp, vertical = 8.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Icon(Icons.Outlined.Timer, contentDescription = null, tint = Palette.Warm, modifier = Modifier.size(22.dp))
        Spacer(Modifier.width(10.dp))
        Text(KitchenTimer.clock(left), style = Type.title.copy(fontWeight = FontWeight.SemiBold))
    }
}
