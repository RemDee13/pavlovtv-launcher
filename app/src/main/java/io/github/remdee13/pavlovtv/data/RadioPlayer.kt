package io.github.remdee13.pavlovtv.data

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.media.AudioAttributes
import android.media.AudioFocusRequest
import android.media.AudioManager
import android.media.MediaPlayer
import android.os.Handler
import android.os.Looper
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow

sealed interface RadioState {
    data object Idle : RadioState
    data class Loading(val station: RadioStation) : RadioState
    data class Playing(val station: RadioStation) : RadioState
    data class Failed(val station: RadioStation) : RadioState
}

val RadioState.station: RadioStation?
    get() = when (this) {
        RadioState.Idle -> null
        is RadioState.Loading -> station
        is RadioState.Playing -> station
        is RadioState.Failed -> station
    }

/**
 * Plays one station through Android's own player: no extra library in the app, and it handles
 * the MP3 and AAC streams most stations send. Keeps playing on the home screen and the screensaver;
 * stops when another app takes the sound (a video starts) or the TV is switched off.
 * Main thread only.
 */
class RadioPlayer(private val context: Context) {
    private val _state = MutableStateFlow<RadioState>(RadioState.Idle)
    val state: StateFlow<RadioState> = _state
    private var player: MediaPlayer? = null
    private val audio = context.getSystemService(AudioManager::class.java)
    private val main = Handler(Looper.getMainLooper())
    private var focus: AudioFocusRequest? = null
    private var screenWatch = false

    private val timeout = Runnable {
        val now = _state.value
        if (now is RadioState.Loading) fail(now.station)
    }

    private val screenOff = object : BroadcastReceiver() {
        override fun onReceive(context: Context, intent: Intent) = stop()
    }

    fun play(station: RadioStation) {
        if (!RadioRepository.playable(station.url)) return
        release()
        _state.value = RadioState.Loading(station)
        if (!takeFocus()) {
            fail(station)
            return
        }
        watchScreen(true)
        val mp = MediaPlayer()
        player = mp
        runCatching {
            mp.setAudioAttributes(ATTRIBUTES)
            mp.setDataSource(station.url)
            mp.setOnPreparedListener {
                if (player !== it) return@setOnPreparedListener
                main.removeCallbacks(timeout)
                it.start()
                _state.value = RadioState.Playing(station)
            }
            mp.setOnErrorListener { it, _, _ ->
                if (player === it) fail(station)
                true
            }
            // A live stream should never end: if it does, the station dropped the connection.
            mp.setOnCompletionListener { if (player === it) fail(station) }
            mp.prepareAsync()
            main.postDelayed(timeout, LOAD_TIMEOUT_MS)
        }.onFailure { fail(station) }
    }

    fun stop() {
        release()
        _state.value = RadioState.Idle
    }

    private fun fail(station: RadioStation) {
        release()
        _state.value = RadioState.Failed(station)
    }

    private fun release() {
        main.removeCallbacks(timeout)
        player?.let { mp ->
            player = null
            runCatching { mp.reset() }
            runCatching { mp.release() }
        }
        focus?.let { request -> runCatching { audio?.abandonAudioFocusRequest(request) } }
        focus = null
        watchScreen(false)
    }

    private fun takeFocus(): Boolean {
        val audio = audio ?: return true
        val request = AudioFocusRequest.Builder(AudioManager.AUDIOFOCUS_GAIN)
            .setAudioAttributes(ATTRIBUTES)
            .setOnAudioFocusChangeListener({ change ->
                // Another app started playing: the radio gives way instead of talking over it.
                if (change == AudioManager.AUDIOFOCUS_LOSS || change == AudioManager.AUDIOFOCUS_LOSS_TRANSIENT) stop()
            }, main)
            .build()
        focus = request
        return runCatching { audio.requestAudioFocus(request) }.getOrDefault(AudioManager.AUDIOFOCUS_REQUEST_FAILED) == AudioManager.AUDIOFOCUS_REQUEST_GRANTED
    }

    private fun watchScreen(on: Boolean) {
        if (on == screenWatch) return
        screenWatch = on
        if (on) {
            runCatching { context.registerReceiver(screenOff, IntentFilter(Intent.ACTION_SCREEN_OFF)) }
        } else {
            runCatching { context.unregisterReceiver(screenOff) }
        }
    }

    private companion object {
        val ATTRIBUTES: AudioAttributes = AudioAttributes.Builder()
            .setUsage(AudioAttributes.USAGE_MEDIA)
            .setContentType(AudioAttributes.CONTENT_TYPE_MUSIC)
            .build()
        const val LOAD_TIMEOUT_MS = 20_000L
    }
}
