package io.github.jackwener.dsh.core.engine

import org.junit.Assert.assertEquals
import org.junit.Test

class NodeMemoryPolicyTest {
    private val gb = 1024L * 1024L * 1024L

    @Test fun `auto tiers match phone RAM`() {
        assertEquals(384, NodeMemoryPolicy.autoMb(3L * gb, lowRamDevice = false))
        // A "4 GB" phone usually reports ~3.5 GB to Linux.
        assertEquals(384, NodeMemoryPolicy.autoMb(3700L * 1024L * 1024L, lowRamDevice = false))
        assertEquals(512, NodeMemoryPolicy.autoMb(6L * gb, lowRamDevice = false))
        assertEquals(512, NodeMemoryPolicy.autoMb(4L * gb + 1, lowRamDevice = false))
        assertEquals(768, NodeMemoryPolicy.autoMb(8L * gb, lowRamDevice = false))
        assertEquals(768, NodeMemoryPolicy.autoMb(16L * gb, lowRamDevice = false))
        assertEquals(384, NodeMemoryPolicy.autoMb(8L * gb, lowRamDevice = true))
    }

    @Test fun `unknown RAM falls back to the middle tier not the largest`() {
        assertEquals(512, NodeMemoryPolicy.autoMb(0L, false))
        assertEquals(512, NodeMemoryPolicy.autoMb(-1L, false))
    }

    @Test fun `manual override only accepts the three tiers`() {
        assertEquals(768, NodeMemoryPolicy.resolveMb(3L * gb, false, 768))
        assertEquals(384, NodeMemoryPolicy.resolveMb(16L * gb, false, 384))
        assertEquals(512, NodeMemoryPolicy.resolveMb(6L * gb, false, 4096))
    }

    @Test fun `explicit user max-old-space-size in engine options wins over the tier`() {
        assertEquals(1024, NodeMemoryPolicy.effectiveMb("--no-maglev --max-old-space-size=1024", 384))
        // The last flag is what mergeNodeOptions leaves in effect.
        assertEquals(1536, NodeMemoryPolicy.effectiveMb("--max-old-space-size=1024 --max-old-space-size=1536", 384))
        assertEquals(384, NodeMemoryPolicy.effectiveMb("--no-turbofan", 384))
        assertEquals(384, NodeMemoryPolicy.effectiveMb("--max-old-space-size=99999999999", 384))
    }
}
