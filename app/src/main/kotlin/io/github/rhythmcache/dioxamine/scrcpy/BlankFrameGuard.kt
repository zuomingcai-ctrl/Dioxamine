package io.github.rhythmcache.dioxamine.scrcpy

// Normal transitions can contain black frames. Refresh at most once until
// a visible frame arrives, and never interpret a black frame as a login prompt.
internal class BlankFrameGuard {
    enum class Action { NONE, REFRESH, SHOW_HINT }

    private var consecutiveBlank = 0

    fun observe(blank: Boolean): Action {
        consecutiveBlank = if (blank) (consecutiveBlank + 1).coerceAtMost(4) else 0
        return when (consecutiveBlank) {
            2 -> Action.REFRESH
            4 -> Action.SHOW_HINT
            else -> Action.NONE
        }
    }

    companion object {
        fun isDark(pixel: Int): Boolean =
            (pixel shr 16 and 255) <= 8 && (pixel shr 8 and 255) <= 8 && (pixel and 255) <= 8
    }
}
