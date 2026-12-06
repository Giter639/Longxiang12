package com.focusdu.app.vision.algo

/**
 * Converts camera-relative head angles into angles relative to the calibrated working pose.
 *
 * The camera can be mounted to the side above or below eye level. In that setup, a neutral
 * working posture still has a non-zero raw yaw/pitch. Subtracting the personal calibration
 * angles makes risk decisions independent of the static camera mounting angle.
 */
object AngleNormalizer {
    data class RelativeAngles(
        val pitchDeg: Float,
        val yawDeg: Float,
        val baselinePitchDeg: Float?,
        val baselineYawDeg: Float?,
        val calibrated: Boolean,
    )

    fun normalize(
        rawPitchDeg: Float,
        rawYawDeg: Float,
        baselinePitchDeg: Float?,
        baselineYawDeg: Float?,
    ): RelativeAngles {
        if (baselinePitchDeg == null || baselineYawDeg == null) {
            return RelativeAngles(
                pitchDeg = rawPitchDeg,
                yawDeg = rawYawDeg,
                baselinePitchDeg = null,
                baselineYawDeg = null,
                calibrated = false,
            )
        }
        return RelativeAngles(
            pitchDeg = deltaDegrees(rawPitchDeg, baselinePitchDeg),
            yawDeg = deltaDegrees(rawYawDeg, baselineYawDeg),
            baselinePitchDeg = baselinePitchDeg,
            baselineYawDeg = baselineYawDeg,
            calibrated = true,
        )
    }

    fun deltaDegrees(currentDeg: Float, baselineDeg: Float): Float {
        val raw = (currentDeg - baselineDeg).toDouble()
        return (((raw + 180.0) % 360.0 + 360.0) % 360.0 - 180.0).toFloat()
    }
}
