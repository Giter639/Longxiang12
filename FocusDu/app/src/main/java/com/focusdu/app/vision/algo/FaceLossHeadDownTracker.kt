package com.focusdu.app.vision.algo

import kotlin.math.abs

/**
 * Detects a likely head-down posture when the face disappears but the body remains visible.
 *
 * Looking down far enough can hide the whole face while the shoulders are still tracked by
 * PoseLandmarker. This fallback must stay off when the user turns away or leaves the desk.
 */
class FaceLossHeadDownTracker(config: Config = Config()) {
    data class Config(
        val confirmMs: Long = 1_500L,
        val minObservedPitchDeg: Float = 8f,
        val maxObservedYawDeg: Float = 25f,
    )

    private companion object {
        const val UNSET = -1L
    }

    private val cfg = config
    private var hasSeenFace = false
    private var lastPitchDeg = 0f
    private var lastYawDeg = 0f
    private var absentSinceMs = UNSET

    fun update(
        tsMs: Long,
        facePresent: Boolean,
        pitchDeg: Float,
        yawDeg: Float,
        bodyVisible: Boolean,
    ): Boolean {
        if (facePresent) {
            hasSeenFace = true
            lastPitchDeg = pitchDeg
            lastYawDeg = yawDeg
            absentSinceMs = UNSET
            return false
        }

        val downwardBeforeLoss = lastPitchDeg >= cfg.minObservedPitchDeg
        val notTurnedAway = abs(lastYawDeg) <= cfg.maxObservedYawDeg
        if (!hasSeenFace || !bodyVisible || !downwardBeforeLoss || !notTurnedAway) {
            absentSinceMs = UNSET
            return false
        }

        if (absentSinceMs == UNSET) absentSinceMs = tsMs
        return tsMs - absentSinceMs >= cfg.confirmMs
    }

    fun reset() {
        hasSeenFace = false
        lastPitchDeg = 0f
        lastYawDeg = 0f
        absentSinceMs = UNSET
    }
}
