package io.github.rhythmcache.dioxamine.scrcpy

import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json

internal val mirrorJson = Json {
    ignoreUnknownKeys = true
    encodeDefaults = true
}

@Serializable
internal data class MirrorProfile(
    val name: String,
    val deviceId: String,
    val config: ScrcpyConfig,
    val uniqueId: String? = null
) {
    fun matches(id: String, identity: String?): Boolean =
        deviceId == id && (uniqueId == null || uniqueId == identity)
}

// AdbViewModel keys: usb:<serial>, tls:<host>:<port> or <host>:<port>.
internal data class NetworkTarget(val host: String, val port: Int, val tls: Boolean) {
    val id: String get() = (if (tls) "tls:" else "") + "$host:$port"

    companion object {
        fun parse(id: String): NetworkTarget? {
            if (id.startsWith("usb:")) return null
            val host = id.removePrefix("tls:").substringBeforeLast(':', "")
            val port = id.substringAfterLast(':').toIntOrNull() ?: return null
            if (port !in 1..65535 || host.isBlank() || host.any { it.isWhitespace() || it == '/' }) return null
            if (host.count { it == ':' } == 1) return null
            return NetworkTarget(host, port, id.startsWith("tls:"))
        }
    }
}

internal fun <T> List<T>.moveItem(from: Int, to: Int): List<T> {
    if (from == to || from !in indices || to !in indices) return this
    val updated = toMutableList()
    val item = updated.removeAt(from)
    updated.add(to, item)
    return updated
}

internal fun List<MirrorProfile>.replaceProfile(oldId: String?, profile: MirrorProfile): List<MirrorProfile> {
    require(none { it.deviceId == profile.deviceId && it.deviceId != oldId })
    return if (oldId == null) this + profile else map { if (it.deviceId == oldId) profile else it }
}

// Keep the user's request across a background failure. A transport error may
// also arrive just after resume; permit one resume-window restart plus one
// mid-session restart while foreground, never a retry loop.
internal class MirrorRecovery {
    enum class Action { DEFER, RESTART, REPORT }

    private var deadline = 0L
    private var midSessionRestarts = 0

    fun resumedLiveSession(now: Long) {
        deadline = now + 5000
    }

    fun reset() {
        deadline = 0L
    }

    fun clearBudget() {
        midSessionRestarts = 0
    }

    fun failure(foreground: Boolean, now: Long): Action {
        val resumeRetry = now < deadline
        reset()
        return when {
            !foreground -> Action.DEFER
            resumeRetry -> Action.RESTART
            midSessionRestarts < 1 -> {
                midSessionRestarts++
                Action.RESTART
            }
            else -> Action.REPORT
        }
    }
}
