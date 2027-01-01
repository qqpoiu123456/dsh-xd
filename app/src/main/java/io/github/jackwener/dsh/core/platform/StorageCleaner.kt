package io.github.jackwener.dsh.core.platform

import android.content.Context
import io.github.jackwener.dsh.core.capability.ShotStore
import java.io.File
import java.nio.file.Files

/**
 * Per-category storage figures for 设置 → 关于 → 存储, plus one safe "清理过期缓存" action.
 *
 * Deliberately conservative:
 *  - never touches an active engine folder, the current log Node is writing, a conversation's recent
 *    screenshots, or staged files younger than 24 h (an install sheet could still be open on them);
 *  - never follows symlinks (NoFollowFiles);
 *  - reports freed bytes from actual deletions rather than a guessed estimate.
 */
object StorageCleaner {
    data class Snapshot(val shots: Long, val engine: Long, val logs: Long, val cache: Long) {
        val total: Long get() = shots + engine + logs + cache
    }

    data class CleanReport(val freedBytes: Long, val after: Snapshot)

    fun currentEngineSha(context: Context): String? =
        io.github.jackwener.dsh.core.engine.EngineInstaller.currentSha(context)

    fun snapshot(context: Context): Snapshot = Snapshot(
        shots = NoFollowFiles.sizeBytes(File(context.filesDir, "shots")),
        engine = NoFollowFiles.sizeBytes(File(context.filesDir, "engine")),
        logs = NoFollowFiles.sizeBytes(File(context.filesDir, "logs")),
        cache = NoFollowFiles.sizeBytes(context.cacheDir),
    )

    fun cleanNow(
        context: Context,
        protectedShotIds: Set<String> = emptySet(),
        currentEngineSha: String? = currentEngineSha(context),
        now: Long = System.currentTimeMillis(),
        stagingMaxAgeMs: Long = STALE_AGE_MS,
        tmpMaxAgeMs: Long = STALE_AGE_MS,
    ): CleanReport {
        val before = snapshot(context)
        ShotStore.prune(context, protectedIds = protectedShotIds)
        cleanStaleLogs(File(context.filesDir, "logs"))
        cleanOrphanEngines(File(context.filesDir, "engine"), currentEngineSha)
        cleanCache(context.cacheDir, now, stagingMaxAgeMs, tmpMaxAgeMs)
        val after = snapshot(context)
        return CleanReport((before.total - after.total).coerceAtLeast(0L), after)
    }

    fun cleanStaleLogs(logsDir: File): Long {
        var freed = 0L
        logsDir.listFiles { f -> Regex("""^engine\.log\.\d+$""").matches(f.name) }.orEmpty().forEach { f ->
            freed += NoFollowFiles.deleteTree(f)
        }
        return freed
    }

    /** Removes unpacked engine builds other than the current asset's sha (or half-unpacked folders without it). */
    fun cleanOrphanEngines(engineRoot: File, currentSha: String?): Long {
        var freed = 0L
        engineRoot.listFiles { f -> Files.isDirectory(f.toPath(), java.nio.file.LinkOption.NOFOLLOW_LINKS) }.orEmpty()
            .filter { it.name != currentSha }
            .forEach { freed += NoFollowFiles.deleteTree(it) }
        return freed
    }

    fun cleanCache(
        cacheDir: File,
        now: Long,
        stagingMaxAgeMs: Long = STALE_AGE_MS,
        tmpMaxAgeMs: Long = STALE_AGE_MS,
    ): Long {
        var freed = 0L
        // V8 code cache: regenerable in full, safe to clear (files are keyed and rewritten lazily).
        freed += NoFollowFiles.clearChildren(File(cacheDir, "node-compile-cache"))
        // Ext staging / TMPDIR / shared-image hand-offs: only entries old enough that no live flow uses them.
        listOf("ext-staging" to stagingMaxAgeMs, "tmp" to tmpMaxAgeMs, "shared-images" to STALE_AGE_MS, "update" to STALE_AGE_MS).forEach { (name, ageMs) ->
            val d = File(cacheDir, name)
            d.listFiles()?.filter { now - it.lastModified() >= ageMs }.orEmpty().forEach { old ->
                freed += NoFollowFiles.deleteTree(old)
            }
        }
        return freed
    }

    fun cleanStaging(cacheDir: File, now: Long, maxAgeMs: Long = STALE_AGE_MS): Long {
        var freed = 0L
        File(cacheDir, "ext-staging").listFiles()?.filter { now - it.lastModified() >= maxAgeMs }.orEmpty().forEach { f ->
            freed += NoFollowFiles.deleteTree(f)
        }
        return freed
    }

    const val STALE_AGE_MS = 24L * 60L * 60L * 1000L
}
