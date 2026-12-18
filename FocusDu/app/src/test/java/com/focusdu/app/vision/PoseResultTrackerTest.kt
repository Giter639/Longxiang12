package com.focusdu.app.vision

import com.focusdu.app.vision.protocol.PoseDiagnosticStatus
import com.focusdu.app.vision.protocol.PoseDiagnostics
import com.focusdu.app.vision.protocol.PoseKeyPoint
import com.focusdu.app.vision.protocol.PoseKeyPointState
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class PoseResultTrackerTest {

    @Test
    fun `无 Pose 回调时显示暂无新结果`() {
        val resolved = PoseResultTracker<String>().resolve(
            nowMs = 1_000L,
            allowHold = true,
            sceneHasPerson = false,
        )

        assertEquals(PoseDiagnosticStatus.NO_RESULT, resolved.diagnostics.status)
        assertTrue(resolved.candidates.isEmpty())
        assertFalse(resolved.usingHeldCandidates)
    }

    @Test
    fun `Pose 新鲜度按结果到达时间计算一秒`() {
        val tracker = PoseResultTracker<String>()
        tracker.onPoseResult(1_000L, detected(), listOf("body"))

        val fresh = tracker.resolve(1_900L, allowHold = true, sceneHasPerson = true)
        assertEquals(listOf("body"), fresh.candidates)
        assertEquals(PoseDiagnosticStatus.PERSON_DETECTED, fresh.diagnostics.status)

        val stale = tracker.resolve(2_001L, allowHold = true, sceneHasPerson = true)
        assertTrue(stale.candidates.isEmpty())
        assertEquals(PoseDiagnosticStatus.NO_RESULT, stale.diagnostics.status)
    }

    @Test
    fun `单帧空结果在八百毫秒内沿用上一帧`() {
        val tracker = PoseResultTracker<String>()
        tracker.onPoseResult(1_000L, detected(), listOf("body"))
        tracker.onPoseResult(1_250L, empty(), emptyList())

        val holding = tracker.resolve(1_700L, allowHold = true, sceneHasPerson = true)
        assertEquals(listOf("body"), holding.candidates)
        assertEquals(PoseDiagnosticStatus.HOLDING_LAST, holding.diagnostics.status)
        assertTrue(holding.usingHeldCandidates)
        assertTrue(holding.diagnostics.keyPoints.isNotEmpty())

        val expired = tracker.resolve(1_801L, allowHold = true, sceneHasPerson = true)
        assertTrue(expired.candidates.isEmpty())
        assertEquals(PoseDiagnosticStatus.NO_PERSON, expired.diagnostics.status)
    }

    @Test
    fun `没有其他人体证据时提示画面未检测到人体`() {
        val tracker = PoseResultTracker<String>()
        tracker.onPoseResult(1_000L, empty(), emptyList())

        val resolved = tracker.resolve(1_100L, allowHold = true, sceneHasPerson = false)

        assertEquals(PoseDiagnosticStatus.SCENE_NO_PERSON, resolved.diagnostics.status)
    }

    @Test
    fun `其他模型看到人时提示 Pose 持续未检出人体`() {
        val tracker = PoseResultTracker<String>()
        tracker.onPoseResult(1_000L, empty(), emptyList())

        val resolved = tracker.resolve(1_100L, allowHold = true, sceneHasPerson = true)

        assertEquals(PoseDiagnosticStatus.NO_PERSON, resolved.diagnostics.status)
    }

    @Test
    fun `校准阶段禁用缓存`() {
        val tracker = PoseResultTracker<String>()
        tracker.onPoseResult(1_000L, detected(), listOf("body"))
        tracker.onPoseResult(1_250L, empty(), emptyList())

        val resolved = tracker.resolve(1_400L, allowHold = false, sceneHasPerson = true)

        assertTrue(resolved.candidates.isEmpty())
        assertEquals(PoseDiagnosticStatus.NO_PERSON, resolved.diagnostics.status)
    }

    @Test
    fun `当前检测到人但身体几何不足时保留当前缺失点并短时沿用上一帧几何`() {
        val tracker = PoseResultTracker<String>()
        tracker.onPoseResult(1_000L, detected(), listOf("body"))
        val partial = detected(PoseKeyPoint.LEFT_SHOULDER, PoseKeyPoint.RIGHT_SHOULDER)
        tracker.onPoseResult(1_250L, partial, emptyList())

        val resolved = tracker.resolve(1_400L, allowHold = true, sceneHasPerson = true)

        assertEquals(partial, resolved.diagnostics)
        assertEquals(listOf("body"), resolved.candidates)
        assertTrue(resolved.usingHeldCandidates)
    }

    private fun detected(vararg missing: PoseKeyPoint) = PoseDiagnostics(
        status = PoseDiagnosticStatus.PERSON_DETECTED,
        keyPoints = PoseKeyPoint.entries.map { keyPoint ->
            val absent = keyPoint in missing
            PoseKeyPointState(
                keyPoint = keyPoint,
                confidence = if (absent) 0.2f else 0.9f,
                available = !absent,
            )
        },
    )

    private fun empty() = PoseDiagnostics(status = PoseDiagnosticStatus.NO_PERSON)
}
