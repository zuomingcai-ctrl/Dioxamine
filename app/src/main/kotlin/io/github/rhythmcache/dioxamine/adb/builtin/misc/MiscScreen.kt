package io.github.rhythmcache.dioxamine.adb.builtin.misc

import android.content.Context
import android.widget.Toast
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.expandVertically
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.shrinkVertically
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.automirrored.filled.OpenInNew
import androidx.compose.material.icons.filled.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import io.github.rhythmcache.dioxamine.R
import io.github.rhythmcache.dioxamine.adb.AdbViewModel
import io.github.rhythmcache.dioxamine.adb.builtin.AdbActionTile
import io.github.rhythmcache.dioxamine.adb.builtin.setTargetDisplayPower
import io.github.rhythmcache.dioxamine.core.DeviceTransport
import io.github.rhythmcache.dioxamine.core.executeShell
import io.github.rhythmcache.dioxamine.core.executeShellResult
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

data class TileOutput(
    val text: String,
    val isError: Boolean = false
)

enum class MiscDialogType {
    NONE,
    ORIENTATION,
    DENSITY,
    RESOLUTION,
    STAY_AWAKE,
    DEMO_MODE,
    ANIMATION_SCALE,
    BATTERY,
    OPEN_URL
}

private fun escapeShellArg(arg: String): String {
    return "'" + arg.replace("'", "'\\''") + "'"
}

/**
 * Runs a `cmd` service as the foreground Android user, then the plain command.
 * On a single-user phone the shell is already user 0, so both paths are the same user.
 * A second user, work profile, or app clone makes the shell user differ from the person
 * actually using the phone. Bluetooth rejects that mismatch; the other radios usually do not.
 */
internal fun cmdAsCurrentUser(serviceArgs: String, fallback: String): String {
    val user = "${'$'}(am get-current-user 2>/dev/null | tr -cd 0-9)"
    val userVar = "${'$'}user"
    return "user=$user; " +
        "if [ -n \"$userVar\" ]; then cmd -u \"$userVar\" $serviceArgs && exit 0; fi; " +
        fallback
}

private val CMD_WIFI_ENABLE = cmdAsCurrentUser(
    "wifi set-wifi-enabled enabled",
    "svc wifi enable || cmd wifi set-wifi-enabled enabled",
)
private val CMD_WIFI_DISABLE = cmdAsCurrentUser(
    "wifi set-wifi-enabled disabled",
    "svc wifi disable || cmd wifi set-wifi-enabled disabled",
)
private val CMD_DATA_ENABLE = cmdAsCurrentUser(
    "phone data enable",
    "svc data enable || cmd phone data enable",
)
private val CMD_DATA_DISABLE = cmdAsCurrentUser(
    "phone data disable",
    "svc data disable || cmd phone data disable",
)
internal fun bluetoothShell(action: String): String = cmdAsCurrentUser(
    "bluetooth_manager $action",
    "cmd bluetooth_manager $action && exit 0; svc bluetooth $action",
)
private val CMD_AIRPLANE_ENABLE = cmdAsCurrentUser(
    "connectivity airplane-mode enable",
    "cmd connectivity airplane-mode enable || (settings put global airplane_mode_on 1 && am broadcast -a android.intent.action.AIRPLANE_MODE --ez state true)",
)
private val CMD_AIRPLANE_DISABLE = cmdAsCurrentUser(
    "connectivity airplane-mode disable",
    "cmd connectivity airplane-mode disable || (settings put global airplane_mode_on 0 && am broadcast -a android.intent.action.AIRPLANE_MODE --ez state false)",
)

/**
 * Interprets `settings get global` for the radios this screen toggles.
 * Wi-Fi uses the historical 0/1/2/3 store: 1 and 2 are on, 3 is off because airplane mode forced it off.
 * An unset mobile-data value follows the platform default and stays on.
 */
internal fun isRadioEnabled(settingsKey: String, raw: String): Boolean {
    val token = raw.lineSequence().map { it.trim() }.lastOrNull { it.isNotEmpty() }.orEmpty()
    return when (settingsKey) {
        "wifi_on" -> when (token) {
            "1", "2" -> true
            "0", "3" -> false
            else -> true
        }
        "bluetooth_on" -> token == "1" || token == "2"
        "airplane_mode_on" -> token == "1"
        "mobile_data" -> token != "0"
        else -> token == "1"
    }
}

/** Live adapter state from `dumpsys bluetooth_manager`. Null when the dump has neither flag. */
internal fun isBluetoothAdapterOn(raw: String): Boolean? {
    val enabled = Regex("""(?i)\benabled:\s*(true|false)\b""").find(raw)
    if (enabled != null) {
        return enabled.groupValues[1].equals("true", ignoreCase = true)
    }
    val state = Regex("""(?i)\bstate:\s*([A-Za-z0-9_]+)""").find(raw)?.groupValues?.get(1)
        ?: return null
    return when (state.uppercase()) {
        "ON", "TURNING_ON", "BLE_ON", "12", "11", "15" -> true
        "OFF", "TURNING_OFF", "10", "13" -> false
        else -> null
    }
}

