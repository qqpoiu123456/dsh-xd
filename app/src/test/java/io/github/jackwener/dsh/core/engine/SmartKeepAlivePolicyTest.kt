package io.github.jackwener.dsh.core.engine

import android.app.Service
import io.github.jackwener.dsh.core.data.KeepAliveMode
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * Smart keep-alive must not become "Always with extra steps" (e.g. a sticky service or charging that
 * restarts Node after it stopped), and it must stop once the 30-minute activity window has passed.
 */
class SmartKeepAlivePolicyTest {
    private val now = 10_000_000L
    private val window = EngineKeepAlive.SMART_WINDOW_MS

    @Test fun `only Always is sticky`() {
        assertTrue(EngineKeepAlive.sticky(KeepAliveMode.Always))
        assertFalse(EngineKeepAlive.sticky(KeepAliveMode.Smart))
        assertFalse(EngineKeepAlive.sticky(KeepAliveMode.Off))
        assertEquals(Service.START_NOT_STICKY, EngineKeepAlive.startMode(false))
        assertEquals(Service.START_STICKY, EngineKeepAlive.startMode(true))
    }

    @Test fun `smart keeps a running engine inside the window and stops after it`() {
        val recent = now - 10 * 60_000L
        assertFalse(EngineKeepAlive.mayStopWhenIdle(KeepAliveMode.Smart, now, recent, false, false, false, 0))
        // Inside the window the check is scheduled right at the window's end (not 5 more minutes later).
        // Checks run at most every IDLE_MS (5 min) so activity/charging changes are noticed; closer to window end
        // the remaining window is what is used.
        assertEquals(EngineKeepAlive.IDLE_MS, EngineKeepAlive.nextIdleCheckMs(KeepAliveMode.Smart, now, recent, false))
        assertEquals(3 * 60_000L, EngineKeepAlive.nextIdleCheckMs(KeepAliveMode.Smart, now, now - 27 * 60_000L, false))

        val stale = now - window - 1
        assertTrue(EngineKeepAlive.mayStopWhenIdle(KeepAliveMode.Smart, now, stale, false, false, false, 0))
        assertEquals(1_000L, EngineKeepAlive.nextIdleCheckMs(KeepAliveMode.Smart, now, stale, false))
    }

    @Test fun `charging holds an already-running engine but never cold-starts it`() {
        val stale = now - 5 * window
        assertFalse(EngineKeepAlive.mayStopWhenIdle(KeepAliveMode.Smart, now, stale, charging = true, running = false, accountBusy = false, holds = 0))
        assertEquals(EngineKeepAlive.IDLE_MS, EngineKeepAlive.nextIdleCheckMs(KeepAliveMode.Smart, now, stale, charging = true))
        assertFalse(EngineKeepAlive.shouldStartAtAppStart(KeepAliveMode.Smart, now, lastActiveAt = 0L))
    }

    @Test fun `running work, account login and holds are never stopped by any idle timer`() {
        val stale = now - 10 * window
        assertFalse(EngineKeepAlive.mayStopWhenIdle(KeepAliveMode.Off, now, stale, false, running = true, accountBusy = false, holds = 0))
        assertFalse(EngineKeepAlive.mayStopWhenIdle(KeepAliveMode.Off, now, stale, false, running = false, accountBusy = true, holds = 0))
        // Hold bug in the old timer: hold() cancelled idleJob, but a timer already running past delay used to check holds only once.
        assertFalse(EngineKeepAlive.mayStopWhenIdle(KeepAliveMode.Off, now, stale, false, running = false, accountBusy = false, holds = 1))
        assertFalse(EngineKeepAlive.mayStopWhenIdle(KeepAliveMode.Smart, now, stale, false, running = false, accountBusy = false, holds = 1))
    }

    @Test fun `app start policy distinguishes Always Smart and Off`() {
        assertTrue(EngineKeepAlive.shouldStartAtAppStart(KeepAliveMode.Always, now, 0L))
        assertFalse(EngineKeepAlive.shouldStartAtAppStart(KeepAliveMode.Off, now, now - 1000))
        assertTrue(EngineKeepAlive.shouldStartAtAppStart(KeepAliveMode.Smart, now, now - 5 * 60_000L))
        assertFalse(EngineKeepAlive.shouldStartAtAppStart(KeepAliveMode.Smart, now, now - window - 1))
        assertNull(EngineKeepAlive.nextIdleCheckMs(KeepAliveMode.Always, now, now, false))
        assertEquals(EngineKeepAlive.IDLE_MS, EngineKeepAlive.nextIdleCheckMs(KeepAliveMode.Off, now, now - 1000, false))
    }

    @Test fun `manual hard stop never auto-restarts except in Always mode`() {
        assertTrue(EngineKeepAlive.shouldRestartAfterManualStop(KeepAliveMode.Always))
        assertFalse(EngineKeepAlive.shouldRestartAfterManualStop(KeepAliveMode.Smart))
        assertFalse(EngineKeepAlive.shouldRestartAfterManualStop(KeepAliveMode.Off))
    }
}
