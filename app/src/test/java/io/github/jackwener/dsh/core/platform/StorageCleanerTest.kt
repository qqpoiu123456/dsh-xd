package io.github.jackwener.dsh.core.platform

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.File
import java.nio.file.Files

class StorageCleanerTest {
    @get:Rule val tmp = TemporaryFolder()

    @Test fun `deleteTree never follows a symlink out of the tree`() {
        val outside = tmp.newFolder("outside")
        val sentinel = File(outside, "keep.txt").apply { writeText("important data") }
        val root = tmp.newFolder("cache").apply {
            File(this, "inside.txt").writeText("12345678")
            Files.createSymbolicLink(File(this, "link-to-outside").toPath(), outside.toPath())
        }
        assertTrue(NoFollowFiles.sizeBytes(root) < 100L)
        NoFollowFiles.deleteTree(root)
        assertFalse(root.exists())
        assertTrue("outside folder must survive deleting a directory containing a symlink to it", sentinel.exists())
        assertEquals("important data", sentinel.readText())
    }

    @Test fun `log cleanup removes rotated archives and never truncates the live engine log`() {
        val logs = tmp.newFolder("logs")
        File(logs, "engine.log").writeText("live-log-line")
        File(logs, "engine.log.1").writeText("old1")
        File(logs, "engine.log.3").writeText("old3")
        File(logs, "keep.txt").writeText("other")
        StorageCleaner.cleanStaleLogs(logs)
        assertTrue(File(logs, "engine.log").exists())
        assertFalse(File(logs, "engine.log.1").exists())
        assertFalse(File(logs, "engine.log.3").exists())
        assertTrue(File(logs, "keep.txt").exists())
    }

    @Test fun `engine cleanup removes only non-current unpacked folders`() {
        val root = tmp.newFolder("engine")
        File(root, "current-sha").apply { mkdirs(); File(this, "a").writeText("x") }
        File(root, "old-sha").apply { mkdirs(); File(this, "a").writeText("y") }
        File(root, "partial").apply { mkdirs() }
        StorageCleaner.cleanOrphanEngines(root, "current-sha")
        assertTrue(File(root, "current-sha").isDirectory)
        assertFalse(File(root, "old-sha").exists())
        assertFalse(File(root, "partial").exists())
    }

    @Test fun `cache cleanup clears compile cache and only stale staging and tmp entries`() {
        val cache = tmp.newFolder("cache")
        val day = 24L * 3600 * 1000L
        val now = 100L * day
        File(cache, "node-compile-cache").apply { mkdirs(); File(this, "a.cache").writeText("x") }
        val staging = File(cache, "ext-staging").apply { mkdirs() }
        val fresh = File(staging, "fresh-plugin.tgz").apply { writeText("fresh"); setLastModified(now - 1_000L) }
        val stale = File(staging, "old-plugin.tgz").apply { writeText("stale"); setLastModified(now - 2 * day) }
        val tmpDir = File(cache, "tmp").apply { mkdirs() }
        val busyTmp = File(tmpDir, "running.tmp").apply { writeText("in-use"); setLastModified(now - 10_000L) }

        StorageCleaner.cleanCache(cache, now)
        assertTrue(fresh.exists())
        assertFalse(stale.exists())
        assertTrue(busyTmp.exists())
        assertTrue(File(cache, "node-compile-cache").listFiles().isNullOrEmpty())
    }
}
