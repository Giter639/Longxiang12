package com.focusdu.app.vision.algo

import kotlin.math.abs

enum class AttentionState {
    NORMAL,
    LOOKING_AT_DEVICE,
    DISTRACTED_LEFT,
    DISTRACTED_RIGHT,
    UNKNOWN,
}

/**
 * Hysteretic attention classifier based on calibrated head orientation.
 *
 * "NORMAL" means the head is in the personal working zone. "LOOKING_AT_DEVICE" means the
 * head is aligned with the screen/camera of the phone running this app. It is head-facing,
 * not iris-level gaze estimation.
 */
class AttentionStateTracker(
    private val config: Config = Config(),
) {
    data class Config(
        val normalYawAbsDeg: Float = 12f,
        val normalYawExitDeg: Float = 15f,
        val normalPitchMinDeg: Float = -8f,
        val normalPitchMaxDeg: Float = 12f,
        val deviceYawOffsetDeg: Float = 0f,
        val deviceYawToleranceDeg: Float = 10f,
        val devicePitchOffsetDeg: Float = 6f,
        val devicePitchToleranceDeg: Float = 14f,
        val distractionYawAbsDeg: Float = 20f,
        val distractionConfirmMs: Long = 3_000L,
        val normalConfirmMs: Long = 1_000L,
        val deviceConfirmMs: Long = 1_000L,
        val positiveYawMeansRight: Boolean = true,
    )

    private var current = AttentionState.UNKNOWN
    private var pending: AttentionState? = null
    private var pendingSinceMs = 0L

    fun state(): AttentionState = current

    fun reset() {
        current = AttentionState.UNKNOWN
        pending = null
        pendingSinceMs = 0L
    }

    fun update(
        tsMs: Long,
        rawYawDeg: Float,
        rawPitchDeg: Float,
        relativeYawDeg: Float,
        relativePitchDeg: Float,
        facePresent: Boolean,
        baselineCalibrated: Boolean,
    ): AttentionState {
        if (!facePresent || !baselineCalibrated) {
            reset()
            return current
        }
        val deviceFacing = abs(rawYawDeg - config.deviceYawOffsetDeg) <=
            config.deviceYawToleranceDeg &&
            abs(rawPitchDeg - config.devicePitchOffsetDeg) <=
            config.devicePitchToleranceDeg
        val side = when {
            relativeYawDeg >= config.distractionYawAbsDeg ->
                if (config.positiveYawMeansRight) AttentionState.DISTRACTED_RIGHT
                else AttentionState.DISTRACTED_LEFT

            relativeYawDeg <= -config.distractionYawAbsDeg ->
                if (config.positiveYawMeansRight) AttentionState.DISTRACTED_LEFT
                else AttentionState.DISTRACTED_RIGHT

            else -> null
        }
        val inNormalZone = abs(relativeYawDeg) <= config.normalYawAbsDeg &&
            relativePitchDeg in config.normalPitchMinDeg..config.normalPitchMaxDeg
        val inBuffer = abs(relativeYawDeg) <= config.normalYawExitDeg

        val candidate = when {
            deviceFacing -> AttentionState.LOOKING_AT_DEVICE
            side != null -> side
            inNormalZone -> AttentionState.NORMAL
            current == AttentionState.NORMAL && inBuffer -> AttentionState.NORMAL
            current.isDistracted() && currentSideMatches(current, relativeYawDeg) && inBuffer ->
                current
            else -> AttentionState.UNKNOWN
        }
        return moveTo(candidate, tsMs)
    }

    private fun moveTo(candidate: AttentionState, tsMs: Long): AttentionState {
        if (candidate == current) {
            pending = null
            return current
        }
        if (candidate == AttentionState.UNKNOWN) {
            current = candidate
            pending = null
            return current
        }
        val holdMs = when (candidate) {
            AttentionState.DISTRACTED_LEFT, AttentionState.DISTRACTED_RIGHT ->
                config.distractionConfirmMs
            AttentionState.LOOKING_AT_DEVICE -> config.deviceConfirmMs
            AttentionState.NORMAL -> config.normalConfirmMs
            AttentionState.UNKNOWN -> 0L
        }
        if (pending != candidate) {
            pending = candidate
            pendingSinceMs = tsMs
        }
        if (tsMs - pendingSinceMs >= holdMs) {
            current = candidate
            pending = null
        }
        return current
    }

    private fun currentSideMatches(state: AttentionState, relativeYawDeg: Float): Boolean =
        (state == AttentionState.DISTRACTED_RIGHT && relativeYawDeg > 0f) ||
            (state == AttentionState.DISTRACTED_LEFT && relativeYawDeg < 0f)

    private fun AttentionState.isDistracted(): Boolean =
        this == AttentionState.DISTRACTED_LEFT || this == AttentionState.DISTRACTED_RIGHT
}
