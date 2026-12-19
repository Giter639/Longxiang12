package com.focusdu.app.vision.algo

import com.focusdu.app.vision.StudyPosture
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

    @Test
    fun `X82 录了读写姿势后写作业的低头角度属于正常区`() {
        // 真机实测：写作业时相对零点 pitch ≈ +40°、yaw ≈ −2°；单点校准的正常区到 12° 就结束
        val singlePoint = AttentionStateTracker()
        repeat(4) {
            singlePoint.update(it * 1_000L, -2f, 30f, -2f, 40f, true, true)
        }
        assertEquals(AttentionState.UNKNOWN, singlePoint.state())

        val zones = StudyPostureThresholds.zones(
            -10.8f, -2.1f, StudyPosture(28.6f, -4.5f, null, null, 150),
        )
        val tracker = AttentionStateTracker(zones.attention)
        assertEquals(AttentionState.UNKNOWN, tracker.update(0L, -2f, 30f, -2f, 40f, true, true))
        assertEquals(AttentionState.NORMAL, tracker.update(1_000L, -2f, 30f, -2f, 40f, true, true))
    }

    @Test
    fun `X82 头偏向读写姿势一侧不算走神 坐直时同样角度仍算走神`() {
        val zones = StudyPostureThresholds.zones(
            -10.8f, -2.1f, StudyPosture(28.2f, -22.1f, null, null, 150),
        )
        val tracker = AttentionStateTracker(zones.attention)

        // 写作业姿势（pitch 39°、yaw −20°）：相对读写姿势的偏航为 0
        assertEquals(AttentionState.UNKNOWN, tracker.update(0L, -20f, 35f, -20f, 39f, true, true))
        assertEquals(AttentionState.NORMAL, tracker.update(1_000L, -20f, 35f, -20f, 39f, true, true))
        // 坐直时同样偏 −20°：没有偏移，3 秒后判走神
        assertEquals(AttentionState.NORMAL, tracker.update(2_000L, -20f, -10f, -20f, 0f, true, true))
        assertEquals(AttentionState.NORMAL, tracker.update(4_999L, -20f, -10f, -20f, 0f, true, true))
        assertEquals(AttentionState.DISTRACTED_LEFT, tracker.update(5_000L, -20f, -10f, -20f, 0f, true, true))
    }
}
