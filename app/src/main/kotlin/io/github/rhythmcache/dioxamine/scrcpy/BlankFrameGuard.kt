package io.github.rhythmcache.dioxamine.scrcpy

// Normal transitions can contain black frames. Soft-refresh once, then ask the
// host to remirror once if the picture stays gone. Never treat black as a login
// prompt, and never loop remirrors while a secure page stays black.
internal class BlankFrameGuard {
    enum class Action { NONE, REFRESH, SHOW_HINT, RESTART }

    private var consecutiveBlank = 0
    private var softRefreshDone = false

    fun observe(blank: Boolean): Action {
        if (!blank) {
            consecutiveBlank = 0
            softRefreshDone = false
            return Action.NONE
        }
        consecutiveBlank = (consecutiveBlank + 1).coerceAtMost(12)
        return when {
            consecutiveBlank == 2 && !softRefreshDone -> {
                softRefreshDone = true
                Action.REFRESH
            }
            consecutiveBlank == 6 -> Action.RESTART
            consecutiveBlank >= 4 -> Action.SHOW_HINT
            else -> Action.NONE
        }
    }

    companion object {
        fun isDark(pixel: Int): Boolean =
            (pixel shr 16 and 255) <= 8 && (pixel shr 8 and 255) <= 8 && (pixel and 255) <= 8
    }
}
