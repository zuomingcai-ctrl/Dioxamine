package io.github.rhythmcache.dioxamine.adb.builtin.packagemanager

import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class PackageLaunchTest {
    @Test
    fun acceptsNormalPackageNames() {
        assertTrue(isSafePackageName("com.android.settings"))
        assertTrue(isSafePackageName("com.google.android.youtube.tv"))
    }

    @Test
    fun rejectsUnsafePackageNames() {
        assertFalse(isSafePackageName("com.android.settings; reboot"))
        assertFalse(isSafePackageName("../pkg"))
        assertFalse(isSafePackageName("settings"))
    }

    @Test
    fun launchCommandPrefersLeanbackThenLauncher() {
        val command = launchAppCommand("com.example.tv")
        assertTrue(command.contains("LEANBACK_LAUNCHER"))
        assertTrue(command.contains("android.intent.category.LAUNCHER"))
        assertTrue(command.contains("com.example.tv"))
    }

    @Test
    fun detectsLaunchSuccessAndFailure() {
        assertTrue(launchAppSucceeded("Starting: Intent { cmp=com.example/.Main }"))
        assertTrue(launchAppSucceeded("Events injected: 1"))
        assertFalse(launchAppSucceeded("Error: Activity not started"))
        assertFalse(launchAppSucceeded("** No activities found to run, monkey aborted."))
    }
}
