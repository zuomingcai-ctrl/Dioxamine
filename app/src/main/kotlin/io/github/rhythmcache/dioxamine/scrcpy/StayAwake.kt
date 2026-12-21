package io.github.rhythmcache.dioxamine.scrcpy

/**
 * Session-scoped stay-awake helpers. Enable for the mirror session, then restore
 * the previous global setting so the phone is not left permanently awake.
 */
internal data class StayAwakeSnapshot(
    val stayOnWhilePluggedIn: String
)

internal object StayAwakeCommands {
    const val READ_STAY_ON = "settings get global stay_on_while_plugged_in"
    const val ENABLE =
        "svc power stayon true; settings put global stay_on_while_plugged_in 7"

    fun parseStayOnValue(raw: String): String {
        val trimmed = raw.trim().lineSequence().firstOrNull()?.trim().orEmpty()
        return if (trimmed.isEmpty() || trimmed.equals("null", ignoreCase = true)) "0" else trimmed
    }

    fun snapshotFromRead(raw: String): StayAwakeSnapshot =
        StayAwakeSnapshot(parseStayOnValue(raw))

    fun restoreCommand(snapshot: StayAwakeSnapshot): String {
        val value = parseStayOnValue(snapshot.stayOnWhilePluggedIn)
        return "svc power stayon false; settings put global stay_on_while_plugged_in $value"
    }

    fun shouldApply(config: ScrcpyConfig): Boolean =
        config.stayAwake && config.videoEnabled && config.videoSource != "camera"
}
