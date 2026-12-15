package io.github.rhythmcache.dioxamine.scrcpy

// Android InputType packs the class and variation into the lower 12 bits.
// Ignore flags such as NO_SUGGESTIONS, and never inspect editor text.
internal fun isPasswordEditor(inputType: Int): Boolean = when (inputType and 0xfff) {
    0x081, // TYPE_CLASS_TEXT | TYPE_TEXT_VARIATION_PASSWORD
    0x091, // TYPE_TEXT_VARIATION_VISIBLE_PASSWORD
    0x0e1, // TYPE_TEXT_VARIATION_WEB_PASSWORD
    0x012 -> true // TYPE_CLASS_NUMBER | TYPE_NUMBER_VARIATION_PASSWORD
    else -> false
}

// Some Huawei devices report the secure keyboard via a separate service and
// expose no editor type at all. Missing metadata is not a positive match.
internal data class EditorStatus(val secureVisible: Boolean? = null, val inputType: Int? = null) {
    companion object {
        fun parse(output: String): EditorStatus {
            val lines = output.trim().lines()
            val secure = when (lines.first()) {
                "shown" -> true
                "hidden" -> false
                else -> null
            }
            val type = lines.getOrNull(if (secure == null) 0 else 1)?.toIntOrNull(16)
            return EditorStatus(secure, type)
        }
    }
}

// Trigger once per focus transition. A user dismissal must survive the next poll.
// A secure keyboard must not open the local keyboard until it is dismissed.
internal class PasswordKeyboard {
    private var wasPassword = false
    private var awaitingRemoteHide = false

    // An explicit switch overrides a previous local dismissal for this field.
    fun onRemoteHideSent(manual: Boolean): Boolean {
        awaitingRemoteHide = !manual
        return !manual
    }

    fun update(status: EditorStatus, manual: Boolean, automatic: Boolean): Boolean {
        if (manual || !automatic) awaitingRemoteHide = false
        if (status.secureVisible == true) {
            // Do not open on the first prompt. A keyboard already opened for this
            // field must stay up when the secure prompt returns.
            val show = !manual && (awaitingRemoteHide || automatic)
            if (show) wasPassword = true
            return show
        }
        if (awaitingRemoteHide && status.secureVisible == false) {
            awaitingRemoteHide = false
            // The first poll during the IME transition can have a null editor.
            if (status.inputType == 0) return true
        }
        // Hiding the remote IME does not mean the field lost focus. Keep the
        // local keyboard available if the device cannot report the editor.
        val type = status.inputType ?: return automatic && !manual
        val password = isPasswordEditor(type)
        val show = password && !manual && (!wasPassword || automatic)
        wasPassword = password
        return show
    }
}

// Back before a hardware keyboard exists lets this phone hide the secure
// keyboard for one frame and then show it again. Back is only safe once the
// keyboard is already registered, and only while that keyboard is still up.
internal fun shouldSendSecureBack(keyboardReady: Boolean, secureVisible: Boolean?): Boolean =
    keyboardReady && secureVisible == true

// Send Back at most once while a secure keyboard is covering the mirror.
// An unconfirmed read may retry, but must not send Back. If the keyboard
// stays up, the manual button is the fallback.
internal class SecureKeyboardDismiss {
    enum class Action { NONE, HIDE, FALLBACK }

    private var requested = false
    private var declines = 0
    private var coveredAfterRequest = 0

    fun observe(covered: Boolean): Action {
        if (!covered) return Action.NONE
        if (!requested) {
            requested = true
            coveredAfterRequest = 0
            return Action.HIDE
        }
        coveredAfterRequest++
        return if (coveredAfterRequest >= FALLBACK_AFTER) Action.FALLBACK else Action.NONE
    }

    // True when automatic attempts are exhausted and the button should appear.
    fun declined(): Boolean {
        declines++
        if (declines < MAX_DECLINES) {
            requested = false
            coveredAfterRequest = 0
            return false
        }
        coveredAfterRequest = FALLBACK_AFTER
        return true
    }

    private companion object {
        const val FALLBACK_AFTER = 3
        const val MAX_DECLINES = 2
    }
}
