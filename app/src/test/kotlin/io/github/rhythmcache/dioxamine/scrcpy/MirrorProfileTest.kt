package io.github.rhythmcache.dioxamine.scrcpy

import android.content.pm.ActivityInfo
import kotlinx.serialization.encodeToString
import org.junit.Assert.*
import org.junit.Test

class MirrorProfileTest {
    private val first = MirrorProfile("手机", "usb:123", ScrcpyConfig(), "123")
    private val second = MirrorProfile(
        "Office", "tls:10.0.0.5:37115",
        ScrcpyConfig(maxFps = 30, audioEnabled = true, turnScreenOff = true, autoKeyboard = false)
    )

    @Test fun moveItemReordersAndIgnoresInvalidIndexes() {
        val phones = listOf("a", "b", "c")
        assertEquals(listOf("b", "a", "c"), phones.moveItem(0, 1))
        assertEquals(listOf("c", "a", "b"), phones.moveItem(2, 0))
        assertEquals(phones, phones.moveItem(1, 1))
        assertEquals(phones, phones.moveItem(-1, 0))
        assertEquals(phones, phones.moveItem(0, 3))
    }

    @Test fun profilesKeepIndependentSettingsAndOrder() {
        val profiles = listOf(first, second)
        val restored = mirrorJson.decodeFromString<List<MirrorProfile>>(mirrorJson.encodeToString(profiles))
        assertEquals(profiles, restored)
        val edited = first.copy(name = "Home", deviceId = "usb:abc")
        assertEquals(listOf(edited, second), restored.replaceProfile(first.deviceId, edited))
        assertEquals(profiles, listOf(first).replaceProfile(null, second))
    }

    @Test(expected = IllegalArgumentException::class)
    fun editingCannotOverwriteAnotherPhone() {
        listOf(first, second).replaceProfile(first.deviceId, second)
    }

    @Test fun reconnectRequiresSavedDeviceAndIdentity() {
        assertTrue(second.matches(second.deviceId, "new"))
        val bound = second.copy(uniqueId = "new")
        assertFalse(bound.matches(second.deviceId, "another"))
        assertFalse(bound.matches(second.deviceId, null))
        assertFalse(bound.matches(first.deviceId, "new"))
        assertTrue(bound.matches(second.deviceId, "new"))
    }

    @Test fun reconnectPreservesTransportAndPort() {
        assertNull(NetworkTarget.parse(first.deviceId))
        assertEquals(NetworkTarget("10.0.0.5", 37115, true), NetworkTarget.parse(second.deviceId))
        for (id in listOf("host:5555", "tls:host:1234", "2001:db8::1:5555")) {
            assertEquals(id, NetworkTarget.parse(id)?.id)
        }
        for (bad in listOf(":5555", "host", "host:0", "host:65536", "host:abc", "a b:80", "host:5555:5555")) {
            assertNull(bad, NetworkTarget.parse(bad))
        }
    }

    @Test fun backgroundDropWaitsForResumeAndLateFailureRestartsOnlyOnce() {
        val recovery = MirrorRecovery()
        assertEquals(MirrorRecovery.Action.DEFER, recovery.failure(foreground = false, now = 1000))
        recovery.resumedLiveSession(2000)
        assertEquals(MirrorRecovery.Action.RESTART, recovery.failure(foreground = true, now = 2100))
        assertEquals(MirrorRecovery.Action.RESTART, recovery.failure(foreground = true, now = 2200))
        assertEquals(MirrorRecovery.Action.REPORT, recovery.failure(foreground = true, now = 2300))
        recovery.resumedLiveSession(3000)
        assertEquals(MirrorRecovery.Action.REPORT, recovery.failure(foreground = true, now = 9000))
    }

    @Test fun midSessionRestartBudgetClearsAfterSuccessfulConnect() {
        val recovery = MirrorRecovery()
        assertEquals(MirrorRecovery.Action.RESTART, recovery.failure(foreground = true, now = 1000))
        assertEquals(MirrorRecovery.Action.REPORT, recovery.failure(foreground = true, now = 1100))
        recovery.clearBudget()
        assertEquals(MirrorRecovery.Action.RESTART, recovery.failure(foreground = true, now = 1200))
    }

