package io.github.rhythmcache.dioxamine.adb.builtin.misc

import org.junit.Assert.assertEquals
import org.junit.Test

class MiscStayAwakeTest {
    @Test
    fun snapshotKeepsPreviousTimeoutAndStayOn() {
        val snapshot = MiscStayAwake.snapshotFromRead("30000\n3\n")
        assertEquals("30000", snapshot.screenOffTimeout)
        assertEquals("3", snapshot.stayOnWhilePluggedIn)
        assertEquals(
            "settings put system screen_off_timeout 30000; svc power stayon false; settings put global stay_on_while_plugged_in 3",
            MiscStayAwake.restoreCommand(snapshot),
        )
    }

    @Test
    fun snapshotFallsBackWhenAlreadyForcedOrMissing() {
        val snapshot = MiscStayAwake.snapshotFromRead("2147483647\nnull\n")
        assertEquals(MiscStayAwake.DEFAULT_TIMEOUT_MS, snapshot.screenOffTimeout)
        assertEquals("0", snapshot.stayOnWhilePluggedIn)
    }

    @Test
    fun restoreNeverLeavesTheMaximumTimeout() {
        val command = MiscStayAwake.restoreCommand(
            MiscStayAwakeSnapshot(MiscStayAwake.MAX_TIMEOUT_MS, "7"),
        )
        assertEquals(
            "settings put system screen_off_timeout 60000; svc power stayon false; settings put global stay_on_while_plugged_in 7",
            command,
        )
    }
}
