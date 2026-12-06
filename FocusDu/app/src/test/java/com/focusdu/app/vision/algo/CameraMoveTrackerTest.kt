package com.focusdu.app.vision.algo

import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class CameraMoveTrackerTest {

    @Test
    fun `movement outside focus or without baseline is ignored`() {
        val tracker = CameraMoveTracker()

        assertFalse(tracker.update(0L, true, inFocus = false, hasBaseline = true))
        assertFalse(tracker.update(2_000L, false, inFocus = false, hasBaseline = true))
        assertFalse(tracker.update(3_000L, true, inFocus = true, hasBaseline = false))
        assertFalse(tracker.update(5_000L, false, inFocus = true, hasBaseline = false))
    }

    @Test
    fun `move emits once after two seconds of stability`() {
        val tracker = CameraMoveTracker()

        assertFalse(tracker.update(0L, isDeviceMoving = true, inFocus = true, hasBaseline = true))
        assertFalse(tracker.update(1_000L, isDeviceMoving = false, inFocus = true, hasBaseline = true))
        assertFalse(tracker.update(2_999L, isDeviceMoving = false, inFocus = true, hasBaseline = true))
        assertTrue(tracker.update(3_000L, isDeviceMoving = false, inFocus = true, hasBaseline = true))
        assertFalse(tracker.update(8_000L, isDeviceMoving = false, inFocus = true, hasBaseline = true))
    }

    @Test
    fun `new movement restarts stabilization window`() {
        val tracker = CameraMoveTracker()

        assertFalse(tracker.update(0L, true, inFocus = true, hasBaseline = true))
        assertFalse(tracker.update(500L, false, inFocus = true, hasBaseline = true))
        assertFalse(tracker.update(1_500L, true, inFocus = true, hasBaseline = true))
        assertFalse(tracker.update(2_000L, false, inFocus = true, hasBaseline = true))
        assertFalse(tracker.update(3_999L, false, inFocus = true, hasBaseline = true))
        assertTrue(tracker.update(4_000L, false, inFocus = true, hasBaseline = true))
    }

    @Test
    fun `reset allows a later movement after recalibration`() {
        val tracker = CameraMoveTracker()

        assertFalse(tracker.update(0L, true, true, true))
        assertFalse(tracker.update(2_000L, false, true, true))
        assertTrue(tracker.update(4_000L, false, true, true))
        tracker.reset()
        assertFalse(tracker.update(10_000L, true, true, true))
        assertFalse(tracker.update(12_000L, false, true, true))
        assertTrue(tracker.update(14_000L, false, true, true))
    }
}
