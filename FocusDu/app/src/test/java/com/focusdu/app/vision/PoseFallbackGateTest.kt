package com.focusdu.app.vision

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class PoseFallbackGateTest {

    @Test
    fun `long pause resets warmup and resumed first frame cannot trigger fallback`() {
        val gate = PoseFallbackGate(
            warmupMs = 15_000L,
            minFps = 2f,
            sessionGapMs = 1_500L,
            windowMs = 5_000L,
        )
        var ts = 0L
        repeat(80) {
            gate.record(ts)
            ts += 250L
        }

        val resumedFirst = gate.record(ts + 20_000L)
        assertTrue(resumedFirst.sessionReset)
        assertEquals(0f, resumedFirst.fps, 0.001f)
        assertFalse(resumedFirst.fallbackEligible)

        val resumedSecond = gate.record(ts + 20_250L)
        assertFalse(resumedSecond.sessionReset)
        assertFalse(resumedSecond.fallbackEligible)
        assertTrue(resumedSecond.fps > 3f)
    }

    @Test
    fun `continuous low pose rate falls back only after current session warmup`() {
        val gate = PoseFallbackGate(
            warmupMs = 15_000L,
            minFps = 2f,
            sessionGapMs = 1_500L,
            windowMs = 5_000L,
        )

        gate.record(0L)
        for (second in 1..14) {
            assertFalse(gate.record(second * 1_000L).fallbackEligible)
        }
        val decision = gate.record(15_000L)

        assertFalse(decision.sessionReset)
        assertTrue(decision.fallbackEligible)
        assertEquals(1f, decision.fps, 0.1f)
    }

    @Test
    fun `explicit reset discards previous timestamps`() {
        val gate = PoseFallbackGate(warmupMs = 15_000L)
        gate.record(0L)
        gate.record(250L)

        gate.reset()
        val firstAfterReset = gate.record(30_000L)

        assertEquals(0f, firstAfterReset.fps, 0.001f)
        assertFalse(firstAfterReset.fallbackEligible)
    }
}
