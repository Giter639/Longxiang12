package com.focusdu.app.ai

import com.focusdu.app.vision.algo.DistanceMonitor
import com.focusdu.app.vision.algo.DrowsinessGrader
import com.focusdu.app.vision.protocol.FusionState

enum class LiveCoachSignal {
    PITCH_ABOVE_BASELINE,
    HEAD_PITCH_HIGH,
    FORWARD_LEAN,
    SHOULDER_TILT,
    DISTANCE_NEAR,
    EYES_CLOSING,
    DROWSINESS_LEVEL,
    LOOKING_AWAY,
    LOOKING_LEFT,
    LOOKING_RIGHT,
    LOOKING_AT_DEVICE,
    UNKNOWN_STATE,
    FACE_NOT_VISIBLE,
    PASTING,
    IMU_FALLBACK,
    IMU_HEAD_DOWN,
    IMU_AWAY,
    IMU_STABLE,
    BASELINE_STABLE,
    POSTURE_STATE_PERSISTED,
}

data class LiveCoachExplanation(
    val state: FusionState,
    val signals: List<LiveCoachSignal>,
    val durationMs: Long,
    val source: String,
)

/** Deterministic, explainable evidence selection for P07. No network or LLM is involved here. */
object FocusCoachReasoner {

    const val SOURCE_VISION = "vision"
    const val SOURCE_IMU = "imu"

    fun explain(
        state: FusionState,
        pitchDeg: Float,
        yawDeg: Float,
        forwardDeg: Float,
        shoulderTiltDeg: Float,
        baselinePitchDeg: Float?,
        drowsiness: String,
        eyeOpenRatio: Float,
        offScreenRatio: Float,
        facePresent: Boolean,
        source: String,
        durationMs: Long,
    ): LiveCoachExplanation {
        val signals = mutableListOf<LiveCoachSignal>()
        val imu = source == SOURCE_IMU
        if (imu) signals += LiveCoachSignal.IMU_FALLBACK

        when (state) {
            FusionState.NORMAL -> signals += if (imu) {
                LiveCoachSignal.IMU_STABLE
            } else {
                LiveCoachSignal.BASELINE_STABLE
            }

            FusionState.NEAR -> signals += LiveCoachSignal.DISTANCE_NEAR
            FusionState.DROWSY -> {
                if (eyeOpenRatio <= 0.45f) signals += LiveCoachSignal.EYES_CLOSING
                if (drowsiness != DrowsinessGrader.LEVEL_NONE) {
                    signals += LiveCoachSignal.DROWSINESS_LEVEL
                }
            }

            FusionState.HEAD_DOWN -> {
                if (imu) {
                    signals += LiveCoachSignal.IMU_HEAD_DOWN
                } else {
                    val aboveBaseline = baselinePitchDeg != null && pitchDeg >= baselinePitchDeg + PITCH_BASELINE_DELTA_DEG
                    when {
                        aboveBaseline -> signals += LiveCoachSignal.PITCH_ABOVE_BASELINE
                        pitchDeg >= HEAD_PITCH_HIGH_DEG -> signals += LiveCoachSignal.HEAD_PITCH_HIGH
                    }
                    if (forwardDeg >= FORWARD_LEAN_DEG) signals += LiveCoachSignal.FORWARD_LEAN
                    if (shoulderTiltDeg >= SHOULDER_TILT_DEG) signals += LiveCoachSignal.SHOULDER_TILT
                }
            }

            FusionState.LEANING_FORWARD -> {
                if (forwardDeg >= FORWARD_LEAN_DEG) signals += LiveCoachSignal.FORWARD_LEAN
            }

            FusionState.SHOULDER_TILT -> {
                if (shoulderTiltDeg >= SHOULDER_TILT_DEG) signals += LiveCoachSignal.SHOULDER_TILT
            }

            FusionState.LOOKING_AT_DEVICE -> signals += LiveCoachSignal.LOOKING_AT_DEVICE
            FusionState.DISTRACTED_LEFT -> signals += LiveCoachSignal.LOOKING_LEFT
            FusionState.DISTRACTED_RIGHT -> signals += LiveCoachSignal.LOOKING_RIGHT

            FusionState.AWAY -> signals += if (imu) {
                LiveCoachSignal.IMU_AWAY
            } else {
                LiveCoachSignal.FACE_NOT_VISIBLE
            }

            FusionState.PASTING -> signals += LiveCoachSignal.PASTING

            FusionState.UNKNOWN -> {
                if (!facePresent) signals += LiveCoachSignal.FACE_NOT_VISIBLE
                else signals += LiveCoachSignal.UNKNOWN_STATE
            }
        }

        if (state in setOf(
                FusionState.HEAD_DOWN,
                FusionState.LEANING_FORWARD,
                FusionState.SHOULDER_TILT,
            ) && !imu && signals.isEmpty()
        ) {
            signals += LiveCoachSignal.POSTURE_STATE_PERSISTED
        }

        return LiveCoachExplanation(
            state = state,
            signals = signals.distinct().take(MAX_SIGNALS),
            durationMs = durationMs.coerceAtLeast(0L),
            source = source,
        )
    }

    private const val PITCH_BASELINE_DELTA_DEG = 6f
    private const val HEAD_PITCH_HIGH_DEG = 20f
    private const val FORWARD_LEAN_DEG = 15f
    private const val SHOULDER_TILT_DEG = 8f
    private const val MAX_SIGNALS = 4
}
