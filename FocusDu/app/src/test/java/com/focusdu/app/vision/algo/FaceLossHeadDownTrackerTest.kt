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

    @Test
    fun `X82 脸在读写姿势附近消失不算低头 超过低头的线才算`() {
        val zones = StudyPostureThresholds.zones(
            -10.8f, -2.1f, com.focusdu.app.vision.StudyPosture(28.6f, -4.5f, null, null, 150),
        )
        val tracker = FaceLossHeadDownTracker(
            FaceLossHeadDownTracker.Config(minObservedPitchDeg = zones.faceLossMinPitchDeg),
        )

        // 写作业时脸时有时无：消失前 pitch 只有 40°，还没到下移后的低头线
        tracker.update(0, true, 40f, -2f, true)
        assertFalse(tracker.update(3_000, false, 0f, 0f, true))
        // 已经低过低头线（55°）再消失，身体还在 → 1.5 秒后判低头
        tracker.update(3_100, true, 55f, -2f, true)
        assertFalse(tracker.update(3_600, false, 0f, 0f, true))
        assertFalse(tracker.update(5_000, false, 0f, 0f, true))
        assertTrue(tracker.update(5_100, false, 0f, 0f, true))
    }
}
