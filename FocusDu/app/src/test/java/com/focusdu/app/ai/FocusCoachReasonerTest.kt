package com.focusdu.app.ai

import com.focusdu.app.vision.protocol.FusionState
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class FocusCoachReasonerTest {

    @Test
    fun `head down explanation combines personal baseline and body evidence`() {
        val result = FocusCoachReasoner.explain(
            state = FusionState.HEAD_DOWN,
            pitchDeg = 28f,
            yawDeg = 4f,
            forwardDeg = 18f,
            shoulderTiltDeg = 9f,
            baselinePitchDeg = 8f,
            drowsiness = "none",
            eyeOpenRatio = 0.9f,
            offScreenRatio = 0.1f,
            facePresent = true,
            source = FocusCoachReasoner.SOURCE_VISION,
            durationMs = 12_000,
        )

        assertTrue(result.signals.contains(LiveCoachSignal.PITCH_ABOVE_BASELINE))
        assertTrue(result.signals.contains(LiveCoachSignal.FORWARD_LEAN))
        assertTrue(result.signals.contains(LiveCoachSignal.SHOULDER_TILT))
        assertEquals(12_000L, result.durationMs)
    }

    @Test
    fun `imu fallback is explicitly identified`() {
        val result = FocusCoachReasoner.explain(
            state = FusionState.HEAD_DOWN,
            pitchDeg = 25f,
            yawDeg = 0f,
            forwardDeg = 0f,
            shoulderTiltDeg = 0f,
            baselinePitchDeg = 8f,
            drowsiness = "none",
            eyeOpenRatio = 1f,
            offScreenRatio = 0f,
            facePresent = true,
            source = FocusCoachReasoner.SOURCE_IMU,
            durationMs = 5_000,
        )

        assertTrue(result.signals.contains(LiveCoachSignal.IMU_FALLBACK))
        assertTrue(result.signals.contains(LiveCoachSignal.IMU_HEAD_DOWN))
    }

    @Test
    fun `normal state uses a stable baseline explanation`() {
        val result = FocusCoachReasoner.explain(
            state = FusionState.NORMAL,
            pitchDeg = 8f,
            yawDeg = 2f,
            forwardDeg = 3f,
            shoulderTiltDeg = 1f,
            baselinePitchDeg = 8f,
            drowsiness = "none",
            eyeOpenRatio = 0.9f,
            offScreenRatio = 0f,
            facePresent = true,
            source = FocusCoachReasoner.SOURCE_VISION,
            durationMs = 30_000,
        )

        assertEquals(listOf(LiveCoachSignal.BASELINE_STABLE), result.signals)
    }

    @Test
    fun `head down hysteresis does not invent high pitch evidence`() {
        val result = FocusCoachReasoner.explain(
            state = FusionState.HEAD_DOWN,
            pitchDeg = 17f,
            yawDeg = 2f,
            forwardDeg = 5f,
            shoulderTiltDeg = 2f,
            baselinePitchDeg = null,
            drowsiness = "none",
            eyeOpenRatio = 0.9f,
            offScreenRatio = 0f,
            facePresent = true,
            source = FocusCoachReasoner.SOURCE_VISION,
            durationMs = 3_000,
        )

        assertEquals(listOf(LiveCoachSignal.POSTURE_STATE_PERSISTED), result.signals)
    }

    @Test
    fun `forward lean state reports forward evidence`() {
        val result = FocusCoachReasoner.explain(
            state = FusionState.LEANING_FORWARD,
            pitchDeg = 10f,
            yawDeg = 2f,
            forwardDeg = 18f,
            shoulderTiltDeg = 2f,
            baselinePitchDeg = 8f,
            drowsiness = "none",
            eyeOpenRatio = 0.9f,
            offScreenRatio = 0f,
            facePresent = true,
            source = FocusCoachReasoner.SOURCE_VISION,
            durationMs = 3_000,
        )

        assertTrue(result.signals.contains(LiveCoachSignal.FORWARD_LEAN))
    }

    @Test
    fun `shoulder tilt state reports shoulder evidence`() {
        val result = FocusCoachReasoner.explain(
            state = FusionState.SHOULDER_TILT,
            pitchDeg = 10f,
            yawDeg = 2f,
            forwardDeg = 4f,
            shoulderTiltDeg = 9f,
            baselinePitchDeg = 8f,
            drowsiness = "none",
            eyeOpenRatio = 0.9f,
            offScreenRatio = 0f,
            facePresent = true,
            source = FocusCoachReasoner.SOURCE_VISION,
            durationMs = 3_000,
        )

        assertTrue(result.signals.contains(LiveCoachSignal.SHOULDER_TILT))
    }

    @Test
    fun `looking at device state is explicit`() {
        val result = FocusCoachReasoner.explain(
            state = FusionState.LOOKING_AT_DEVICE,
            pitchDeg = 6f,
            yawDeg = 2f,
            forwardDeg = 0f,
            shoulderTiltDeg = 0f,
            baselinePitchDeg = 8f,
            drowsiness = "none",
            eyeOpenRatio = 0.9f,
            offScreenRatio = 0f,
            facePresent = true,
            source = FocusCoachReasoner.SOURCE_VISION,
            durationMs = 2_000,
        )

        assertEquals(listOf(LiveCoachSignal.LOOKING_AT_DEVICE), result.signals)
    }

    @Test
    fun `directional distraction states are explicit`() {
        val left = FocusCoachReasoner.explain(
            state = FusionState.DISTRACTED_LEFT,
            pitchDeg = 8f,
            yawDeg = -25f,
            forwardDeg = 0f,
            shoulderTiltDeg = 0f,
            baselinePitchDeg = 8f,
            drowsiness = "none",
            eyeOpenRatio = 0.9f,
            offScreenRatio = 0.8f,
            facePresent = true,
            source = FocusCoachReasoner.SOURCE_VISION,
            durationMs = 4_000,
        )

        assertEquals(listOf(LiveCoachSignal.LOOKING_LEFT), left.signals)
    }
}
