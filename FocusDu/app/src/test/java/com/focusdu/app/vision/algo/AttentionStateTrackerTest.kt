package com.focusdu.app.vision.algo

import org.junit.Assert.assertEquals
import org.junit.Test

class AttentionStateTrackerTest {

    @Test
    fun `normal zone requires one second`() {
        val tracker = AttentionStateTracker()

        assertEquals(
            AttentionState.UNKNOWN,
            tracker.update(0L, 30f, 30f, 3f, 0f, true, true),
        )
        assertEquals(
            AttentionState.NORMAL,
            tracker.update(1_000L, 30f, 30f, 3f, 0f, true, true),
        )
    }

    @Test
    fun `side distraction requires three continuous seconds`() {
        val tracker = AttentionStateTracker()

        assertEquals(
            AttentionState.UNKNOWN,
            tracker.update(0L, 30f, 30f, 3f, 0f, true, true),
        )
        assertEquals(
            AttentionState.NORMAL,
            tracker.update(1_000L, 30f, 30f, 3f, 0f, true, true),
        )
        assertEquals(
            AttentionState.NORMAL,
            tracker.update(2_000L, 50f, 30f, 23f, 0f, true, true),
        )
        assertEquals(
            AttentionState.NORMAL,
            tracker.update(4_999L, 50f, 30f, 23f, 0f, true, true),
        )
        assertEquals(
            AttentionState.DISTRACTED_RIGHT,
            tracker.update(5_000L, 50f, 30f, 23f, 0f, true, true),
        )
    }

    @Test
    fun `device facing wins over side-angle change`() {
        val tracker = AttentionStateTracker()

        assertEquals(
            AttentionState.UNKNOWN,
            tracker.update(0L, 2f, 6f, -30f, -2f, true, true),
        )
        assertEquals(
            AttentionState.LOOKING_AT_DEVICE,
            tracker.update(1_000L, 2f, 6f, -30f, -2f, true, true),
        )
    }

    @Test
    fun `missing baseline cannot produce normal`() {
        val tracker = AttentionStateTracker()

        assertEquals(
            AttentionState.UNKNOWN,
            tracker.update(0L, 0f, 0f, 0f, 0f, true, false),
        )
        assertEquals(
            AttentionState.UNKNOWN,
            tracker.update(5_000L, 0f, 0f, 0f, 0f, true, false),
        )
    }
}
