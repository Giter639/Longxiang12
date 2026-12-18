package com.focusdu.app.vision

import com.focusdu.app.core.FakeMonotonicClock
import com.focusdu.app.vision.protocol.FusionState
import com.focusdu.app.vision.protocol.PoseDiagnosticStatus
import com.focusdu.app.vision.protocol.PoseDiagnostics
import com.focusdu.app.vision.protocol.PoseKeyPoint
import com.focusdu.app.vision.protocol.PoseKeyPointState
import com.focusdu.app.vision.protocol.VisionObject
import com.focusdu.app.vision.protocol.VisionSample
import com.focusdu.app.vision.protocol.UnknownReason
import kotlinx.coroutines.test.advanceTimeBy
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * X18 验收的自动化锚点：断流 3s 内提示「检测中断」不白屏；新状态防抖上屏。
 */
class StateStreamDebouncerTest {

    private fun sample(
        state: FusionState,
        conf: Float = 0.95f,
        ts: Long = 0L,
        postureEvent: String = "none",
        postureEvents: List<String> = emptyList(),
        postureConfidence: Float = 0f,
        eyeSignalValid: Boolean = false,
        mouthSignalValid: Boolean = false,
        poseFps: Float = 0f,
        poseBackend: String = "full",
        poseQuality: String = "partial",
        poseDiagnostics: PoseDiagnostics = PoseDiagnostics(),
        objects: List<VisionObject> = emptyList(),
        objectDetectorAvailable: Boolean = false,
        phoneRiskEvidence: Boolean = false,
        relativePitch: Float = 8f,
        relativeYaw: Float = 3f,
        baselinePitch: Float? = null,
        baselineYaw: Float? = null,
        baselineCalibrated: Boolean = false,
        attentionState: String = "unknown",
        upperBodyForward: Float = 0f,
        upperBodySide: Float = 0f,
        upperBodyVectorAngle: Float = 0f,
        upperBodyShoulderTilt: Float = 0f,
        upperBodyForwardValid: Boolean = false,
        upperBodyShoulderTiltValid: Boolean = false,
        unknownReason: UnknownReason? = null,
    ) = VisionSample(
        tsMs = ts, seq = 0, facePresent = true, conf = conf,
        faceScale = 0.3f, headPitchDeg = 8f, headYawDeg = 3f, headForwardDeg = 4f,
        relativeHeadPitchDeg = relativePitch, relativeHeadYawDeg = relativeYaw,
        baselineHeadPitchDeg = baselinePitch, baselineHeadYawDeg = baselineYaw,
        baselineCalibrated = baselineCalibrated,
        attentionState = attentionState,
        upperBodyForwardDeg = upperBodyForward,
        upperBodySideDeg = upperBodySide,
        upperBodyVectorAngleDeg = upperBodyVectorAngle,
        upperBodyShoulderTiltDeg = upperBodyShoulderTilt,
        upperBodyForwardValid = upperBodyForwardValid,
        upperBodyShoulderTiltValid = upperBodyShoulderTiltValid,
        unknownReason = unknownReason,
        shoulderTiltDeg = 2f, eyeOpenRatio = 0.9f, blinkRatePerMin = 16f, mouthOpenRatio = 0.05f,
        lumFace = 128f, lumDesktop = 96f, lumBackground = 110f, overexposureRatio = 0.02f,
        leftRightDelta = 12f, lightClass = "normal", atDesk = true, offScreenRatio = 0f,
        headStability = 0.9f, distanceBand = "normal", postureEvent = postureEvent,
        postureEvents = postureEvents,
        drowsiness = "none",
        state = state,
        postureConfidence = postureConfidence,
        eyeSignalValid = eyeSignalValid,
        mouthSignalValid = mouthSignalValid,
        poseFps = poseFps,
        poseBackend = poseBackend,
        poseQuality = poseQuality,
        poseDiagnostics = poseDiagnostics,
        objects = objects,
        objectDetectorAvailable = objectDetectorAvailable,
        phoneRiskEvidence = phoneRiskEvidence,
    )

