package io.github.jackwener.dsh.core.engine

import android.app.Service
import io.github.jackwener.dsh.core.data.KeepAliveMode
import io.github.jackwener.dsh.core.extensions.ExtPlugin

/**
 * 引擎常驻 (#52) plus the 关闭 / 智能 / 始终 three-mode policy.
 *
 * With [KeepAliveMode.Always] the engine starts at app start / boot / update, is never stopped for
 * idling, and its foreground service is START_STICKY (so Android re-creates it after a kill).
 * [KeepAliveMode.Smart] keeps an already-running engine alive for [SMART_WINDOW_MS] after the last
 * conversation / task and while the phone is charging, then lets it stop on the usual idle check.
 * Smart services are never START_STICKY: Android must not resurrect Node an hour after the user
 * walked away. [KeepAliveMode.Off] is the original 5-minute on-demand lifecycle.
 */
object EngineKeepAlive {
    /** Broadcast from a re-created (sticky) EngineService to `:main`: start Node in it again. */
    const val ACTION_RESTORE = "io.github.jackwener.dsh.ENGINE_KEEP_ALIVE"
    /** EngineService start intent extra: whether the service is a sticky (Always) one. */
    const val EXTRA_KEEP_ALIVE = "keepAlive"

    const val IDLE_MS = 5 * 60_000L
    const val SMART_WINDOW_MS = 30 * 60_000L

    /** onStartCommand's result: only a sticky (Always) engine asks Android to re-create it. */
    fun startMode(sticky: Boolean): Int = if (sticky) Service.START_STICKY else Service.START_NOT_STICKY

    fun sticky(mode: KeepAliveMode): Boolean = mode == KeepAliveMode.Always

    /** 硬停 (用户手动停止全部运行): only Always brings Node right back; Off/Smart stay stopped until the next prompt. */
    fun shouldRestartAfterManualStop(mode: KeepAliveMode): Boolean = mode == KeepAliveMode.Always

    /** Legacy boolean helper (kept for callers/tests that only distinguish on vs off). */
    fun mayStopWhenIdle(keepAlive: Boolean, running: Boolean, accountBusy: Boolean): Boolean =
        !keepAlive && !running && !accountBusy

    /**
     * Whether the idle timer may stop the engine *right now*.
     * Charging never stops a running Smart engine, but `shouldStartAtAppStart` never cold-starts one for charging.
     */
    fun mayStopWhenIdle(
        mode: KeepAliveMode,
        now: Long,
        lastActiveAt: Long,
        charging: Boolean,
        running: Boolean,
        accountBusy: Boolean,
        holds: Int,
        smartWindowMs: Long = SMART_WINDOW_MS,
    ): Boolean {
        if (running || accountBusy || holds > 0) return false
        return when (mode) {
            KeepAliveMode.Always -> false
            KeepAliveMode.Off -> true
            KeepAliveMode.Smart -> !charging && (lastActiveAt <= 0L || now - lastActiveAt >= smartWindowMs)
        }
    }

    /** When to run the next idle check; null = no idle timer at all (Always). */
    fun nextIdleCheckMs(
        mode: KeepAliveMode,
        now: Long,
        lastActiveAt: Long,
        charging: Boolean,
        idleMs: Long = IDLE_MS,
        smartWindowMs: Long = SMART_WINDOW_MS,
    ): Long? = when (mode) {
        KeepAliveMode.Always -> null
        KeepAliveMode.Off -> idleMs
        KeepAliveMode.Smart -> {
            if (charging) idleMs
            else (lastActiveAt + smartWindowMs - now).coerceIn(1_000L, idleMs)
        }
    }

    /**
     * Whether app start / boot / package update / sticky restore should *start* Node by itself.
     * Always always does; Smart does only when the user did work within the last [SMART_WINDOW_MS]
     * (e.g. the app process was killed while a conversation was active half an hour ago). Charging is
     * not a reason to cold-start Node at boot.
     */
    fun shouldStartAtAppStart(mode: KeepAliveMode, now: Long, lastActiveAt: Long, smartWindowMs: Long = SMART_WINDOW_MS): Boolean = when (mode) {
        KeepAliveMode.Always -> true
        KeepAliveMode.Off -> false
        KeepAliveMode.Smart -> lastActiveAt > 0L && now - lastActiveAt in 0 until smartWindowMs
    }

    /**
     * Whether 设置 → 扩展 suggests turning 引擎常驻 on: it is off, and either a plugin has run a
     * background session before, or an enabled plugin looks like one that works on its own ([BACKGROUND_HINTS]).
     */
    fun suggest(keepAlive: Boolean, backgroundSeen: Boolean, plugins: List<ExtPlugin>): Boolean =
        !keepAlive && (backgroundSeen || plugins.any { it.enabled && looksBackground(it.name) })

    /** A package name hinting at background work (a heartbeat, a scheduler, a chat bot). */
    fun looksBackground(name: String): Boolean {
        val words = name.lowercase().split('@', '/', '-', '_', '.').filter { it.isNotEmpty() }
        return words.any { w -> w in BACKGROUND_HINTS || w.endsWith("bot") }
    }

    private val BACKGROUND_HINTS = setOf("heartbeat", "cron", "scheduler", "schedule", "timer", "qq", "wechat", "weixin",
        "telegram", "feishu", "lark", "dingtalk", "discord", "slack", "onebot", "napcat", "keepalive", "daemon")
}
