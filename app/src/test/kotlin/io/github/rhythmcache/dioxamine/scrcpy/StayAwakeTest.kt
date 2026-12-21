package io.github.rhythmcache.dioxamine.scrcpy

import org.junit.Assert.*
import org.junit.Test

class StayAwakeTest {

    @Test
    fun parseStayOnValue_treatsNullAndBlankAsZero() {
        assertEquals("0", StayAwakeCommands.parseStayOnValue(""))
        assertEquals("0", StayAwakeCommands.parseStayOnValue("null"))
        assertEquals("0", StayAwakeCommands.parseStayOnValue("NULL\n"))
        assertEquals("7", StayAwakeCommands.parseStayOnValue("7"))
        assertEquals("3", StayAwakeCommands.parseStayOnValue("3\nextra"))
    }

    @Test
    fun snapshotAndRestore_preservePreviousSetting() {
        val snapshot = StayAwakeCommands.snapshotFromRead("3")
        assertEquals("3", snapshot.stayOnWhilePluggedIn)
        assertEquals(
            "svc power stayon false; settings put global stay_on_while_plugged_in 3",
            StayAwakeCommands.restoreCommand(snapshot)
        )
    }

    @Test
    fun restoreCommand_defaultsMissingValueToZero() {
        val snapshot = StayAwakeSnapshot("null")
        assertEquals(
            "svc power stayon false; settings put global stay_on_while_plugged_in 0",
            StayAwakeCommands.restoreCommand(snapshot)
        )
    }

    @Test
    fun shouldApply_onlyForDisplayLikeVideo() {
        assertTrue(StayAwakeCommands.shouldApply(ScrcpyConfig()))
        assertTrue(StayAwakeCommands.shouldApply(ScrcpyConfig(videoSource = "virtual")))
        assertFalse(StayAwakeCommands.shouldApply(ScrcpyConfig(stayAwake = false)))
        assertFalse(StayAwakeCommands.shouldApply(ScrcpyConfig(videoSource = "camera")))
        assertFalse(
            StayAwakeCommands.shouldApply(
                ScrcpyConfig(videoEnabled = false, audioEnabled = true, stayAwake = true)
            )
        )
    }
}
