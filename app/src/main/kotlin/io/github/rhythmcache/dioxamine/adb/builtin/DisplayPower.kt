package io.github.rhythmcache.dioxamine.adb.builtin

import android.content.Context
import io.github.rhythmcache.adb.AdbClient
import io.github.rhythmcache.dioxamine.core.Constants
import io.github.rhythmcache.dioxamine.core.ShellExecResult
import io.github.rhythmcache.dioxamine.core.executeShellResult

/**
 * Turns the target display panel on or off without putting the device to sleep.
 * Uses DioxAgent so the panel can stay dark while apps and ADB keep running.
 */
suspend fun setTargetDisplayPower(
    context: Context,
    client: AdbClient,
    on: Boolean,
    supportsShellV2: Boolean,
): ShellExecResult {
    return try {
        context.assets.open("diox-agent.jar").use { input ->
            client.sync.push(input, "${Constants.DEVICE_TMP_DIR}/diox-agent.jar")
        }
        val mode = if (on) "on" else "off"
        val command =
            "CLASSPATH=${Constants.DEVICE_TMP_DIR}/diox-agent.jar app_process / DioxAgent --display-power $mode"
        val result = client.executeShellResult(command, supportsShellV2)
        val ok = result.isSuccess && result.output.lineSequence().any { it.trim() == "OK" }
        if (ok) {
            result.copy(isSuccess = true, output = "OK")
        } else {
            result.copy(
                isSuccess = false,
                output = result.output.ifBlank { "Failed to change display power" },
                exitCode = if (result.exitCode == 0) 1 else result.exitCode,
            )
        }
    } catch (e: Exception) {
        ShellExecResult(
            output = e.message ?: "Failed to change display power",
            isSuccess = false,
            exitCode = 1,
        )
    }
}
