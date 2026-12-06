package com.focusdu.app.vision.algo

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class AngleNormalizerTest {

    @Test
    fun `side camera neutral pose becomes zero after calibration`() {
        val angles = AngleNormalizer.normalize(
            rawPitchDeg = 6f,
            rawYawDeg = 32f,
            baselinePitchDeg = 6f,
            baselineYawDeg = 32f,
        )

        assertEquals(0f, angles.pitchDeg, 0.001f)
        assertEquals(0f, angles.yawDeg, 0.001f)
        assertTrue(angles.calibrated)
    }

    @Test
    fun `head turn is measured from calibrated pose`() {
        val angles = AngleNormalizer.normalize(
            rawPitchDeg = 12f,
            rawYawDeg = 0f,
            baselinePitchDeg = 6f,
            baselineYawDeg = 32f,
        )

        assertEquals(6f, angles.pitchDeg, 0.001f)
        assertEquals(-32f, angles.yawDeg, 0.001f)
    }

    @Test
    fun `delta wraps around angle boundary`() {
        assertEquals(20f, AngleNormalizer.deltaDegrees(-170f, 170f), 0.001f)
        assertEquals(-20f, AngleNormalizer.deltaDegrees(170f, -170f), 0.001f)
    }

    @Test
    fun `missing baseline keeps raw angles and marks uncalibrated`() {
        val angles = AngleNormalizer.normalize(
            rawPitchDeg = 9f,
            rawYawDeg = -18f,
            baselinePitchDeg = null,
            baselineYawDeg = null,
        )

        assertEquals(9f, angles.pitchDeg, 0.001f)
        assertEquals(-18f, angles.yawDeg, 0.001f)
        assertFalse(angles.calibrated)
    }
}
