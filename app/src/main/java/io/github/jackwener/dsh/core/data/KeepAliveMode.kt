package io.github.jackwener.dsh.core.data

/**
 * 引擎常驻 mode (设置 → 关于):
 * - [Off]: 按需启动, 空闲 [io.github.jackwener.dsh.core.engine.EngineKeepAlive.IDLE_MS] 后停.
 * - [Smart]: 最近 30 分钟有对话/任务就保活; 充电时保持已运行的引擎不停, 但不会仅因充电冷启 Node.
 * - [Always]: 原「引擎常驻」, 开机/更新/异常退出后自动拉起, 前台服务 START_STICKY.
 */
enum class KeepAliveMode { Off, Smart, Always }
