package io.github.remdee13.pavlovtv.ui.lock

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.outlined.Backspace
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.input.key.KeyEventType
import androidx.compose.ui.input.key.key
import androidx.compose.ui.input.key.onPreviewKeyEvent
import androidx.compose.ui.input.key.type
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import androidx.tv.material3.Icon
import androidx.tv.material3.Text
import io.github.remdee13.pavlovtv.R
import io.github.remdee13.pavlovtv.data.ParentalLock
import io.github.remdee13.pavlovtv.data.PinGate
import io.github.remdee13.pavlovtv.graph
import io.github.remdee13.pavlovtv.ui.components.GlassCard
import io.github.remdee13.pavlovtv.ui.components.GlassDialog
import io.github.remdee13.pavlovtv.ui.theme.Palette
import io.github.remdee13.pavlovtv.ui.theme.Type
import kotlinx.coroutines.delay

/**
 * Asks for the parental PIN; [onSuccess] runs once it is right. [unlocks]: for the settings, which
 * then stay open for a few minutes; a locked app asks every time.
 */
@Composable
fun PinDialog(stored: String?, subtitle: String?, onSuccess: () -> Unit, onDismiss: () -> Unit, unlocks: Boolean = false) {
    val context = LocalContext.current
    val gate = context.graph.pinGate
    var message by remember { mutableStateOf<String?>(null) }
    var wait by remember { mutableIntStateOf(gate.waitSeconds()) }
    LaunchedEffect(wait) {
        if (wait > 0) {
            message = context.getString(R.string.pin_wait, wait)
            delay(1000)
            wait = gate.waitSeconds()
            if (wait == 0) message = null
        }
    }
    PinPad(
        title = stringResource(R.string.pin_enter),
        subtitle = subtitle,
        message = message,
        enabled = wait == 0,
        onDismiss = onDismiss,
    ) { pin ->
        when (val result = gate.attempt(pin, stored)) {
            PinGate.Result.Ok -> {
                if (unlocks) gate.unlock()
                onSuccess()
                true
            }
            PinGate.Result.Wrong -> {
                message = context.getString(R.string.pin_wrong)
                false
            }
            is PinGate.Result.Wait -> {
                wait = result.seconds
                false
            }
        }
    }
}

/** A new PIN, typed twice. */
@Composable
fun NewPinDialog(onDone: (String) -> Unit, onDismiss: () -> Unit) {
    val context = LocalContext.current
    var first by remember { mutableStateOf<String?>(null) }
    var message by remember { mutableStateOf<String?>(null) }
    PinPad(
        title = stringResource(if (first == null) R.string.pin_new else R.string.pin_repeat),
        subtitle = stringResource(R.string.pin_new_hint),
        message = message,
        enabled = true,
        onDismiss = onDismiss,
    ) { pin ->
        val chosen = first
        when {
            chosen == null -> {
                first = pin
                message = null
                false
            }
            chosen == pin -> {
                onDone(pin)
                true
            }
            else -> {
                first = null
                message = context.getString(R.string.pin_mismatch)
                false
            }
        }
    }
}

/**
 * Four dots and a keypad; the digit keys of the remote work too. [submit] gets the four digits
 * and answers whether the dialog is done (false clears the dots for another try).
 */
@Composable
private fun PinPad(title: String, subtitle: String?, message: String?, enabled: Boolean, onDismiss: () -> Unit, submit: (String) -> Boolean) {
    var pin by remember { mutableStateOf("") }
    val first = remember { FocusRequester() }
    fun type(digit: Char) {
        if (!enabled || pin.length >= ParentalLock.LENGTH) return
        pin += digit
        if (pin.length == ParentalLock.LENGTH) {
            val entered = pin
            pin = ""
            submit(entered)
        }
    }
    fun erase() {
        pin = pin.dropLast(1)
    }
    GlassDialog(
        onDismiss = onDismiss,
        modifier = Modifier.width(380.dp).onPreviewKeyEvent { event ->
            if (event.type != KeyEventType.KeyDown) return@onPreviewKeyEvent false
            val digit = DigitKeys[event.key]
            when {
                digit != null -> { type(digit); true }
                event.key == Key.Backspace || event.key == Key.Delete -> { erase(); true }
                else -> false
            }
        },
        initialFocus = first,
    ) {
        Text(title, style = Type.title)
        if (subtitle != null) Text(subtitle, style = Type.small, color = Palette.TextTertiary)
        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(14.dp, Alignment.CenterHorizontally)) {
            repeat(ParentalLock.LENGTH) { i ->
                val filled = i < pin.length
                Box(
                    Modifier.size(16.dp)
                        .background(if (filled) Color.White else Color.Transparent, CircleShape)
                        .border(1.5.dp, Color.White.copy(alpha = 0.6f), CircleShape),
                )
            }
        }
        Text(message ?: " ", style = Type.small, color = Palette.Danger, modifier = Modifier.fillMaxWidth())
        Column(Modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(10.dp), horizontalAlignment = Alignment.CenterHorizontally) {
            listOf("123", "456", "789").forEach { row ->
                Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                    row.forEach { d -> PadKey(d.toString(), { type(d) }, if (d == '1') first else null) }
                }
            }
            Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                PadKey(null, ::erase, icon = true)
                PadKey("0", { type('0') })
                PadKey(null, onDismiss, icon = false)
            }
        }
    }
}

@Composable
private fun PadKey(text: String?, onClick: () -> Unit, focusRequester: FocusRequester? = null, icon: Boolean? = null) {
    GlassCard(onClick = onClick, modifier = Modifier.size(64.dp), shape = CircleShape, focusedScale = 1.1f, focusRequester = focusRequester) {
        Box(Modifier.size(64.dp), contentAlignment = Alignment.Center) {
            when {
                text != null -> Text(text, style = Type.title)
                icon == true -> Icon(Icons.AutoMirrored.Outlined.Backspace, contentDescription = stringResource(R.string.pin_erase), modifier = Modifier.size(24.dp))
                else -> Text(stringResource(R.string.action_cancel), style = Type.tiny, maxLines = 1)
            }
        }
    }
}

private val DigitKeys = mapOf(
    Key.Zero to '0', Key.One to '1', Key.Two to '2', Key.Three to '3', Key.Four to '4',
    Key.Five to '5', Key.Six to '6', Key.Seven to '7', Key.Eight to '8', Key.Nine to '9',
    Key.NumPad0 to '0', Key.NumPad1 to '1', Key.NumPad2 to '2', Key.NumPad3 to '3', Key.NumPad4 to '4',
    Key.NumPad5 to '5', Key.NumPad6 to '6', Key.NumPad7 to '7', Key.NumPad8 to '8', Key.NumPad9 to '9',
)