    @Test fun passwordTypesIgnoreFlagsButExcludeOrdinaryEditors() {
        listOf(0x81, 0x91, 0xe1, 0x12, 0x80081).forEach { assertTrue(isPasswordEditor(it)) }
        listOf(0, 1, 2, 0x21, 0x80001).forEach { assertFalse(isPasswordEditor(it)) }
    }

    @Test fun keyboardDoesNotReopenAfterDismissalUntilFocusLeavesPassword() {
        val keyboard = PasswordKeyboard()
        assertTrue(keyboard.update(EditorStatus.parse("81"), manual = false, automatic = false))
        assertTrue(keyboard.update(EditorStatus(), manual = false, automatic = true))
        assertFalse(keyboard.update(EditorStatus.parse("81"), manual = false, automatic = false))
        assertFalse(keyboard.update(EditorStatus.parse("1"), manual = false, automatic = false))
        assertTrue(keyboard.update(EditorStatus.parse("12"), manual = false, automatic = false))
        assertFalse(keyboard.update(EditorStatus.parse("0"), manual = false, automatic = true))
        assertFalse(keyboard.update(EditorStatus.parse("81"), manual = true, automatic = false))
    }

    @Test fun landscapeOnStartDefaultsOffAndRoundTrips() {
        assertFalse(ScrcpyConfig().landscapeOnStart)
        assertFalse(mirrorJson.decodeFromString<ScrcpyConfig>("{}").landscapeOnStart)
        assertTrue(mirrorJson.decodeFromString<ScrcpyConfig>("""{"landscapeOnStart":true}""").landscapeOnStart)
        assertEquals(ActivityInfo.SCREEN_ORIENTATION_SENSOR_LANDSCAPE, controlOrientation(landscape = true))
        assertEquals(ActivityInfo.SCREEN_ORIENTATION_SENSOR_PORTRAIT, controlOrientation(landscape = false))
    }

    @Test fun assistanceDefaultsOnAndRespectsSavedOptOut() {
        assertTrue(mirrorJson.decodeFromString<ScrcpyConfig>("{}").autoKeyboard)
        assertFalse(mirrorJson.decodeFromString<ScrcpyConfig>("""{"autoKeyboard":false}""").autoKeyboard)
        assertTrue(mirrorJson.decodeFromString<ScrcpyConfig>("{}").autoHideSecureKeyboard)
        assertFalse(mirrorJson.decodeFromString<ScrcpyConfig>("""{"autoHideSecureKeyboard":false}""").autoHideSecureKeyboard)
    }

    @Test fun onlyPositiveSecureServiceStatusIdentifiesASecureKeyboard() {
        assertEquals(EditorStatus(true, 0), EditorStatus.parse("shown\r\n0\r\n"))
        assertEquals(EditorStatus(false, 0x80081), EditorStatus.parse("hidden\n80081"))
        assertEquals(EditorStatus(null, 0x12), EditorStatus.parse("12\n"))
        for (invalid in listOf("", "unknown", "Permission denied", "not shown")) {
            assertEquals(EditorStatus(), EditorStatus.parse(invalid))
        }
    }

    @Test fun secureKeyboardWithoutEditorMetadataKeepsLocalInputAfterRemoteDismissal() {
        val keyboard = PasswordKeyboard()
        val shown = EditorStatus.parse("shown")
        val hidden = EditorStatus.parse("hidden")
        assertFalse(keyboard.update(hidden, manual = false, automatic = false))
        assertFalse(keyboard.update(shown, manual = false, automatic = false))
        assertTrue(keyboard.onRemoteHideSent(manual = false))
        assertTrue(keyboard.update(shown, manual = false, automatic = true))
        assertTrue(keyboard.update(hidden, manual = false, automatic = true))
        assertFalse(keyboard.update(hidden, manual = false, automatic = false))
        assertFalse(keyboard.update(shown, manual = false, automatic = false))
        assertFalse(keyboard.update(shown, manual = false, automatic = false))
        assertFalse(keyboard.update(EditorStatus(), manual = false, automatic = false))
        assertFalse(keyboard.update(shown, manual = false, automatic = false))
        assertFalse(keyboard.update(EditorStatus.parse("hidden\n1"), manual = false, automatic = true))
    }

