package io.github.rhythmcache.dioxamine.adb.builtin.misc

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class RadioStateTest {
    @Test fun wifiTreatsAirplaneOverrideSeparately() {
        assertFalse(isRadioEnabled("wifi_on", "0"))
        assertTrue(isRadioEnabled("wifi_on", "1"))
        assertTrue(isRadioEnabled("wifi_on", "2"))
        assertFalse(isRadioEnabled("wifi_on", "3"))
        assertTrue(isRadioEnabled("wifi_on", "null"))
    }

    @Test fun bluetoothAndAirplaneUseExplicitOnValues() {
        assertFalse(isRadioEnabled("bluetooth_on", "0"))
        assertTrue(isRadioEnabled("bluetooth_on", "1"))
        assertTrue(isRadioEnabled("bluetooth_on", "2"))
        assertFalse(isRadioEnabled("bluetooth_on", "null"))
        assertFalse(isRadioEnabled("airplane_mode_on", "0"))
        assertTrue(isRadioEnabled("airplane_mode_on", "1\n"))
    }

    @Test fun bluetoothDumpPrefersTheEnabledFlag() {
        assertEquals(false, isBluetoothAdapterOn("enabled: false\nstate: ON"))
        assertEquals(true, isBluetoothAdapterOn("  enabled: true"))
        assertEquals(true, isBluetoothAdapterOn("state: ON"))
        assertEquals(false, isBluetoothAdapterOn("state: OFF"))
        assertEquals(true, isBluetoothAdapterOn("state: 12"))
        assertEquals(false, isBluetoothAdapterOn("state: 10"))
        assertEquals(true, isBluetoothAdapterOn("state: BLE_ON"))
        assertNull(isBluetoothAdapterOn("no adapter here"))
    }

    @Test fun radiosRunAsTheForegroundUserFirst() {
        val commands = listOf(
            cmdAsCurrentUser("wifi set-wifi-enabled enabled", "svc wifi enable"),
            cmdAsCurrentUser("phone data disable", "svc data disable"),
            bluetoothShell("enable"),
            cmdAsCurrentUser("connectivity airplane-mode enable", "cmd connectivity airplane-mode enable"),
        )
        commands.forEach { command ->
            assertTrue(command.contains("am get-current-user"))
            assertTrue(command.contains("cmd -u \"\$user\""))
            assertFalse(command.contains("\${'$'}"))
        }
    }

    @Test fun unsetMobileDataStaysOn() {
        assertTrue(isRadioEnabled("mobile_data", "null"))
        assertTrue(isRadioEnabled("mobile_data", "1"))
        assertFalse(isRadioEnabled("mobile_data", "0"))
    }
}
