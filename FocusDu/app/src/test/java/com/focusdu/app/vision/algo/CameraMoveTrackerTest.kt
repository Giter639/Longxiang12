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
    fun `movement right after focus starts is ignored`() {
        val tracker = CameraMoveTracker()

        // 开始专注后的 5 秒宽限期内，晃动不算机位移动（点「开始」必然碰了手机）
        assertFalse(tracker.update(0L, true, inFocus = true, hasBaseline = true))
        assertFalse(tracker.update(2_000L, true, inFocus = true, hasBaseline = true))
        assertFalse(tracker.update(4_999L, true, inFocus = true, hasBaseline = true))
        assertFalse(tracker.update(5_000L, false, inFocus = true, hasBaseline = true))
        assertFalse(tracker.update(60_000L, false, inFocus = true, hasBaseline = true))
    }

    @Test
    fun `move emits once after two seconds of stability`() {
        val tracker = CameraMoveTracker()

        assertFalse(tracker.update(0L, false, inFocus = true, hasBaseline = true))
        assertFalse(tracker.update(6_000L, true, inFocus = true, hasBaseline = true))
        assertFalse(tracker.update(6_500L, false, inFocus = true, hasBaseline = true))
        assertFalse(tracker.update(8_499L, false, inFocus = true, hasBaseline = true))
        assertTrue(tracker.update(8_500L, false, inFocus = true, hasBaseline = true))
        assertFalse(tracker.update(12_000L, false, inFocus = true, hasBaseline = true))
    }

    @Test
    fun `new movement restarts stabilization window`() {
        val tracker = CameraMoveTracker()

        assertFalse(tracker.update(0L, false, inFocus = true, hasBaseline = true))
        assertFalse(tracker.update(6_000L, true, inFocus = true, hasBaseline = true))
        assertFalse(tracker.update(6_500L, false, inFocus = true, hasBaseline = true))
        assertFalse(tracker.update(7_000L, true, inFocus = true, hasBaseline = true))
        assertFalse(tracker.update(7_500L, false, inFocus = true, hasBaseline = true))
        assertFalse(tracker.update(9_499L, false, inFocus = true, hasBaseline = true))
        assertTrue(tracker.update(9_500L, false, inFocus = true, hasBaseline = true))
    }

    @Test
    fun `reset allows a later movement after recalibration and restarts the grace`() {
        val tracker = CameraMoveTracker()

        assertFalse(tracker.update(0L, false, true, true))
        assertFalse(tracker.update(6_000L, true, true, true))
        assertFalse(tracker.update(6_500L, false, true, true))
        assertTrue(tracker.update(8_500L, false, true, true))
        tracker.reset()
        // 重新校准又碰了手机：宽限期重新开始，紧接着的晃动不算
        assertFalse(tracker.update(12_000L, false, true, true))
        assertFalse(tracker.update(12_500L, true, true, true))
        assertFalse(tracker.update(20_000L, true, true, true))
        assertFalse(tracker.update(20_500L, false, true, true))
        assertTrue(tracker.update(22_500L, false, true, true))
    }
}
