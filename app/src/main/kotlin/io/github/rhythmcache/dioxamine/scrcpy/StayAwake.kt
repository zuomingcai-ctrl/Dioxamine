package io.github.rhythmcache.dioxamine.scrcpy

/**
 * Session-scoped stay-awake helpers. Enable for the mirror session, then restore
 * the previous settings so the phone is not left permanently awake.
 * Uses the screen-off timeout so the target stays awake even when it is not charging.
 */
internal data class StayAwakeSnapshot(
    val screenOffTimeout: String,
    val stayOnWhilePluggedIn: String,
)

internal object StayAwakeCommands {
    const val MAX_TIMEOUT_MS = "2147483647"
    const val DEFAULT_TIMEOUT_MS = "60000"
    const val READ_STAY_ON =
        "settings get system screen_off_timeout; settings get global stay_on_while_plugged_in"
    const val ENABLE =
        "settings put system screen_off_timeout $MAX_TIMEOUT_MS; svc power stayon true; settings put global stay_on_while_plugged_in 7"

    fun parseTimeout(raw: String): String {
        val token = raw.trim().lineSequence().firstOrNull()?.trim().orEmpty()
        val value = token.toLongOrNull()
        return if (value != null && value > 0L) value.toString() else DEFAULT_TIMEOUT_MS
    }

    fun parseStayOnValue(raw: String): String {
        val trimmed = raw.trim().lineSequence().firstOrNull()?.trim().orEmpty()
        return if (trimmed.isEmpty() || trimmed.equals("null", ignoreCase = true)) {
            "0"
        } else {
            trimmed.filter { it.isDigit() }.ifBlank { "0" }
        }
    }

    fun snapshotFromRead(raw: String): StayAwakeSnapshot {
        val lines = raw.lineSequence().map { it.trim() }.filter { it.isNotEmpty() }.toList()
        return StayAwakeSnapshot(
            screenOffTimeout = parseTimeout(lines.getOrNull(0).orEmpty()),
            stayOnWhilePluggedIn = parseStayOnValue(lines.getOrNull(1).orEmpty()),
        )
    }

    fun restoreCommand(snapshot: StayAwakeSnapshot): String {
        val timeout = parseTimeout(snapshot.screenOffTimeout)
        val stayOn = parseStayOnValue(snapshot.stayOnWhilePluggedIn)
        val stayOnSwitch = if (stayOn == "0") "svc power stayon false" else "svc power stayon true"
        return "settings put system screen_off_timeout $timeout; $stayOnSwitch; settings put global stay_on_while_plugged_in $stayOn"
    }

    fun shouldApply(config: ScrcpyConfig): Boolean =
        config.stayAwake && config.videoEnabled && config.videoSource != "camera"
}
