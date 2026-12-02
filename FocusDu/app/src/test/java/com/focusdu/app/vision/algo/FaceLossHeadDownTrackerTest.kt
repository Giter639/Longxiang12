package com.focusdu.app.vision.algo

import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class FaceLossHeadDownTrackerTest {

    @Test
    fun `face loss with downward head and visible body becomes head down`() {
        val tracker = FaceLossHeadDownTracker()
        tracker.update(0, true, 24f, 4f, true)

        assertFalse(tracker.update(500, false, 0f, 0f, true))
        assertFalse(tracker.update(1_900, false, 0f, 0f, true))
        assertTrue(tracker.update(2_100, false, 0f, 0f, true))
    }

    @Test
    fun `turning away before face loss is not treated as head down`() {
        val tracker = FaceLossHeadDownTracker()
        tracker.update(0, true, 24f, 40f, true)

        assertFalse(tracker.update(2_000, false, 0f, 0f, true))
    }

    @Test
    fun `hidden face without visible body is not treated as head down`() {
        val tracker = FaceLossHeadDownTracker()
        tracker.update(0, true, 24f, 4f, true)

        assertFalse(tracker.update(2_000, false, 0f, 0f, false))
    }

    @Test
    fun `upright face loss is not treated as head down`() {
        val tracker = FaceLossHeadDownTracker()
        tracker.update(0, true, 3f, 0f, true)

        assertFalse(tracker.update(2_000, false, 0f, 0f, true))
    }

    @Test
    fun `body without any prior face is not treated as head down`() {
        val tracker = FaceLossHeadDownTracker()

        assertFalse(tracker.update(2_000, false, 0f, 0f, true))
    }

    @Test
    fun `returning face clears suspected head down`() {
        val tracker = FaceLossHeadDownTracker()
        tracker.update(0, true, 24f, 4f, true)
        assertFalse(tracker.update(500, false, 0f, 0f, true))
        assertTrue(tracker.update(2_000, false, 0f, 0f, true))

        assertFalse(tracker.update(2_100, true, 5f, 0f, true))
        assertFalse(tracker.update(4_000, false, 0f, 0f, true))
    }
}
