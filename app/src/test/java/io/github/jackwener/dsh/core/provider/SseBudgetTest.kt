package io.github.jackwener.dsh.core.provider

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * 测试 must not hang on a server that streams forever: every `data:` frame resets the socket read
 * timeout, so a chat-completions endpoint that keeps sending keep-alives (or junk) would block the
 * verification until the app is killed. The probe now stops on its own budget.
 */
class SseBudgetTest {
    private val junk = """data: {"id":"x","choices":[{"index":0,"delta":{"role":"assistant"}}]}"""

    @Test fun `an endless stream stops at the frame budget`() {
        val endless = generateSequence { junk }
        val failure = readProbeAnswer(endless, SseBudget(maxFrames = 50))
        assertTrue("expected a server failure, got $failure", failure is VerifyFailure.Server)
        assertTrue((failure as VerifyFailure.Server).message.contains("without a usable answer"))
    }

    @Test fun `a stream of huge frames stops at the byte budget`() {
        val big = "data: {\"pad\":\"" + "a".repeat(4096) + "\"}"
        var served = 0
        val endless = generateSequence { served++; big }
        val failure = readProbeAnswer(endless, SseBudget(maxBytes = 64 * 1024, maxFrames = 1_000_000))
        assertTrue(failure is VerifyFailure.Server)
        // 64 KB budget with 4 KB lines: a few dozen lines, nowhere near 1M.
        assertTrue("served $served", served < 100)
    }

    @Test fun `an endless stream stops at the time budget`() {
        var clock = 0L
        val endless = generateSequence { junk }
        // Every call to now() advances 1 second, so the 45 s default budget is reached quickly.
        val failure = readProbeAnswer(endless, SseBudget(now = { clock += 1_000_000_000; clock }))
        assertTrue(failure is VerifyFailure.Server)
    }

    @Test fun `a tool call arriving before the budget still passes`() {
        val lines = sequenceOf(
            junk,
            """data: {"choices":[{"index":0,"delta":{"tool_calls":[{"index":0,"id":"c1","function":{"name":"${PROBE_TOOL}","arguments":"{}"}}]}}]}""",
        ) + generateSequence { junk }
        assertNull(readProbeAnswer(lines, SseBudget(maxFrames = 100)))
    }

    @Test fun `the last text is reported when the stream just ends`() {
        assertEquals(VerifyFailure.NoToolCall("pong"),
            readProbeAnswer(sequenceOf("""data: {"choices":[{"delta":{"content":"pong"}}]}"""), SseBudget()))
    }

    @Test fun `budgets are enforced, not just recorded`() {
        val b = SseBudget(maxBytes = 10, maxFrames = 2, maxMs = 5)
        assertTrue(SseBudget.exceeded(b, 11, 1, 0))
        assertTrue(SseBudget.exceeded(b, 1, 3, 0))
        assertTrue(SseBudget.exceeded(b, 1, 1, 6_000_000))
        assertTrue(!SseBudget.exceeded(b, 10, 2, 5_000_000))
    }
}
