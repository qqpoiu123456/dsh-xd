package io.github.jackwener.dsh.core.capability

import io.github.jackwener.dsh.core.extensions.copyCapped
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.ByteArrayInputStream
import java.io.ByteArrayOutputStream
import java.io.File

class ShotEvictionAndStageTest {
    @get:Rule val tmp = TemporaryFolder()

    @Test fun `eviction keeps newest sessions and never evicts protected ones`() {
        val entries = listOf(
            ShotStore.EvictionEntry("old", 100, lastModified = 1, protected = false),
            ShotStore.EvictionEntry("mid", 100, lastModified = 2, protected = false),
            ShotStore.EvictionEntry("new", 100, lastModified = 3, protected = false),
            ShotStore.EvictionEntry("running-old", 100, lastModified = 0, protected = true),
        )
        // keepSessions = 2 total (1 slot used by protected + 1 newest unprotected); 4 * 100 = 400 > maxBytes 250.
        val evict = ShotStore.selectEvictions(entries, keepSessions = 2, maxBytes = 250)
        assertEquals(setOf("old", "mid"), evict)
    }

    @Test fun `byte cap evicts oldest until under budget`() {
        val entries = (1..5).map { ShotStore.EvictionEntry("s$it", 100, lastModified = it.toLong(), protected = false) }
        assertEquals(setOf("s1", "s2", "s3"), ShotStore.selectEvictions(entries, keepSessions = 30, maxBytes = 220))
    }

    @Test fun `prune deletes whole session directories on disk`() {
        val root = tmp.newFolder("shots")
        repeat(4) { i ->
            val d = File(root, "s$i").apply { mkdirs() }
            val f = File(d, "a.png").apply { writeBytes(ByteArray(1024)) }
            f.setLastModified(1000L + i)
            d.setLastModified(1000L + i)
        }
        val freed = ShotStore.prune(root, keepSessions = 2, maxBytes = 10_000L, protectedIds = setOf("s0"))
        assertEquals(2 * 1024L, freed)
        assertTrue(File(root, "s0").exists()) // protected even though oldest
        assertTrue(File(root, "s3").exists()) // newest
        assertFalse(File(root, "s1").exists())
        assertFalse(File(root, "s2").exists())
    }

    @Test fun `copyCapped copies exactly the limit and refuses one byte more`() {
        val out = ByteArrayOutputStream()
        val n = copyCapped(ByteArrayInputStream(ByteArray(100)), out, 100)
        assertEquals(100L, n)
        assertEquals(100, out.size())

        val thrown = runCatching { copyCapped(ByteArrayInputStream(ByteArray(101)), ByteArrayOutputStream(), 100) }.exceptionOrNull()
        assertTrue(thrown is java.io.IOException)
    }
}