    @Test
    fun `断流3秒内提示检测中断`() = runTest {
        val clock = FakeMonotonicClock(1_000L)
        val d = StateStreamDebouncer(backgroundScope, clock)

        d.onSample(sample(FusionState.NORMAL))
        runCurrent()
        assertEquals(FusionState.NORMAL, (d.ui.value as StateStreamDebouncer.UiState.Live).state)

        // 之后无任何样本 → 3s 内进入中断态（不白屏，保留最后状态）
        advanceTimeBy(3_000)
        runCurrent()
        val interrupted = d.ui.value as StateStreamDebouncer.UiState.Interrupted
        assertEquals(FusionState.NORMAL, interrupted.lastState)

        // 恢复供流 → 回到 Live
        d.onSample(sample(FusionState.HEAD_DOWN, ts = 4_100L))
        runCurrent()
        assertTrue(d.ui.value is StateStreamDebouncer.UiState.Live)
    }

    @Test
    fun `新状态需持续达到确认窗才上屏`() = runTest {
        val clock = FakeMonotonicClock(1_000L)
        val d = StateStreamDebouncer(backgroundScope, clock)

        d.onSample(sample(FusionState.NORMAL, ts = 1_000L))
        runCurrent()
        assertEquals(FusionState.NORMAL, (d.ui.value as StateStreamDebouncer.UiState.Live).state)

        // 新状态首次出现（1500ms 处）：确认窗内保持旧态
        clock.advance(500L)
        d.onSample(sample(FusionState.HEAD_DOWN, ts = 1_500L))
        runCurrent()
        assertEquals(FusionState.NORMAL, (d.ui.value as StateStreamDebouncer.UiState.Live).state)

        // 连续样本流：下一个样本在 2500ms 到达（距首次出现累计 1000ms ≥ 800ms 确认窗）→ 切换
        clock.advance(1_000L)
        d.onSample(sample(FusionState.HEAD_DOWN, ts = 2_500L))
        runCurrent()
        assertEquals(FusionState.HEAD_DOWN, (d.ui.value as StateStreamDebouncer.UiState.Live).state)
    }

    @Test
    fun `低置信度样本不驱动界面`() = runTest {
        val clock = FakeMonotonicClock(1_000L)
        val d = StateStreamDebouncer(backgroundScope, clock)
        d.onSample(sample(FusionState.NEAR, conf = 0.3f))
        runCurrent()
        assertEquals(StateStreamDebouncer.UiState.Idle, d.ui.value)
    }

    @Test
    fun `同状态持续更新不改变状态起始时间`() = runTest {
        val clock = FakeMonotonicClock(1_000L)
        val d = StateStreamDebouncer(backgroundScope, clock)
        d.onSample(sample(FusionState.NEAR, ts = 1_000L))
        runCurrent()
        val first = d.ui.value as StateStreamDebouncer.UiState.Live
        clock.advance(2_000L)
        d.onSample(sample(FusionState.NEAR, ts = 3_000L))
        runCurrent()
        val second = d.ui.value as StateStreamDebouncer.UiState.Live
        assertEquals(first.sinceMs, second.sinceMs)
        assertTrue(second.updatedAtMs > first.updatedAtMs)
    }

    @Test
    fun `posture debug telemetry reaches live ui state`() = runTest {
        val clock = FakeMonotonicClock(1_000L)
        val d = StateStreamDebouncer(backgroundScope, clock)
        d.onSample(
            sample(
                FusionState.HEAD_DOWN,
                postureEvent = "headDown",
                postureEvents = listOf("headDown", "leaningForward"),
                postureConfidence = 0.82f,
                eyeSignalValid = true,
                mouthSignalValid = true,
                poseFps = 3.9f,
            ),
        )
        runCurrent()

        val live = d.ui.value as StateStreamDebouncer.UiState.Live
        assertEquals("headDown", live.postureEvent)
        assertEquals(listOf("headDown", "leaningForward"), live.postureEvents)
        assertEquals(0.82f, live.postureConfidence, 0.001f)
        assertTrue(live.eyeSignalValid)
        assertTrue(live.mouthSignalValid)
        assertEquals(3.9f, live.poseFps, 0.001f)
    }

    @Test
    fun `scene detector telemetry reaches live ui state`() = runTest {
        val clock = FakeMonotonicClock(1_000L)
        val d = StateStreamDebouncer(backgroundScope, clock)
        val phone = VisionObject(
            label = "cell phone",
            score = 0.81f,
            left = 0.2f,
            top = 0.3f,
            right = 0.4f,
            bottom = 0.5f,
            atMs = 1_000L,
        )

        d.onSample(
            sample(
                FusionState.HEAD_DOWN,
                poseBackend = "lite",
                poseQuality = "full",
                objects = listOf(phone),
                objectDetectorAvailable = true,
                phoneRiskEvidence = true,
            ),
        )
        runCurrent()

        val live = d.ui.value as StateStreamDebouncer.UiState.Live
        assertEquals("lite", live.poseBackend)
        assertEquals("full", live.poseQuality)
        assertEquals(listOf(phone), live.objects)
        assertTrue(live.objectDetectorAvailable)
        assertTrue(live.phoneRiskEvidence)
    }

