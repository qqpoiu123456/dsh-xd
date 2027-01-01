package io.github.jackwener.dsh.core.platform

import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Assert.fail
import org.junit.Test
import java.io.ByteArrayInputStream
import java.io.IOException
import java.io.InputStream

/**
 * A body's size is the other side's choice: these readers must stop at the budget *while* reading,
 * not allocate everything and truncate afterwards (that is what let a faulty gateway OOM the app).
 */
class BoundedIoTest {
    /** Serves [total] bytes and counts how many were actually consumed, so an early stop is visible. */
    private class Counting(total: Int) : InputStream() {
        private val data = ByteArray(total) { 'a'.code.toByte() }
        private var at = 0
        var consumed = 0
            private set

        override fun read(): Int = if (at < data.size) { consumed++; data[at++].toInt() and 0xFF } else -1
        override fun read(b: ByteArray, off: Int, len: Int): Int {
            if (at >= data.size) return -1
            val n = minOf(len, data.size - at)
            System.arraycopy(data, at, b, off, n)
            at += n; consumed += n
            return n
        }
    }

    @Test fun `readBytes returns a body that fits`() {
        val bytes = BoundedIo.readBytes(ByteArrayInputStream("hello".toByteArray()), 16)
        assertArrayEquals("hello".toByteArray(), bytes)
    }

    @Test fun `readBytes refuses a body over the limit without reading all of it`() {
        val stream = Counting(4 shl 20) // 4 MB, limit 64 KB
        val limit = 64 * 1024
        try {
            BoundedIo.readBytes(stream, limit)
            fail("expected TooLarge")
        } catch (e: BoundedIo.TooLarge) {
            assertEquals(limit, e.limit)
        }
        // The old `readBytes().take(limit)` consumed everything; a bounded read stops right past the limit.
        assertTrue("consumed ${stream.consumed}", stream.consumed <= limit + 8192)
    }

    @Test fun `readBytesTruncated keeps the head of a huge error body`() {
        val stream = Counting(1 shl 20)
        val text = BoundedIo.readTextTruncated(stream, 100)
        assertEquals(100, text.length)
        assertTrue(stream.consumed <= 100 + 8192)
    }

    @Test fun `readText decodes utf8`() {
        val text = BoundedIo.readText(ByteArrayInputStream("模型不存在".toByteArray()), 64)
        assertEquals("模型不存在", text)
    }

    @Test fun `a limit of zero still returns empty instead of spinning`() {
        assertEquals(0, BoundedIo.readBytes(ByteArrayInputStream(ByteArray(10)), 0).size)
        assertEquals("", BoundedIo.readTextTruncated(ByteArrayInputStream(ByteArray(10)), 0))
    }
}