@Composable
fun MiscTile(
    isConnected: Boolean,
    onClick: () -> Unit
) {
    AdbActionTile(
        title = stringResource(R.string.adb_misc_tile_title),
        description = stringResource(R.string.adb_misc_tile_desc),
        icon = Icons.Filled.MiscellaneousServices,
        enabled = isConnected,
        onClick = onClick
    )
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun MiscScreen(
    vm: AdbViewModel,
    onBack: () -> Unit
) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val client = vm.activeClient()
    val activeConn = vm.devices[vm.activeDeviceId]
    val supportsShellV2 = activeConn?.supportsShellV2 ?: true

    // Outputs for each tile (keyed by action identifier)
    val outputs = remember { mutableStateMapOf<String, TileOutput>() }
    val runningActions = remember { mutableStateMapOf<String, Boolean>() }

    // Active Dialog state
    var activeDialog by remember { mutableStateOf(MiscDialogType.NONE) }
    var pendingClearPackage by remember { mutableStateOf<String?>(null) }

    // Dialog input states
    var inputDensity by remember { mutableStateOf("") }
    var currentDensityInfo by remember { mutableStateOf("") }
    var inputResWidth by remember { mutableStateOf("") }
    var inputResHeight by remember { mutableStateOf("") }
    var currentResInfo by remember { mutableStateOf("") }
    var inputUrl by remember { mutableStateOf("") }

    fun executeAction(
        id: String,
        command: String,
        customOutputSuccess: ((String) -> String)? = null
    ) {
        val targetClient = client
        if (targetClient == null) {
            Toast.makeText(context, context.getString(R.string.adb_misc_not_connected), Toast.LENGTH_SHORT).show()
            return
        }
        runningActions[id] = true
        scope.launch(Dispatchers.IO) {
            runCatching {
                val result = targetClient.executeShellResult(command, supportsShellV2)
                val isError = !result.isSuccess
                val displayText = if (!isError && customOutputSuccess != null) {
                    customOutputSuccess(result.output)
                } else {
                    result.output.ifBlank { context.getString(R.string.adb_misc_executed_success) }
                }
                withContext(Dispatchers.Main) {
                    outputs[id] = TileOutput(displayText, isError)
                    runningActions[id] = false
                }
            }.onFailure { e ->
                withContext(Dispatchers.Main) {
                    outputs[id] = TileOutput("Error: ${e.message}", isError = true)
                    runningActions[id] = false
                }
            }
        }
    }

    fun applyStayAwake(enable: Boolean) {
        val targetClient = client
        if (targetClient == null) {
            Toast.makeText(context, context.getString(R.string.adb_misc_not_connected), Toast.LENGTH_SHORT).show()
            return
        }
        val deviceId = vm.activeDeviceId ?: "default"
        val prefs = context.getSharedPreferences("settings", Context.MODE_PRIVATE)
        val timeoutKey = "misc_stay_awake_timeout_$deviceId"
        val pluggedKey = "misc_stay_awake_plugged_$deviceId"
        val activeKey = "misc_stay_awake_active_$deviceId"
        runningActions["stay_awake"] = true
        scope.launch(Dispatchers.IO) {
            runCatching {
                val result = if (enable) {
                    if (!prefs.getBoolean(activeKey, false)) {
                        val raw = targetClient.executeShell(MiscStayAwake.READ, supportsShellV2)
                        val snapshot = MiscStayAwake.snapshotFromRead(raw)
                        prefs.edit()
                            .putString(timeoutKey, snapshot.screenOffTimeout)
                            .putString(pluggedKey, snapshot.stayOnWhilePluggedIn)
                            .putBoolean(activeKey, true)
                            .apply()
                    }
                    targetClient.executeShellResult(MiscStayAwake.ENABLE, supportsShellV2)
                } else {
                    val snapshot = MiscStayAwakeSnapshot(
                        screenOffTimeout = prefs.getString(timeoutKey, MiscStayAwake.DEFAULT_TIMEOUT_MS)
                            ?: MiscStayAwake.DEFAULT_TIMEOUT_MS,
                        stayOnWhilePluggedIn = prefs.getString(pluggedKey, "0") ?: "0",
                    )
                    val restoreResult = targetClient.executeShellResult(
                        MiscStayAwake.restoreCommand(snapshot),
                        supportsShellV2,
                    )
                    prefs.edit()
                        .remove(timeoutKey)
                        .remove(pluggedKey)
                        .putBoolean(activeKey, false)
                        .apply()
                    restoreResult
                }
                withContext(Dispatchers.Main) {
                    outputs["stay_awake"] = TileOutput(
                        if (result.isSuccess) {
                            context.getString(
                                if (enable) R.string.adb_misc_stay_awake_enabled_success
                                else R.string.adb_misc_stay_awake_disabled_success
                            )
                        } else {
                            result.output
                        },
                        isError = !result.isSuccess,
                    )
                    runningActions["stay_awake"] = false
                }
            }.onFailure { e ->
                withContext(Dispatchers.Main) {
                    outputs["stay_awake"] = TileOutput("Error: ${e.message}", isError = true)
                    runningActions["stay_awake"] = false
                }
            }
        }
    }

    fun detectForegroundPackage(onResult: (String?) -> Unit) {
        val targetClient = client ?: return
        scope.launch(Dispatchers.IO) {
            // 1. Try dumpsys activity activities (standard on modern Android)
            var dump = runCatching {
                targetClient.executeShell(
                    "dumpsys activity activities | grep -E 'mResumedActivity|topResumedActivity'",
                    supportsShellV2
                )
            }.getOrDefault("")

            // 2. Fallback to dumpsys window
            if (dump.isBlank()) {
                dump = runCatching {
                    targetClient.executeShell(
                        "dumpsys window | grep -E 'mCurrentFocus|mFocusedApp'",
                        supportsShellV2
                    )
                }.getOrDefault("")
            }

            // Extract package name (e.g. u0 com.example.app/...)
            val regex = Regex("""(?:\s|u0\s+|/)([a-zA-Z0-9_]+(?:\.[a-zA-Z0-9_]+)+)/""")
            var pkg = regex.find(dump)?.groups?.get(1)?.value

            if (pkg == null) {
                val fallbackRegex = Regex("""([a-zA-Z0-9_]+(?:\.[a-zA-Z0-9_]+)+)""")
                pkg = fallbackRegex.findAll(dump)
                    .map { it.value }
                    .firstOrNull { it != "android" && !it.startsWith("com.android.server") && it.contains('.') }
            }

            withContext(Dispatchers.Main) {
                onResult(pkg)
            }
        }
    }

    fun toggleSetting(id: String, table: String, key: String, label: String) {
        val targetClient = client ?: return
        runningActions[id] = true
        scope.launch(Dispatchers.IO) {
            runCatching {
                val current = targetClient.executeShellResult("settings get $table $key", supportsShellV2)
                val currentVal = current.output.trim()
                val nextVal = if (currentVal == "1") "0" else "1"
                val setResult = targetClient.executeShellResult("settings put $table $key $nextVal", supportsShellV2)
                withContext(Dispatchers.Main) {
                    if (setResult.isSuccess) {
                        val stateText = if (nextVal == "1") context.getString(R.string.adb_misc_state_enabled) else context.getString(R.string.adb_misc_state_disabled)
                        outputs[id] = TileOutput("$label: $stateText", isError = false)
                    } else {
                        val err = setResult.output.ifBlank { "Failed to update $label" }
                        outputs[id] = TileOutput("Error: $err", isError = true)
                    }
                    runningActions[id] = false
                }
            }.onFailure { e ->
                withContext(Dispatchers.Main) {
                    outputs[id] = TileOutput("Error: ${e.message}", isError = true)
                    runningActions[id] = false
                }
            }
        }
    }

    fun toggleRadio(
        id: String,
        settingsKey: String,
        enableCommand: String,
        disableCommand: String,
        label: String
    ) {
        val targetClient = client
        if (targetClient == null) {
            Toast.makeText(context, context.getString(R.string.adb_misc_not_connected), Toast.LENGTH_SHORT).show()
            return
        }
        runningActions[id] = true
        val transport = activeConn?.transport
        scope.launch(Dispatchers.IO) {
            fun linkMayDrop(turningOn: Boolean): Boolean {
                return transport == DeviceTransport.TCP &&
                    ((id == "wifi" && !turningOn) || (id == "airplane_mode" && turningOn))
            }
            runCatching {
                val current = targetClient.executeShellResult("settings get global $settingsKey", supportsShellV2)
                if (!current.isSuccess) {
                    val err = current.output.ifBlank { "Failed to read $label" }
                    withContext(Dispatchers.Main) {
                        outputs[id] = TileOutput("Error: $err", isError = true)
                        runningActions[id] = false
                    }
                    return@runCatching
                }
                val turningOn = if (id == "bluetooth") {
                    val dump = targetClient.executeShellResult(
                        "dumpsys bluetooth_manager | grep -m 1 -E 'enabled:|state:'",
                        supportsShellV2
                    )
                    val live = isBluetoothAdapterOn(dump.output)
                    if (live != null) !live else !isRadioEnabled(settingsKey, current.output)
                } else {
                    !isRadioEnabled(settingsKey, current.output)
                }
                val setResult = targetClient.executeShellResult(
                    if (turningOn) enableCommand else disableCommand,
                    supportsShellV2
                )
                withContext(Dispatchers.Main) {
                    val dropped = !setResult.isSuccess && setResult.exitCode == -1 && linkMayDrop(turningOn)
                    if (setResult.isSuccess || dropped) {
                        val stateText = if (turningOn) {
                            context.getString(R.string.adb_misc_state_enabled)
                        } else {
                            context.getString(R.string.adb_misc_state_disabled)
                        }
                        val text = if (dropped) {
                            "$label: $stateText\n${context.getString(R.string.adb_misc_radio_link_dropped)}"
                        } else {
                            "$label: $stateText"
                        }
                        outputs[id] = TileOutput(text, isError = false)
                    } else {
                        val err = setResult.output.ifBlank { "Failed to update $label" }
                        outputs[id] = TileOutput("Error: $err", isError = true)
                    }
                    runningActions[id] = false
                }
            }.onFailure { e ->
                withContext(Dispatchers.Main) {
                    outputs[id] = TileOutput("Error: ${e.message}", isError = true)
                    runningActions[id] = false
                }
            }
        }
    }

    Column(modifier = Modifier.fillMaxSize()) {
        TopAppBar(
            title = { Text(stringResource(R.string.adb_misc_tile_title)) },
            navigationIcon = {
                IconButton(onClick = onBack) {
                    Icon(
                        imageVector = Icons.AutoMirrored.Filled.ArrowBack,
                        contentDescription = stringResource(R.string.btn_back)
                    )
                }
            },
            windowInsets = WindowInsets(0, 0, 0, 0)
        )

        LazyColumn(
            modifier = Modifier
                .fillMaxSize()
                .padding(horizontal = 16.dp, vertical = 8.dp),
            verticalArrangement = Arrangement.spacedBy(10.dp)
        ) {
            // -------------------------------------------------------------
            // CONNECTIVITY
            // -------------------------------------------------------------
            item {
                SectionHeader(stringResource(R.string.adb_misc_section_connectivity))
            }

            item {
                MiscActionCard(
                    id = "wifi",
                    title = stringResource(R.string.adb_misc_wifi_title),
                    description = stringResource(R.string.adb_misc_wifi_desc),
                    icon = Icons.Filled.Wifi,
                    isRunning = runningActions["wifi"] == true,
                    output = outputs["wifi"],
                    onExecute = {
                        toggleRadio(
                            "wifi",
                            "wifi_on",
                            CMD_WIFI_ENABLE,
                            CMD_WIFI_DISABLE,
                            context.getString(R.string.adb_misc_wifi_title)
                        )
                    },
                    onDismissOutput = { outputs.remove("wifi") }
                )
            }

            item {
                MiscActionCard(
                    id = "mobile_data",
                    title = stringResource(R.string.adb_misc_mobile_data_title),
                    description = stringResource(R.string.adb_misc_mobile_data_desc),
                    icon = Icons.Filled.SignalCellularAlt,
                    isRunning = runningActions["mobile_data"] == true,
                    output = outputs["mobile_data"],
                    onExecute = {
                        toggleRadio(
                            "mobile_data",
                            "mobile_data",
                            CMD_DATA_ENABLE,
                            CMD_DATA_DISABLE,
                            context.getString(R.string.adb_misc_mobile_data_title)
                        )
                    },
                    onDismissOutput = { outputs.remove("mobile_data") }
                )
            }

            item {
                MiscActionCard(
                    id = "bluetooth",
                    title = stringResource(R.string.adb_misc_bluetooth_title),
                    description = stringResource(R.string.adb_misc_bluetooth_desc),
                    icon = Icons.Filled.Bluetooth,
                    isRunning = runningActions["bluetooth"] == true,
                    output = outputs["bluetooth"],
                    onExecute = {
                        toggleRadio(
                            "bluetooth",
                            "bluetooth_on",
                            bluetoothShell("enable"),
                            bluetoothShell("disable"),
                            context.getString(R.string.adb_misc_bluetooth_title)
                        )
                    },
                    onDismissOutput = { outputs.remove("bluetooth") }
                )
            }

            item {
                MiscActionCard(
                    id = "airplane_mode",
                    title = stringResource(R.string.adb_misc_airplane_title),
                    description = stringResource(R.string.adb_misc_airplane_desc),
                    icon = Icons.Filled.AirplanemodeActive,
                    isRunning = runningActions["airplane_mode"] == true,
                    output = outputs["airplane_mode"],
                    onExecute = {
                        toggleRadio(
                            "airplane_mode",
                            "airplane_mode_on",
                            CMD_AIRPLANE_ENABLE,
                            CMD_AIRPLANE_DISABLE,
                            context.getString(R.string.adb_misc_airplane_title)
                        )
                    },
                    onDismissOutput = { outputs.remove("airplane_mode") }
                )
            }

            // -------------------------------------------------------------
            // APP & TASK MANAGEMENT
            // -------------------------------------------------------------
            item {
                Spacer(Modifier.height(6.dp))
                SectionHeader(stringResource(R.string.adb_misc_section_app_process))
            }

            item {
                MiscActionCard(
                    id = "kill_app",
                    title = stringResource(R.string.adb_misc_kill_app_title),
                    description = stringResource(R.string.adb_misc_kill_app_desc),
                    icon = Icons.Filled.Close,
                    isRunning = runningActions["kill_app"] == true,
                    output = outputs["kill_app"],
                    onExecute = {
                        runningActions["kill_app"] = true
                        detectForegroundPackage { pkg ->
                            if (pkg != null) {
                                executeAction("kill_app", "am force-stop $pkg") {
                                    "Force stopped package: $pkg"
                                }
                            } else {
                                runningActions["kill_app"] = false
                                outputs["kill_app"] = TileOutput(context.getString(R.string.adb_misc_no_foreground_app), isError = true)
                            }
                        }
                    },
                    onDismissOutput = { outputs.remove("kill_app") }
                )
            }

            item {
                MiscActionCard(
                    id = "clear_app",
                    title = stringResource(R.string.adb_misc_clear_app_title),
                    description = stringResource(R.string.adb_misc_clear_app_desc),
                    icon = Icons.Filled.CleaningServices,
                    isRunning = runningActions["clear_app"] == true,
                    output = outputs["clear_app"],
                    onExecute = {
                        runningActions["clear_app"] = true
                        detectForegroundPackage { pkg ->
                            runningActions["clear_app"] = false
                            if (pkg != null) {
                                pendingClearPackage = pkg
                            } else {
                                outputs["clear_app"] = TileOutput(context.getString(R.string.adb_misc_no_foreground_app), isError = true)
                            }
                        }
                    },
                    onDismissOutput = { outputs.remove("clear_app") }
                )
            }

            // -------------------------------------------------------------
            // DISPLAY & ORIENTATION
            // -------------------------------------------------------------
            item {
                Spacer(Modifier.height(6.dp))
                SectionHeader(stringResource(R.string.adb_misc_section_display))
            }

            item {
                MiscActionCard(
                    id = "orientation",
                    title = stringResource(R.string.adb_misc_orientation_title),
                    description = stringResource(R.string.adb_misc_orientation_desc),
                    icon = Icons.Filled.ScreenRotation,
                    isRunning = runningActions["orientation"] == true,
                    output = outputs["orientation"],
                    onExecute = { activeDialog = MiscDialogType.ORIENTATION },
                    onDismissOutput = { outputs.remove("orientation") }
                )
            }

            item {
                MiscActionCard(
                    id = "auto_rotate",
                    title = stringResource(R.string.adb_misc_auto_rotate_title),
                    description = stringResource(R.string.adb_misc_auto_rotate_desc),
                    icon = Icons.Filled.Sync,
                    isRunning = runningActions["auto_rotate"] == true,
                    output = outputs["auto_rotate"],
                    onExecute = { toggleSetting("auto_rotate", "system", "accelerometer_rotation", context.getString(R.string.adb_misc_auto_rotate_title)) },
                    onDismissOutput = { outputs.remove("auto_rotate") }
                )
            }

            item {
                MiscActionCard(
                    id = "density",
                    title = stringResource(R.string.adb_misc_density_title),
                    description = stringResource(R.string.adb_misc_density_desc),
                    icon = Icons.Filled.AspectRatio,
                    isRunning = runningActions["density"] == true,
                    output = outputs["density"],
                    onExecute = {
                        currentDensityInfo = ""
                        activeDialog = MiscDialogType.DENSITY
                        if (client != null) {
                            scope.launch(Dispatchers.IO) {
                                val current = client.executeShell("wm density", supportsShellV2)
                                withContext(Dispatchers.Main) {
                                    currentDensityInfo = current.trim()
                                }
                            }
                        }
                    },
                    onDismissOutput = { outputs.remove("density") }
                )
            }

            item {
                MiscActionCard(
                    id = "resolution",
                    title = stringResource(R.string.adb_misc_resolution_title),
                    description = stringResource(R.string.adb_misc_resolution_desc),
                    icon = Icons.Filled.FitScreen,
                    isRunning = runningActions["resolution"] == true,
                    output = outputs["resolution"],
                    onExecute = {
                        currentResInfo = ""
                        activeDialog = MiscDialogType.RESOLUTION
                        if (client != null) {
                            scope.launch(Dispatchers.IO) {
                                val current = client.executeShell("wm size", supportsShellV2)
                                withContext(Dispatchers.Main) {
                                    currentResInfo = current.trim()
                                }
                            }
                        }
                    },
                    onDismissOutput = { outputs.remove("resolution") }
                )
            }

            item {
                MiscActionCard(
                    id = "stay_awake",
                    title = stringResource(R.string.adb_misc_stay_awake_title),
                    description = stringResource(R.string.adb_misc_stay_awake_desc),
                    icon = Icons.Filled.Visibility,
                    isRunning = runningActions["stay_awake"] == true,
                    output = outputs["stay_awake"],
                    onExecute = { activeDialog = MiscDialogType.STAY_AWAKE },
                    onDismissOutput = { outputs.remove("stay_awake") }
                )
            }

            item {
                MiscActionCard(
                    id = "screen_off",
                    title = stringResource(R.string.adb_misc_screen_off_title),
                    description = stringResource(R.string.adb_misc_screen_off_desc),
                    icon = Icons.Filled.VisibilityOff,
                    isRunning = runningActions["screen_off"] == true,
                    output = outputs["screen_off"],
                    onExecute = {
                        val targetClient = client
                        if (targetClient == null) {
                            Toast.makeText(context, context.getString(R.string.adb_misc_not_connected), Toast.LENGTH_SHORT).show()
                        } else {
                            runningActions["screen_off"] = true
                            scope.launch(Dispatchers.IO) {
                                val result = setTargetDisplayPower(context, targetClient, false, supportsShellV2)
                                withContext(Dispatchers.Main) {
                                    outputs["screen_off"] = TileOutput(
                                        if (result.isSuccess) context.getString(R.string.adb_misc_screen_off_success) else result.output,
                                        isError = !result.isSuccess,
                                    )
                                    runningActions["screen_off"] = false
                                }
                            }
                        }
                    },
                    onDismissOutput = { outputs.remove("screen_off") }
                )
            }

            item {
                MiscActionCard(
                    id = "screen_on",
                    title = stringResource(R.string.adb_misc_screen_on_title),
                    description = stringResource(R.string.adb_misc_screen_on_desc),
                    icon = Icons.Filled.LightMode,
                    isRunning = runningActions["screen_on"] == true,
                    output = outputs["screen_on"],
                    onExecute = {
                        val targetClient = client
                        if (targetClient == null) {
                            Toast.makeText(context, context.getString(R.string.adb_misc_not_connected), Toast.LENGTH_SHORT).show()
                        } else {
                            runningActions["screen_on"] = true
                            scope.launch(Dispatchers.IO) {
                                val result = setTargetDisplayPower(context, targetClient, true, supportsShellV2)
                                withContext(Dispatchers.Main) {
                                    outputs["screen_on"] = TileOutput(
                                        if (result.isSuccess) context.getString(R.string.adb_misc_screen_on_success) else result.output,
                                        isError = !result.isSuccess,
                                    )
                                    runningActions["screen_on"] = false
                                }
                            }
                        }
                    },
                    onDismissOutput = { outputs.remove("screen_on") }
                )
            }

            // -------------------------------------------------------------
            // SYSTEM UI & NOTIFICATIONS
            // -------------------------------------------------------------
            item {
                Spacer(Modifier.height(6.dp))
                SectionHeader(stringResource(R.string.adb_misc_section_system_ui))
            }

            item {
                MiscActionCard(
                    id = "expand_notifs",
                    title = stringResource(R.string.adb_misc_expand_notifs_title),
                    description = stringResource(R.string.adb_misc_expand_notifs_desc),
                    icon = Icons.Filled.Notifications,
                    isRunning = runningActions["expand_notifs"] == true,
                    output = outputs["expand_notifs"],
                    onExecute = {
                        executeAction("expand_notifs", "cmd statusbar expand-notifications || service call statusbar 1") {
                            "Notification shade expanded."
                        }
                    },
                    onDismissOutput = { outputs.remove("expand_notifs") }
                )
            }

            item {
                MiscActionCard(
                    id = "expand_qs",
                    title = stringResource(R.string.adb_misc_expand_qs_title),
                    description = stringResource(R.string.adb_misc_expand_qs_desc),
                    icon = Icons.Filled.Settings,
                    isRunning = runningActions["expand_qs"] == true,
                    output = outputs["expand_qs"],
                    onExecute = {
                        executeAction("expand_qs", "cmd statusbar expand-settings || service call statusbar 2") {
                            "Quick Settings panel expanded."
                        }
                    },
                    onDismissOutput = { outputs.remove("expand_qs") }
                )
            }

            item {
                MiscActionCard(
                    id = "collapse_statusbar",
                    title = stringResource(R.string.adb_misc_collapse_statusbar_title),
                    description = stringResource(R.string.adb_misc_collapse_statusbar_desc),
                    icon = Icons.Filled.VerticalAlignTop,
                    isRunning = runningActions["collapse_statusbar"] == true,
                    output = outputs["collapse_statusbar"],
                    onExecute = {
                        executeAction("collapse_statusbar", "cmd statusbar collapse || service call statusbar 3") {
                            "Status bar collapsed."
                        }
                    },
                    onDismissOutput = { outputs.remove("collapse_statusbar") }
                )
            }

            // -------------------------------------------------------------
            // DEVELOPER & UI TWEAKS
            // -------------------------------------------------------------
            item {
                Spacer(Modifier.height(6.dp))
                SectionHeader(stringResource(R.string.adb_misc_section_dev_tweaks))
            }

            item {
                MiscActionCard(
                    id = "demo_mode",
                    title = stringResource(R.string.adb_misc_demo_mode_title),
                    description = stringResource(R.string.adb_misc_demo_mode_desc),
                    icon = Icons.Filled.PhotoCamera,
                    isRunning = runningActions["demo_mode"] == true,
                    output = outputs["demo_mode"],
                    onExecute = { activeDialog = MiscDialogType.DEMO_MODE },
                    onDismissOutput = { outputs.remove("demo_mode") }
                )
            }

            item {
                MiscActionCard(
                    id = "show_touches",
                    title = stringResource(R.string.adb_misc_show_touches_title),
                    description = stringResource(R.string.adb_misc_show_touches_desc),
                    icon = Icons.Filled.TouchApp,
                    isRunning = runningActions["show_touches"] == true,
                    output = outputs["show_touches"],
                    onExecute = { toggleSetting("show_touches", "system", "show_touches", context.getString(R.string.adb_misc_show_touches_title)) },
                    onDismissOutput = { outputs.remove("show_touches") }
                )
            }

            item {
                MiscActionCard(
                    id = "pointer_location",
                    title = stringResource(R.string.adb_misc_pointer_location_title),
                    description = stringResource(R.string.adb_misc_pointer_location_desc),
                    icon = Icons.Filled.AdsClick,
                    isRunning = runningActions["pointer_location"] == true,
                    output = outputs["pointer_location"],
                    onExecute = { toggleSetting("pointer_location", "system", "pointer_location", context.getString(R.string.adb_misc_pointer_location_title)) },
                    onDismissOutput = { outputs.remove("pointer_location") }
                )
            }

            item {
                MiscActionCard(
                    id = "anim_scale",
                    title = stringResource(R.string.adb_misc_anim_scale_title),
                    description = stringResource(R.string.adb_misc_anim_scale_desc),
                    icon = Icons.Filled.Speed,
                    isRunning = runningActions["anim_scale"] == true,
                    output = outputs["anim_scale"],
                    onExecute = { activeDialog = MiscDialogType.ANIMATION_SCALE },
                    onDismissOutput = { outputs.remove("anim_scale") }
                )
            }

            // -------------------------------------------------------------
            // BATTERY SIMULATION
            // -------------------------------------------------------------
            item {
                Spacer(Modifier.height(6.dp))
                SectionHeader(stringResource(R.string.adb_misc_section_battery))
            }

            item {
                MiscActionCard(
                    id = "battery_sim",
                    title = stringResource(R.string.adb_misc_battery_sim_title),
                    description = stringResource(R.string.adb_misc_battery_sim_desc),
                    icon = Icons.Filled.BatteryChargingFull,
                    isRunning = runningActions["battery_sim"] == true,
                    output = outputs["battery_sim"],
                    onExecute = { activeDialog = MiscDialogType.BATTERY },
                    onDismissOutput = { outputs.remove("battery_sim") }
                )
            }

            // -------------------------------------------------------------
            // INTENT & URL
            // -------------------------------------------------------------
            item {
                Spacer(Modifier.height(6.dp))
                SectionHeader(stringResource(R.string.adb_misc_section_intent_url))
            }

            item {
                MiscActionCard(
                    id = "open_url",
                    title = stringResource(R.string.adb_misc_open_url_title),
                    description = stringResource(R.string.adb_misc_open_url_desc),
                    icon = Icons.AutoMirrored.Filled.OpenInNew,
                    isRunning = runningActions["open_url"] == true,
                    output = outputs["open_url"],
                    onExecute = { activeDialog = MiscDialogType.OPEN_URL },
                    onDismissOutput = { outputs.remove("open_url") }
                )
            }

            item {
                Spacer(Modifier.height(16.dp))
            }
        }
    }

    // =========================================================================
    // CONFIRMATION DIALOG FOR CLEAR ACTIVE APP DATA
    // =========================================================================

    pendingClearPackage?.let { pkg ->
        AlertDialog(
            onDismissRequest = { pendingClearPackage = null },
            title = {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Icon(Icons.Filled.Warning, contentDescription = null, tint = MaterialTheme.colorScheme.error)
                    Spacer(Modifier.width(8.dp))
                    Text(stringResource(R.string.adb_misc_dialog_clear_title))
                }
            },
            text = {
                Text(stringResource(R.string.adb_misc_dialog_clear_msg, pkg))
            },
            confirmButton = {
                Button(
                    onClick = {
                        val targetPkg = pkg
                        pendingClearPackage = null
                        executeAction("clear_app", "pm clear $targetPkg") {
                            "Cleared all data for package: $targetPkg\n$it"
                        }
                    },
                    shape = RoundedCornerShape(12.dp),
                    colors = ButtonDefaults.buttonColors(containerColor = MaterialTheme.colorScheme.error)
                ) {
                    Text(stringResource(R.string.adb_misc_dialog_clear_btn))
                }
            },
            dismissButton = {
                TextButton(
                    onClick = { pendingClearPackage = null },
                    shape = RoundedCornerShape(12.dp)
                ) {
                    Text(stringResource(R.string.btn_cancel))
                }
            }
        )
    }

    // =========================================================================
    // DIALOGS FOR TILES THAT REQUIRE PARAMETERS / PRESETS
    // =========================================================================

    when (activeDialog) {
        MiscDialogType.ORIENTATION -> {
            AlertDialog(
                onDismissRequest = { activeDialog = MiscDialogType.NONE },
                title = { Text(stringResource(R.string.adb_misc_dialog_orientation_title)) },
                text = {
                    Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                        listOf(
                            stringResource(R.string.adb_misc_orientation_0) to 0,
                            stringResource(R.string.adb_misc_orientation_90) to 1,
                            stringResource(R.string.adb_misc_orientation_180) to 2,
                            stringResource(R.string.adb_misc_orientation_270) to 3
                        ).forEach { (label, value) ->
                            FilledTonalButton(
                                onClick = {
                                    activeDialog = MiscDialogType.NONE
                                    executeAction("orientation", "settings put system accelerometer_rotation 0 && settings put system user_rotation $value") {
                                        "Screen orientation set to: $label (Rotation: $value)"
                                    }
                                },
                                modifier = Modifier.fillMaxWidth(),
                                shape = RoundedCornerShape(12.dp)
                            ) {
                                Text(label)
                            }
                        }
                    }
                },
                confirmButton = {},
                dismissButton = {
                    TextButton(
                        onClick = { activeDialog = MiscDialogType.NONE },
                        shape = RoundedCornerShape(12.dp)
                    ) {
                        Text(stringResource(R.string.btn_cancel))
                    }
                }
            )
        }

        MiscDialogType.DENSITY -> {
            AlertDialog(
                onDismissRequest = { activeDialog = MiscDialogType.NONE },
                title = { Text(stringResource(R.string.adb_misc_dialog_density_title)) },
                text = {
                    Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                        if (currentDensityInfo.isNotBlank()) {
                            Text(stringResource(R.string.adb_misc_density_current, currentDensityInfo), style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                        } else {
                            Row(verticalAlignment = Alignment.CenterVertically) {
                                CircularProgressIndicator(modifier = Modifier.size(14.dp), strokeWidth = 2.dp)
                                Spacer(Modifier.width(8.dp))
                                Text(stringResource(R.string.adb_misc_density_reading), style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                            }
                        }

                        Text(stringResource(R.string.adb_misc_density_presets), style = MaterialTheme.typography.labelMedium, fontWeight = FontWeight.SemiBold)
                        Row(
                            modifier = Modifier
                                .fillMaxWidth()
                                .horizontalScroll(rememberScrollState()),
                            horizontalArrangement = Arrangement.spacedBy(6.dp)
                        ) {
                            listOf(360, 400, 420, 480, 560, 600).forEach { dpi ->
                                SuggestionChip(
                                    onClick = { inputDensity = dpi.toString() },
                                    label = { Text("$dpi") },
                                    shape = RoundedCornerShape(8.dp)
                                )
                            }
                        }

                        OutlinedTextField(
                            value = inputDensity,
                            onValueChange = { inputDensity = it },
                            placeholder = { Text(stringResource(R.string.adb_misc_density_placeholder)) },
                            label = { Text(stringResource(R.string.adb_misc_density_custom_label)) },
                            modifier = Modifier.fillMaxWidth(),
                            shape = RoundedCornerShape(12.dp),
                            singleLine = true
                        )
                    }
                },
                confirmButton = {
                    Button(
                        onClick = {
                            val dpi = inputDensity.trim().toIntOrNull()
                            if (dpi == null || dpi !in 72..1200) {
                                Toast.makeText(context, context.getString(R.string.adb_misc_density_invalid), Toast.LENGTH_SHORT).show()
                            } else {
                                activeDialog = MiscDialogType.NONE
                                executeAction("density", "wm density $dpi && wm density")
                            }
                        },
                        shape = RoundedCornerShape(12.dp)
                    ) {
                        Text(stringResource(R.string.adb_misc_btn_apply))
                    }
                },
                dismissButton = {
                    Row {
                        OutlinedButton(
                            onClick = {
                                activeDialog = MiscDialogType.NONE
                                executeAction("density", "wm density reset && wm density") {
                                    "Reset to physical display density.\n$it"
                                }
                            },
                            shape = RoundedCornerShape(12.dp)
                        ) {
                            Text(stringResource(R.string.adb_misc_btn_reset_default))
                        }
                        Spacer(Modifier.width(8.dp))
                        TextButton(
                            onClick = { activeDialog = MiscDialogType.NONE },
                            shape = RoundedCornerShape(12.dp)
                        ) {
                            Text(stringResource(R.string.btn_cancel))
                        }
                    }
                }
            )
        }

        MiscDialogType.RESOLUTION -> {
            AlertDialog(
                onDismissRequest = { activeDialog = MiscDialogType.NONE },
                title = { Text(stringResource(R.string.adb_misc_dialog_resolution_title)) },
                text = {
                    Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                        if (currentResInfo.isNotBlank()) {
                            Text(stringResource(R.string.adb_misc_size_current, currentResInfo), style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                        } else {
                            Row(verticalAlignment = Alignment.CenterVertically) {
                                CircularProgressIndicator(modifier = Modifier.size(14.dp), strokeWidth = 2.dp)
                                Spacer(Modifier.width(8.dp))
                                Text(stringResource(R.string.adb_misc_resolution_reading), style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                            }
                        }

                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.spacedBy(8.dp)
                        ) {
                            OutlinedTextField(
                                value = inputResWidth,
                                onValueChange = { inputResWidth = it },
                                label = { Text(stringResource(R.string.adb_misc_resolution_width)) },
                                placeholder = { Text("1080") },
                                modifier = Modifier.weight(1f),
                                shape = RoundedCornerShape(12.dp),
                                singleLine = true
                            )
                            OutlinedTextField(
                                value = inputResHeight,
                                onValueChange = { inputResHeight = it },
                                label = { Text(stringResource(R.string.adb_misc_resolution_height)) },
                                placeholder = { Text("2400") },
                                modifier = Modifier.weight(1f),
                                shape = RoundedCornerShape(12.dp),
                                singleLine = true
                            )
                        }
                    }
                },
                confirmButton = {
                    Button(
                        onClick = {
                            val width = inputResWidth.trim().toIntOrNull()
                            val height = inputResHeight.trim().toIntOrNull()
                            if (width == null || height == null || width !in 240..10000 || height !in 240..10000) {
                                Toast.makeText(context, context.getString(R.string.adb_misc_resolution_invalid), Toast.LENGTH_SHORT).show()
                            } else {
                                activeDialog = MiscDialogType.NONE
                                executeAction("resolution", "wm size ${width}x${height} && wm size")
                            }
                        },
                        shape = RoundedCornerShape(12.dp)
                    ) {
                        Text(stringResource(R.string.adb_misc_btn_apply))
                    }
                },
                dismissButton = {
                    Row {
                        OutlinedButton(
                            onClick = {
                                activeDialog = MiscDialogType.NONE
                                executeAction("resolution", "wm size reset && wm size") {
                                    "Reset to physical display size.\n$it"
                                }
                            },
                            shape = RoundedCornerShape(12.dp)
                        ) {
                            Text(stringResource(R.string.adb_misc_btn_reset_default))
                        }
                        Spacer(Modifier.width(8.dp))
                        TextButton(
                            onClick = { activeDialog = MiscDialogType.NONE },
                            shape = RoundedCornerShape(12.dp)
                        ) {
                            Text(stringResource(R.string.btn_cancel))
                        }
                    }
                }
            )
        }

        MiscDialogType.STAY_AWAKE -> {
            AlertDialog(
                onDismissRequest = { activeDialog = MiscDialogType.NONE },
                title = { Text(stringResource(R.string.adb_misc_dialog_stay_awake_title)) },
                text = { Text(stringResource(R.string.adb_misc_dialog_stay_awake_msg)) },
                confirmButton = {
                    Button(
                        onClick = {
                            activeDialog = MiscDialogType.NONE
                            applyStayAwake(true)
                        },
                        shape = RoundedCornerShape(12.dp)
                    ) {
                        Text(stringResource(R.string.adb_misc_btn_stay_awake_enable))
                    }
                },
                dismissButton = {
                    OutlinedButton(
                        onClick = {
                            activeDialog = MiscDialogType.NONE
                            applyStayAwake(false)
                        },
                        shape = RoundedCornerShape(12.dp)
                    ) {
                        Text(stringResource(R.string.adb_misc_btn_stay_awake_disable))
                    }
                }
            )
        }

        MiscDialogType.DEMO_MODE -> {
            AlertDialog(
                onDismissRequest = { activeDialog = MiscDialogType.NONE },
                title = { Text(stringResource(R.string.adb_misc_dialog_demo_mode_title)) },
                text = { Text(stringResource(R.string.adb_misc_dialog_demo_mode_msg)) },
                confirmButton = {
                    Button(
                        onClick = {
                            activeDialog = MiscDialogType.NONE
                            executeAction(
                                "demo_mode",
                                "settings put global sysui_demo_allowed 1 && am broadcast -a com.android.systemui.demo -e command enter && am broadcast -a com.android.systemui.demo -e command clock -e hhmm 1200 && am broadcast -a com.android.systemui.demo -e command battery -e level 100 -e plugged false && am broadcast -a com.android.systemui.demo -e command network -e wifi show -e level 4 -e mobile show -e datatype lte -e level 4 && am broadcast -a com.android.systemui.demo -e command notifications -e visible false"
                            ) {
                                "Demo Mode active: 100% battery, 12:00 clock, notifications hidden."
                            }
                        },
                        shape = RoundedCornerShape(12.dp)
                    ) {
                        Text(stringResource(R.string.adb_misc_btn_demo_mode_enter))
                    }
                },
                dismissButton = {
                    OutlinedButton(
                        onClick = {
                            activeDialog = MiscDialogType.NONE
                            executeAction("demo_mode", "am broadcast -a com.android.systemui.demo -e command exit") {
                                "Exited Demo Mode. Normal status bar restored."
                            }
                        },
                        shape = RoundedCornerShape(12.dp)
                    ) {
                        Text(stringResource(R.string.adb_misc_btn_demo_mode_exit))
                    }
                }
            )
        }

        MiscDialogType.ANIMATION_SCALE -> {
            AlertDialog(
                onDismissRequest = { activeDialog = MiscDialogType.NONE },
                title = { Text(stringResource(R.string.adb_misc_dialog_anim_scale_title)) },
                text = {
                    Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                        listOf(
                            "0x (Instant / Animations Off)" to "0",
                            "0.5x (Fast)" to "0.5",
                            "1.0x (Normal / Default)" to "1.0",
                            "1.5x (Smooth)" to "1.5",
                            "2.0x (Slow Motion)" to "2.0"
                        ).forEach { (label, scale) ->
                            FilledTonalButton(
                                onClick = {
                                    activeDialog = MiscDialogType.NONE
                                    executeAction(
                                        "anim_scale",
                                        "settings put global window_animation_scale $scale && settings put global transition_animation_scale $scale && settings put global animator_duration_scale $scale"
                                    ) {
                                        "Window, transition, and animator scales set to $label ($scale)"
                                    }
                                },
                                modifier = Modifier.fillMaxWidth(),
                                shape = RoundedCornerShape(12.dp)
                            ) {
                                Text(label)
                            }
                        }
                    }
                },
                confirmButton = {},
                dismissButton = {
                    TextButton(
                        onClick = { activeDialog = MiscDialogType.NONE },
                        shape = RoundedCornerShape(12.dp)
                    ) {
                        Text(stringResource(R.string.btn_cancel))
                    }
                }
            )
        }

        MiscDialogType.BATTERY -> {
            AlertDialog(
                onDismissRequest = { activeDialog = MiscDialogType.NONE },
                title = { Text(stringResource(R.string.adb_misc_dialog_battery_title)) },
                text = {
                    Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                        Text(stringResource(R.string.adb_misc_battery_level_label), style = MaterialTheme.typography.labelMedium, fontWeight = FontWeight.SemiBold)
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.spacedBy(6.dp)
                        ) {
                            listOf(5, 20, 50, 100).forEach { lvl ->
                                OutlinedButton(
                                    onClick = {
                                        activeDialog = MiscDialogType.NONE
                                        executeAction("battery_sim", "dumpsys battery set level $lvl && dumpsys battery")
                                    },
                                    modifier = Modifier.weight(1f),
                                    shape = RoundedCornerShape(8.dp),
                                    contentPadding = PaddingValues(2.dp)
                                ) {
                                    Text("$lvl%")
                                }
                            }
                        }

                        Spacer(Modifier.height(4.dp))
                        Text(stringResource(R.string.adb_misc_battery_charging_label), style = MaterialTheme.typography.labelMedium, fontWeight = FontWeight.SemiBold)
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.spacedBy(6.dp)
                        ) {
                            FilledTonalButton(
                                onClick = {
                                    activeDialog = MiscDialogType.NONE
                                    executeAction("battery_sim", "dumpsys battery set status 2 && dumpsys battery set ac 1 && dumpsys battery")
                                },
                                modifier = Modifier.weight(1f),
                                shape = RoundedCornerShape(12.dp)
                            ) {
                                Text(stringResource(R.string.adb_misc_battery_btn_charging))
                            }
                            FilledTonalButton(
                                onClick = {
                                    activeDialog = MiscDialogType.NONE
                                    executeAction("battery_sim", "dumpsys battery set status 3 && dumpsys battery set ac 0 && dumpsys battery")
                                },
                                modifier = Modifier.weight(1f),
                                shape = RoundedCornerShape(12.dp)
                            ) {
                                Text(stringResource(R.string.adb_misc_battery_btn_discharging))
                            }
                        }
                    }
                },
                confirmButton = {
                    Button(
                        onClick = {
                            activeDialog = MiscDialogType.NONE
                            executeAction("battery_sim", "dumpsys battery reset && dumpsys battery") {
                                "Battery simulation reset to real hardware state."
                            }
                        },
                        shape = RoundedCornerShape(12.dp)
                    ) {
                        Text(stringResource(R.string.adb_misc_battery_btn_reset))
                    }
                },
                dismissButton = {
                    TextButton(
                        onClick = { activeDialog = MiscDialogType.NONE },
                        shape = RoundedCornerShape(12.dp)
                    ) {
                        Text(stringResource(R.string.btn_cancel))
                    }
                }
            )
        }

        MiscDialogType.OPEN_URL -> {
            AlertDialog(
                onDismissRequest = { activeDialog = MiscDialogType.NONE },
                title = { Text(stringResource(R.string.adb_misc_dialog_open_url_title)) },
                text = {
                    Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                        Text(stringResource(R.string.adb_misc_dialog_open_url_msg), style = MaterialTheme.typography.bodySmall)
                        OutlinedTextField(
                            value = inputUrl,
                            onValueChange = { inputUrl = it },
                            placeholder = { Text(stringResource(R.string.adb_misc_open_url_placeholder)) },
                            modifier = Modifier.fillMaxWidth(),
                            shape = RoundedCornerShape(12.dp),
                            singleLine = true
                        )
                    }
                },
                confirmButton = {
                    Button(
                        onClick = {
                            val trimmedUrl = inputUrl.trim()
                            if (trimmedUrl.isNotBlank()) {
                                val formattedUrl = if (!trimmedUrl.startsWith("http://", ignoreCase = true) &&
                                    !trimmedUrl.startsWith("https://", ignoreCase = true) &&
                                    !trimmedUrl.contains("://")
                                ) {
                                    "https://$trimmedUrl"
                                } else trimmedUrl
                                val escapedArg = escapeShellArg(formattedUrl)
                                activeDialog = MiscDialogType.NONE
                                executeAction("open_url", "am start -a android.intent.action.VIEW -d $escapedArg") {
                                    "Opened URL: $formattedUrl"
                                }
                            }
                        },
                        shape = RoundedCornerShape(12.dp)
                    ) {
                        Text(stringResource(R.string.adb_misc_btn_open))
                    }
                },
                dismissButton = {
                    TextButton(
                        onClick = { activeDialog = MiscDialogType.NONE },
                        shape = RoundedCornerShape(12.dp)
                    ) {
                        Text(stringResource(R.string.btn_cancel))
                    }
                }
            )
        }

        MiscDialogType.NONE -> {}
    }
}