    @Test fun confirmedSwitchReopensDismissedKeyboardAndToleratesOneEmptyEditor() {
        val keyboard = PasswordKeyboard()
        val shown = EditorStatus.parse("shown")
        val empty = EditorStatus.parse("hidden\n0")
        assertFalse(keyboard.update(shown, manual = false, automatic = false))
        assertFalse(keyboard.update(shown, manual = false, automatic = false))
        assertTrue(keyboard.onRemoteHideSent(manual = false))
        assertTrue(keyboard.update(shown, manual = false, automatic = true))
        assertTrue(keyboard.update(empty, manual = false, automatic = true))
        assertFalse(keyboard.update(empty, manual = false, automatic = true))
    }

    @Test fun confirmedSwitchRespectsManualKeyboardAndSubsequentDismissal() {
        val keyboard = PasswordKeyboard()
        assertFalse(keyboard.onRemoteHideSent(manual = true))
        assertTrue(keyboard.onRemoteHideSent(manual = false))
        assertFalse(keyboard.update(EditorStatus.parse("hidden\n0"), manual = false, automatic = false))
    }

    @Test fun openKeyboardStaysOpenWhenTheSecureKeyboardReturns() {
        val keyboard = PasswordKeyboard()
        val shown = EditorStatus.parse("shown")
        val password = EditorStatus.parse("hidden\n81")
        val unknown = EditorStatus.parse("hidden")
        assertTrue(keyboard.onRemoteHideSent(manual = false))
        assertTrue(keyboard.update(shown, manual = false, automatic = true))
        assertTrue(keyboard.update(password, manual = false, automatic = true))
        assertTrue(keyboard.update(unknown, manual = false, automatic = true))
        assertTrue(keyboard.update(shown, manual = false, automatic = true))
        assertTrue(keyboard.update(password, manual = false, automatic = true))
        assertFalse(keyboard.update(shown, manual = false, automatic = false))
    }

    @Test fun secureBackWaitsUntilTheHardwareKeyboardExists() {
        assertFalse(shouldSendSecureBack(keyboardReady = false, secureVisible = true))
        assertFalse(shouldSendSecureBack(keyboardReady = false, secureVisible = false))
        assertFalse(shouldSendSecureBack(keyboardReady = false, secureVisible = null))
        assertFalse(shouldSendSecureBack(keyboardReady = true, secureVisible = false))
        assertFalse(shouldSendSecureBack(keyboardReady = true, secureVisible = null))
        assertTrue(shouldSendSecureBack(keyboardReady = true, secureVisible = true))
    }

    @Test fun secureKeyboardDismissesOnceThenOffersAFallback() {
        val dismiss = SecureKeyboardDismiss()
        assertEquals(SecureKeyboardDismiss.Action.NONE, dismiss.observe(false))
        assertEquals(SecureKeyboardDismiss.Action.HIDE, dismiss.observe(true))
        assertEquals(SecureKeyboardDismiss.Action.NONE, dismiss.observe(true))
        assertEquals(SecureKeyboardDismiss.Action.NONE, dismiss.observe(true))
        assertEquals(SecureKeyboardDismiss.Action.FALLBACK, dismiss.observe(true))
        assertEquals(SecureKeyboardDismiss.Action.FALLBACK, dismiss.observe(true))
        assertEquals(SecureKeyboardDismiss.Action.NONE, dismiss.observe(false))
        assertEquals(SecureKeyboardDismiss.Action.FALLBACK, dismiss.observe(true))
    }

    @Test fun uncertainSecureStatusRetriesOnceBeforeTheFallback() {
        val dismiss = SecureKeyboardDismiss()
        assertEquals(SecureKeyboardDismiss.Action.HIDE, dismiss.observe(true))
        assertFalse(dismiss.declined())
        assertEquals(SecureKeyboardDismiss.Action.HIDE, dismiss.observe(true))
        assertTrue(dismiss.declined())
        assertEquals(SecureKeyboardDismiss.Action.FALLBACK, dismiss.observe(true))
    }
}
