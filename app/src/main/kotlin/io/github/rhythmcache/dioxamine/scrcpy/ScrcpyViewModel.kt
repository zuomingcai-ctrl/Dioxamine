package io.github.rhythmcache.dioxamine.scrcpy

import android.content.Context
import android.os.SystemClock
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshotFlow
import androidx.lifecycle.SavedStateHandle
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import io.github.rhythmcache.adb.AdbDeviceMode
import io.github.rhythmcache.dioxamine.R
import io.github.rhythmcache.dioxamine.adb.AdbViewModel
import io.github.rhythmcache.dioxamine.core.ConnectionState
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import kotlinx.coroutines.withTimeoutOrNull
import kotlinx.serialization.encodeToString

class ScrcpyViewModel(private val savedState: SavedStateHandle) : ViewModel() {
    var activeSession: ScrcpySession? by mutableStateOf(null)
        private set
    internal var request by mutableStateOf(
        savedState.get<String>("mirror")?.let { runCatching { mirrorJson.decodeFromString<MirrorProfile>(it) }.getOrNull() }
    )
        private set
    val isMirroring: Boolean get() = request != null
    var foreground by mutableStateOf(false)
        private set
    private var connectionJob: Job? = null
    private val recovery = MirrorRecovery()
    var videoWidth: Int? by mutableStateOf(null)
    var videoHeight: Int? by mutableStateOf(null)
    var isRecording: Boolean by mutableStateOf(false)
    var errorMessage: String? by mutableStateOf(null)
    var torchOn: Boolean by mutableStateOf(false)
    var showFloatingNav: Boolean by mutableStateOf(false)
    var showTouchpadOverlay: Boolean by mutableStateOf(false)
    var showKeyboard: Boolean by mutableStateOf(false)

    @Volatile private var previousTeardownJob: Job? = null
    @Volatile private var blankAutoRemirrorArmed = true

    internal fun open(context: Context, adb: AdbViewModel, profile: MirrorProfile) {
        if (isMirroring) return
        errorMessage = null
        rememberRequest(profile)
        connect(context.applicationContext, adb, profile)
    }

    private fun rememberRequest(profile: MirrorProfile) {
        if (request == profile) return
        request = profile
        savedState["mirror"] = mirrorJson.encodeToString(profile)
    }

    internal fun updateSessionOptions(config: ScrcpyConfig) {
        val current = request ?: return
        if (current.config != config) rememberRequest(current.copy(config = config))
    }

    fun onBackground() {
        foreground = false
    }

    fun onForeground(context: Context, adb: AdbViewModel) {
        foreground = true
        val profile = request ?: return
        if (connectionJob?.isActive == true) return
        val session = activeSession
        if (session != null && session.uses(adb.devices[profile.deviceId]?.client)) {
            recovery.resumedLiveSession(SystemClock.elapsedRealtime())
            session.recoverVideo()
            return
        }
        releaseSession()
        connect(context.applicationContext, adb, profile)
    }

    fun noteVideoHealthy() {
        blankAutoRemirrorArmed = true
    }

    /** Soft remirror while keeping the saved request (fullscreen / toolbar state stay). */
    fun remirror(context: Context, adb: AdbViewModel) {
        val profile = request ?: return
        if (connectionJob?.isActive == true) return
        errorMessage = null
        releaseSession()
        connect(context.applicationContext, adb, profile)
    }

    /** One automatic remirror per blank streak; re-armed only after a healthy frame. */
    fun remirrorForBlankVideo(context: Context, adb: AdbViewModel): Boolean {
        if (!blankAutoRemirrorArmed) return false
        blankAutoRemirrorArmed = false
        remirror(context, adb)
        return true
    }

    private fun connect(context: Context, adb: AdbViewModel, profile: MirrorProfile) {
        recovery.reset()
        connectionJob = viewModelScope.launch {
            val id = profile.deviceId
            adb.reconnectDevice(id)
            // Plain TCP auth can wait for the on-device Allow dialog.
            val connection = withTimeoutOrNull(60_000) {
                snapshotFlow { adb.devices[id] }.first { it?.state !is ConnectionState.Connecting }
            }
            val client = (connection?.state as? ConnectionState.Connected)?.client
            if (connection == null || client == null || client.isClosed) {
                fail((connection?.state as? ConnectionState.Error)?.message
                    ?: context.getString(if (id.startsWith("usb:")) R.string.mirror_usb_missing else R.string.mirror_connect_failed))
                return@launch
            }
            if (!profile.matches(connection.id, connection.uniqueId)) {
                fail(context.getString(R.string.mirror_wrong_device))
                return@launch
            }
            if (connection.mode in setOf(AdbDeviceMode.SIDELOAD, AdbDeviceMode.RECOVERY, AdbDeviceMode.RESCUE)) {
                fail(context.getString(R.string.scrcpy_mode_not_supported, connection.mode.name))
                return@launch
            }
            val config = profile.config
            val errors = config.validate(connection.apiLevel ?: 30)
            if (errors.isNotEmpty()) {
                fail(context.getString(R.string.scrcpy_invalid_config_prefix) + errors.joinToString("\n"))
                return@launch
            }
            if (adb.activeDeviceId != id) adb.setActiveDevice(id)
            val bound = profile.copy(uniqueId = connection.uniqueId)
            rememberRequest(bound)
            recovery.clearBudget()
            val display = config.videoEnabled && config.videoSource != "camera"
            showFloatingNav = display && config.showFloatingNav
            showTouchpadOverlay = display && config.showTouchpad
            showKeyboard = display && config.showKeyboard
            lateinit var session: ScrcpySession
            session = ScrcpySession(
                context = context,
                client = client,
                config = config,
                onDimensions = { w, h ->
                    if (activeSession === session) {
                        videoWidth = w
                        videoHeight = h
                    }
                },
                onError = { message ->
                    if (activeSession === session) {
                        when (recovery.failure(foreground, SystemClock.elapsedRealtime())) {
                            MirrorRecovery.Action.DEFER -> releaseSession()
                            MirrorRecovery.Action.RESTART -> {
                                releaseSession()
                                request?.let { connect(context, adb, it) }
                            }
                            MirrorRecovery.Action.REPORT -> fail(message)
                        }
                    }
                },
                onRecordingStateChanged = { if (activeSession === session) isRecording = it },
                awaitPreviousTeardown = { awaitPreviousTeardown() }
            )
            activeSession = session
            if (!config.videoEnabled) session.start()
        }
    }

    private fun fail(message: String) {
        errorMessage = message
        stopMirroring()
    }

    fun stopMirroring() {
        connectionJob?.cancel()
        connectionJob = null
        request = null
        savedState.remove<String>("mirror")
        releaseSession()
    }

    private fun releaseSession() {
        activeSession?.stop()?.let { previousTeardownJob = it }
        activeSession = null
        isRecording = false
        videoWidth = null
        videoHeight = null
        torchOn = false
        showKeyboard = false
    }

    suspend fun awaitPreviousTeardown() {
        val job = previousTeardownJob ?: return
        job.join()
        if (previousTeardownJob === job) {
            previousTeardownJob = null
        }
    }

    override fun onCleared() {
        super.onCleared()
        stopMirroring()
    }
}
