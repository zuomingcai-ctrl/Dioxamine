package io.github.rhythmcache.dioxamine.scrcpy

import io.github.rhythmcache.dioxamine.scrcpy.BlankFrameGuard.Action
import org.junit.Assert.*
import org.junit.Test

class BlankFrameGuardTest {
    @Test fun ignoresBriefBlackTransitions() {
        val guard = BlankFrameGuard()
        repeat(3) {
            assertEquals(Action.NONE, guard.observe(true))
            assertEquals(Action.NONE, guard.observe(false))
        }
    }

    @Test fun refreshesThenHintsThenAsksToRemirror() {
        val guard = BlankFrameGuard()
        assertEquals(Action.NONE, guard.observe(true))
        assertEquals(Action.REFRESH, guard.observe(true))
        assertEquals(Action.NONE, guard.observe(true))
        assertEquals(Action.SHOW_HINT, guard.observe(true))
        assertEquals(Action.SHOW_HINT, guard.observe(true))
        assertEquals(Action.RESTART, guard.observe(true))
        assertEquals(Action.SHOW_HINT, guard.observe(true))
        assertEquals(Action.NONE, guard.observe(false))
    }

    @Test fun successfulRefreshNeverShowsHint() {
        val guard = BlankFrameGuard()
        guard.observe(true)
        assertEquals(Action.REFRESH, guard.observe(true))
        assertEquals(Action.NONE, guard.observe(false))
        assertEquals(Action.NONE, guard.observe(true))
    }

    @Test fun remirrorCanFireAgainAfterPictureReturns() {
        val guard = BlankFrameGuard()
        repeat(5) { guard.observe(true) }
        assertEquals(Action.RESTART, guard.observe(true))
        assertEquals(Action.NONE, guard.observe(false))
        assertEquals(Action.NONE, guard.observe(true))
        assertEquals(Action.REFRESH, guard.observe(true))
    }

    @Test fun anyBrightColorChannelCountsAsVisible() {
        assertTrue(BlankFrameGuard.isDark(0xff000000.toInt()))
        assertTrue(BlankFrameGuard.isDark(0xff080808.toInt()))
        assertFalse(BlankFrameGuard.isDark(0xff090000.toInt()))
        assertFalse(BlankFrameGuard.isDark(0xff000900.toInt()))
        assertFalse(BlankFrameGuard.isDark(0xff000009.toInt()))
    }
}
