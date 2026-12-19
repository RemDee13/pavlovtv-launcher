package io.github.remdee13.pavlovtv.buttons

import android.accessibilityservice.AccessibilityService
import android.content.Intent
import android.view.KeyEvent
import android.view.accessibility.AccessibilityEvent
import io.github.remdee13.pavlovtv.MainActivity
import io.github.remdee13.pavlovtv.graph

/**
 * Lets the remote buttons the user tied to PavlovTV screens work over any app. Android hands it
 * every key press before the app in front sees it; it keeps only the assigned ones and passes
 * everything else on untouched. It reads no screen content and sends nothing anywhere.
 * Runs on the app's main thread, like [MainActivity], so it can use [ButtonHub] directly.
 */
class ButtonService : AccessibilityService() {
    override fun onKeyEvent(event: KeyEvent): Boolean {
        val graph = applicationContext.graph
        val hub = graph.buttons
        // Settings is waiting for a key to assign: take it here, before the TV's own shortcuts can.
        hub.captureKey(event)?.let { return it }
        val action = RemoteButtons.find(graph.settings.current.buttons, event) ?: return false
        if (event.action == KeyEvent.ACTION_DOWN && event.repeatCount == 0) {
            when {
                // PavlovTV is in front: no need to start it again (that would pause and refresh it).
                hub.resumed -> hub.perform(action)
                // The TV's own input list, over whatever is playing: cancelling it goes back there.
                action == RemoteAction.INPUTS -> graph.inputs.openPicker(this)
                else -> {
                    hub.perform(action)
                    // A plain start: what to open went through the hub, not through the intent.
                    runCatching { startActivity(Intent(this, MainActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)) }
                }
            }
        }
        // The release, the repeats: all ours, so the app below never gets half a key press.
        return true
    }

    override fun onAccessibilityEvent(event: AccessibilityEvent?) = Unit

    override fun onInterrupt() = Unit
}
