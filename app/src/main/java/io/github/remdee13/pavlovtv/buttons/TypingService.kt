package io.github.remdee13.pavlovtv.buttons

import android.accessibilityservice.AccessibilityService
import android.os.Build
import android.os.Bundle
import android.view.accessibility.AccessibilityEvent
import android.view.accessibility.AccessibilityNodeInfo

/**
 * "Type from the phone": puts the text typed on the phone page into the text field that has focus
 * on the TV, in any app that uses ordinary text fields. Apart from the remote buttons service on
 * purpose: this one can see the screen's text fields, which the other one never does, so it is
 * turned on separately and only by those who want it.
 *
 * It looks only when the phone sends text, and only at the one focused field. Main thread only.
 */
class TypingService : AccessibilityService() {
    enum class Result { TYPED, NO_FIELD }

    override fun onServiceConnected() {
        super.onServiceConnected()
        current = this
    }

    override fun onDestroy() {
        if (current === this) current = null
        super.onDestroy()
    }

    /** Replaces the focused field's text with [text]: the phone's field and the TV's stay the same. */
    fun type(text: String): Result {
        val field = focusedField() ?: return Result.NO_FIELD
        val args = Bundle().apply { putCharSequence(AccessibilityNodeInfo.ACTION_ARGUMENT_SET_TEXT_CHARSEQUENCE, text) }
        return if (field.performAction(AccessibilityNodeInfo.ACTION_SET_TEXT, args)) Result.TYPED else Result.NO_FIELD
    }

    /** The keyboard's Enter / Search key on the focused field (Android 11 and later). */
    fun enter(): Boolean {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.R) return false
        val field = focusedField() ?: return false
        return field.performAction(AccessibilityNodeInfo.AccessibilityAction.ACTION_IME_ENTER.id)
    }

    private fun focusedField(): AccessibilityNodeInfo? =
        runCatching { rootInActiveWindow?.findFocus(AccessibilityNodeInfo.FOCUS_INPUT) }.getOrNull()?.takeIf { it.isEditable }

    override fun onAccessibilityEvent(event: AccessibilityEvent?) = Unit

    override fun onInterrupt() = Unit

    companion object {
        /** The running service, when the user has turned it on. */
        var current: TypingService? = null
            private set
    }
}
