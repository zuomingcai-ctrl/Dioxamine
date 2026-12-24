package io.github.rhythmcache.dioxamine.adb.builtin.misc

/**
 * Keeps the target screen awake even when the device is not charging.
 * Uses the system screen-off timeout, then restores the previous values on disable.
 */
internal data class MiscStayAwakeSnapshot(
    val screenOffTimeout: String,
    val stayOnWhilePluggedIn: String,
)

internal object MiscStayAwake {
    const val MAX_TIMEOUT_MS = "2147483647"
    const val DEFAULT_TIMEOUT_MS = "60000"
    const val READ =
        "settings get system screen_off_timeout; settings get global stay_on_while_plugged_in"
    const val ENABLE =
        "settings put system screen_off_timeout $MAX_TIMEOUT_MS; svc power stayon true; settings put global stay_on_while_plugged_in 7"

    fun parseTimeout(raw: String): String {
        val token = raw.trim().lineSequence().firstOrNull()?.trim().orEmpty()
        val value = token.toLongOrNull()
        return if (value != null && value > 0L) value.toString() else DEFAULT_TIMEOUT_MS
    }

    fun parseStayOn(raw: String): String {
        val token = raw.trim().lineSequence().firstOrNull()?.trim().orEmpty()
        return if (token.isEmpty() || token.equals("null", ignoreCase = true)) "0" else token.filter { it.isDigit() }.ifBlank { "0" }
    }

    fun snapshotFromRead(raw: String): MiscStayAwakeSnapshot {
        val lines = raw.lineSequence().map { it.trim() }.filter { it.isNotEmpty() }.toList()
        val timeout = parseTimeout(lines.getOrNull(0).orEmpty())
        val stayOn = parseStayOn(lines.getOrNull(1).orEmpty())
        return MiscStayAwakeSnapshot(
            screenOffTimeout = if (timeout == MAX_TIMEOUT_MS) DEFAULT_TIMEOUT_MS else timeout,
            stayOnWhilePluggedIn = stayOn,
        )
    }

    fun restoreCommand(snapshot: MiscStayAwakeSnapshot): String {
        val timeout = parseTimeout(snapshot.screenOffTimeout).let {
            if (it == MAX_TIMEOUT_MS) DEFAULT_TIMEOUT_MS else it
        }
        val stayOn = parseStayOn(snapshot.stayOnWhilePluggedIn)
        return "settings put system screen_off_timeout $timeout; svc power stayon false; settings put global stay_on_while_plugged_in $stayOn"
    }
}