@Composable
private fun SectionHeader(title: String) {
    Text(
        text = title,
        style = MaterialTheme.typography.titleSmall,
        fontWeight = FontWeight.Bold,
        color = MaterialTheme.colorScheme.primary,
        modifier = Modifier.padding(start = 4.dp, bottom = 2.dp)
    )
}

@Composable
private fun MiscActionCard(
    id: String,
    title: String,
    description: String,
    icon: ImageVector,
    isRunning: Boolean,
    output: TileOutput?,
    onExecute: () -> Unit,
    onDismissOutput: () -> Unit
) {
    Card(
        modifier = Modifier.fillMaxWidth(),
        colors = CardDefaults.cardColors(
            containerColor = MaterialTheme.colorScheme.surfaceVariant
        )
    ) {
        Column(modifier = Modifier.fillMaxWidth()) {
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .clickable(enabled = !isRunning, onClick = onExecute)
                    .padding(horizontal = 14.dp, vertical = 12.dp),
                verticalAlignment = Alignment.CenterVertically
            ) {
                Box(
                    modifier = Modifier
                        .size(40.dp)
                        .clip(RoundedCornerShape(10.dp))
                        .background(MaterialTheme.colorScheme.surface),
                    contentAlignment = Alignment.Center
                ) {
                    Icon(
                        imageVector = icon,
                        contentDescription = null,
                        tint = MaterialTheme.colorScheme.primary,
                        modifier = Modifier.size(22.dp)
                    )
                }

                Spacer(modifier = Modifier.width(14.dp))

                Column(modifier = Modifier.weight(1f)) {
                    Text(
                        text = title,
                        style = MaterialTheme.typography.titleMedium,
                        fontWeight = FontWeight.SemiBold,
                        color = MaterialTheme.colorScheme.onSurface
                    )
                    Spacer(modifier = Modifier.height(2.dp))
                    Text(
                        text = description,
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        maxLines = 2
                    )
                }

                Spacer(modifier = Modifier.width(8.dp))

                if (isRunning) {
                    CircularProgressIndicator(
                        modifier = Modifier.size(24.dp),
                        strokeWidth = 2.5.dp,
                        color = MaterialTheme.colorScheme.primary
                    )
                } else {
                    IconButton(
                        onClick = onExecute,
                        modifier = Modifier
                            .size(36.dp)
                            .clip(RoundedCornerShape(10.dp))
                            .background(MaterialTheme.colorScheme.primaryContainer)
                    ) {
                        Icon(
                            imageVector = Icons.Filled.PlayArrow,
                            contentDescription = "Run $title",
                            tint = MaterialTheme.colorScheme.onPrimaryContainer,
                            modifier = Modifier.size(20.dp)
                        )
                    }
                }
            }

            // Expandable Output Result Section
            AnimatedVisibility(
                visible = output != null,
                enter = fadeIn() + expandVertically(),
                exit = fadeOut() + shrinkVertically()
            ) {
                output?.let { res ->
                    Column(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(horizontal = 14.dp, vertical = 6.dp)
                    ) {
                        HorizontalDivider(
                            modifier = Modifier.padding(bottom = 8.dp),
                            color = MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.5f)
                        )

                        Surface(
                            shape = RoundedCornerShape(8.dp),
                            color = if (res.isError) MaterialTheme.colorScheme.errorContainer.copy(alpha = 0.5f)
                            else MaterialTheme.colorScheme.surfaceContainerHighest,
                            modifier = Modifier.fillMaxWidth()
                        ) {
                            Row(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .padding(8.dp),
                                verticalAlignment = Alignment.CenterVertically
                            ) {
                                Column(modifier = Modifier.weight(1f)) {
                                    Text(
                                        text = if (res.isError) stringResource(R.string.adb_misc_status_failed) else stringResource(R.string.adb_misc_status_success),
                                        style = MaterialTheme.typography.labelSmall,
                                        fontWeight = FontWeight.Bold,
                                        color = if (res.isError) MaterialTheme.colorScheme.error else MaterialTheme.colorScheme.primary
                                    )
                                    Spacer(Modifier.height(2.dp))
                                    Text(
                                        text = res.text,
                                        style = MaterialTheme.typography.bodySmall.copy(
                                            fontFamily = FontFamily.Monospace,
                                            fontSize = 11.5.sp
                                        ),
                                        color = if (res.isError) MaterialTheme.colorScheme.onErrorContainer
                                        else MaterialTheme.colorScheme.onSurface
                                    )
                                }

                                IconButton(
                                    onClick = onDismissOutput,
                                    modifier = Modifier.size(24.dp)
                                ) {
                                    Icon(
                                        imageVector = Icons.Filled.Close,
                                        contentDescription = stringResource(R.string.adb_misc_status_dismiss),
                                        modifier = Modifier.size(16.dp),
                                        tint = MaterialTheme.colorScheme.onSurfaceVariant
                                    )
                                }
                            }
                        }
                    }
                }
            }
        }
    }
}
