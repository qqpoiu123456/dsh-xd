package io.github.jackwener.dsh.core.platform.adb

import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * Wireless debugging is a phone-wide switch that exposes adbd on the LAN. It may be turned on for the
 * user (they tapped 连接/配对) but never *by a tool* behind their back, and 断开 must not be undone by
 * a retry. These are the rules LocalAdb follows; they used to be implicit and wrong.
 */
class AdbWifiPolicyTest {
    @Test fun `a background connect may not turn the switch on unless the user allowed it`() {
        assertFalse(AdbWifiPolicy.backgroundMayEnable(settingOn = false))
        assertTrue(AdbWifiPolicy.backgroundMayEnable(settingOn = true))
    }

    @Test fun `an idle close restores only what DSH turned on`() {
        assertTrue(AdbWifiPolicy.restoreAtIdle(dshTurnedItOn = true))
        // The user's own switch stays theirs: idle DSH never turns wireless debugging off.
        assertFalse(AdbWifiPolicy.restoreAtIdle(dshTurnedItOn = false))
    }

    @Test fun `a disconnected channel is never probed again`() {
        assertFalse(AdbWifiPolicy.mayReconnect(userEnabled = false))
        assertTrue(AdbWifiPolicy.mayReconnect(userEnabled = true))
    }
}