    @Test
    fun `pose diagnostics reach live ui state`() = runTest {
        val clock = FakeMonotonicClock(1_000L)
        val d = StateStreamDebouncer(backgroundScope, clock)
        val diagnostics = PoseDiagnostics(
            status = PoseDiagnosticStatus.PERSON_DETECTED,
            keyPoints = listOf(
                PoseKeyPointState(PoseKeyPoint.RIGHT_SHOULDER, 0.2f, available = false),
            ),
        )

        d.onSample(sample(FusionState.NORMAL, poseDiagnostics = diagnostics))
        runCurrent()

        val live = d.ui.value as StateStreamDebouncer.UiState.Live
        assertEquals(diagnostics, live.poseDiagnostics)
        assertEquals(
            listOf(PoseKeyPoint.RIGHT_SHOULDER),
            live.poseDiagnostics.missingPoints.map { it.keyPoint },
        )
    }

    @Test
    fun `relative head angles and baseline reach live ui state`() = runTest {
        val clock = FakeMonotonicClock(1_000L)
        val d = StateStreamDebouncer(backgroundScope, clock)
        d.onSample(
            sample(
                FusionState.DISTRACTED_RIGHT,
                relativePitch = 4f,
                relativeYaw = 21f,
                baselinePitch = 8f,
                baselineYaw = 32f,
                baselineCalibrated = true,
                attentionState = "distracted_right",
                upperBodyForward = 16f,
                upperBodySide = 2f,
                upperBodyVectorAngle = 16.1f,
                upperBodyShoulderTilt = -9f,
                upperBodyForwardValid = true,
                upperBodyShoulderTiltValid = true,
            ),
        )
        runCurrent()

        val live = d.ui.value as StateStreamDebouncer.UiState.Live
        assertEquals(8f, live.headPitchDeg, 0.001f)
        assertEquals(3f, live.headYawDeg, 0.001f)
        assertEquals(4f, live.relativeHeadPitchDeg, 0.001f)
        assertEquals(21f, live.relativeHeadYawDeg, 0.001f)
        assertEquals(8f, live.baselineHeadPitchDeg!!, 0.001f)
        assertEquals(32f, live.baselineHeadYawDeg!!, 0.001f)
        assertTrue(live.baselineCalibrated)
        assertEquals("distracted_right", live.attentionState)
        assertEquals(16f, live.upperBodyForwardDeg, 0.001f)
        assertEquals(2f, live.upperBodySideDeg, 0.001f)
        assertEquals(-9f, live.upperBodyShoulderTiltDeg, 0.001f)
        assertTrue(live.upperBodyForwardValid)
        assertTrue(live.upperBodyShoulderTiltValid)
    }

    @Test
    fun `shoulder tilt validity is independent from forward lean validity`() = runTest {
        val clock = FakeMonotonicClock(1_000L)
        val d = StateStreamDebouncer(backgroundScope, clock)

        d.onSample(
            sample(
                FusionState.SHOULDER_TILT,
                upperBodyForwardValid = false,
                upperBodyShoulderTiltValid = true,
                upperBodyShoulderTilt = 8f,
            ),
        )
        runCurrent()

        val live = d.ui.value as StateStreamDebouncer.UiState.Live
        assertTrue(live.upperBodyShoulderTiltValid)
        assertEquals(false, live.upperBodyForwardValid)
        assertEquals(8f, live.upperBodyShoulderTiltDeg, 0.001f)
    }

    @Test
    fun `unknown reason reaches live ui state`() = runTest {
        val clock = FakeMonotonicClock(1_000L)
        val d = StateStreamDebouncer(backgroundScope, clock)
        d.onSample(
            sample(
                FusionState.UNKNOWN,
                attentionState = "unknown",
                unknownReason = UnknownReason.FACE_OCCLUDED,
            ),
        )
        runCurrent()

        val live = d.ui.value as StateStreamDebouncer.UiState.Live
        assertEquals(UnknownReason.FACE_OCCLUDED, live.unknownReason)
        assertEquals("未知", live.stateLabel)
    }
}
