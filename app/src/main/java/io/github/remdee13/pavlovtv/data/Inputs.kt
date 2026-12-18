package io.github.remdee13.pavlovtv.data

import android.app.Activity
import android.content.Context
import android.content.Intent
import android.content.pm.ApplicationInfo
import android.media.tv.TvContract
import android.media.tv.TvInputInfo
import android.media.tv.TvInputManager
import android.os.Handler
import android.os.Looper
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.launch

enum class InputKind { TUNER, HDMI, COMPOSITE, SVIDEO, COMPONENT, SCART, VGA, DVI, DISPLAY_PORT }

/** A picture source of the TV itself: the tuner, an HDMI port, AV and so on. */
data class TvSource(
    val id: String,
    val label: String,
    val kind: InputKind,
    /** What HDMI-CEC says is plugged into this port, e.g. "PlayStation 5". */
    val device: String?,
    /** False when the TV reports nothing plugged in. Many TVs never say, so this is only a hint. */
    val connected: Boolean,
)

/**
 * Lists the TV's own inputs and switches to them through the TV app, the way the stock
 * home screen does. TV boxes have no inputs, so there the list is empty and the row hides.
 */
class InputsRepository(private val context: Context, private val scope: CoroutineScope) {
    private val manager = context.getSystemService(Context.TV_INPUT_SERVICE) as? TvInputManager
    private val _sources = MutableStateFlow<List<TvSource>>(emptyList())
    val sources: StateFlow<List<TvSource>> = _sources
    private var pending: Job? = null

    init {
        runCatching {
            manager?.registerCallback(
                object : TvInputManager.TvInputCallback() {
                    override fun onInputStateChanged(inputId: String, state: Int) = refresh()
                    override fun onInputAdded(inputId: String) = refresh()
                    override fun onInputRemoved(inputId: String) = refresh()
                    override fun onInputUpdated(inputId: String) = refresh()
                    override fun onTvInputInfoUpdated(inputInfo: TvInputInfo) = refresh()
                },
                Handler(Looper.getMainLooper()),
            )
        }
        refresh()
    }

    fun refresh() {
        val manager = manager ?: return
        pending?.cancel()
        pending = scope.launch(Dispatchers.IO) {
            delay(200) // state changes come in bursts when a cable is plugged in
            runCatching { load(manager) }.onSuccess { _sources.value = it }
        }
    }

    private fun load(manager: TvInputManager): List<TvSource> {
        val all = manager.tvInputList
        val sources = all.mapNotNull { info ->
            // HDMI-CEC devices show up as children of their port; the port itself is the button.
            if (info.parentId != null) return@mapNotNull null
            val kind = kindOf(info.type) ?: return@mapNotNull null
            // Live-channel apps also register tuner inputs; only the TV's own ones are inputs.
            if (kind == InputKind.TUNER && !info.isSystemInput()) return@mapNotNull null
            if (runCatching { info.isHidden(context) }.getOrDefault(false)) return@mapNotNull null
            val label = runCatching { info.loadCustomLabel(context) }.getOrNull()?.toString()?.trim()?.takeIf { it.isNotEmpty() }
                ?: runCatching { info.loadLabel(context) }.getOrNull()?.toString()?.trim()?.takeIf { it.isNotEmpty() }
                ?: ""
            val device = all.firstOrNull { it.parentId == info.id }
                ?.let { child -> runCatching { child.loadLabel(context).toString().trim() }.getOrNull() }
                ?.takeIf { it.isNotEmpty() && !it.equals(label, ignoreCase = true) }
            val state = runCatching { manager.getInputState(info.id) }.getOrDefault(TvInputManager.INPUT_STATE_CONNECTED)
            TvSource(info.id, label, kind, device, connected = state != TvInputManager.INPUT_STATE_DISCONNECTED)
        }
        return sources
            .sortedWith(compareBy<TvSource> { it.kind.ordinal }.thenBy { it.id })
            // Analog and digital tuners are often two inputs with one name: one TV button is enough.
            .distinctBy { if (it.kind == InputKind.TUNER) "tuner|${it.label}" else it.id }
    }

    private fun TvInputInfo.isSystemInput(): Boolean =
        ((serviceInfo?.applicationInfo?.flags ?: 0) and ApplicationInfo.FLAG_SYSTEM) != 0

    /** Opens [source] in the TV app; falls back to the TV's own input picker. */
    fun open(activity: Activity, source: TvSource): Boolean {
        // The MIME type matters: without it some TVs hand the link to a browser instead of the TV app.
        val intent = if (source.kind == InputKind.TUNER) {
            Intent(Intent.ACTION_VIEW).setDataAndType(TvContract.buildChannelsUriForInput(source.id), TvContract.Channels.CONTENT_TYPE)
        } else {
            Intent(Intent.ACTION_VIEW).setDataAndType(TvContract.buildChannelUriForPassthroughInput(source.id), TvContract.Channels.CONTENT_ITEM_TYPE)
        }
        return start(activity, intent) || openPicker(activity)
    }

    /** The TV's own list of inputs, if it has one. */
    /** The TV's own input list. From the accessibility service too, hence any context. */
    fun openPicker(context: Context): Boolean =
        runCatching { context.startActivity(Intent(ACTION_VIEW_INPUTS).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)) }.isSuccess

    fun hasPicker(): Boolean = runCatching {
        context.packageManager.resolveActivity(Intent(ACTION_VIEW_INPUTS), 0) != null
    }.getOrDefault(false)

    private fun start(activity: Activity, intent: Intent): Boolean =
        runCatching { activity.startActivity(intent.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)) }.isSuccess

    private companion object {
        const val ACTION_VIEW_INPUTS = "com.android.tv.action.VIEW_INPUTS"

        fun kindOf(type: Int): InputKind? = when (type) {
            TvInputInfo.TYPE_TUNER -> InputKind.TUNER
            TvInputInfo.TYPE_HDMI -> InputKind.HDMI
            TvInputInfo.TYPE_COMPOSITE -> InputKind.COMPOSITE
            TvInputInfo.TYPE_SVIDEO -> InputKind.SVIDEO
            TvInputInfo.TYPE_COMPONENT -> InputKind.COMPONENT
            TvInputInfo.TYPE_SCART -> InputKind.SCART
            TvInputInfo.TYPE_VGA -> InputKind.VGA
            TvInputInfo.TYPE_DVI -> InputKind.DVI
            TvInputInfo.TYPE_DISPLAY_PORT -> InputKind.DISPLAY_PORT
            else -> null
        }
    }
}
