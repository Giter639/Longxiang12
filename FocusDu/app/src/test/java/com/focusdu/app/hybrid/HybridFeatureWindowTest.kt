package com.focusdu.app.hybrid

import com.focusdu.app.vision.protocol.HybridRawFeatures
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test
import kotlin.math.sqrt

class HybridFeatureWindowTest {

    @Test
    fun `causal window outputs current mean std and delta`() {
        val window = HybridFeatureWindow(windowMs = 3_000L, minWindowMs = 1_500L)
        assertNull(window.append(0L, raw(0f)))
        assertNull(window.append(500L, raw(1f)))
        assertNull(window.append(1_000L, raw(2f)))
        val features = window.append(1_500L, raw(3f))!!

        assertEquals(HybridRawFeatures.DIMENSION * 4, features.size)
        assertEquals(3f, features[0], 0.001f)
        assertEquals(1.5f, features[HybridRawFeatures.DIMENSION], 0.001f)
        assertEquals(sqrt(1.25f), features[HybridRawFeatures.DIMENSION * 2], 0.001f)
        assertEquals(3f, features[HybridRawFeatures.DIMENSION * 3], 0.001f)
    }

    @Test
    fun `old frames are dropped and reset clears history`() {
        val window = HybridFeatureWindow(windowMs = 3_000L, minWindowMs = 1_500L)
        window.append(0L, raw(0f))
        window.append(1_500L, raw(1f))
        assertNull(window.append(5_000L, raw(5f)))
        assertEquals(1, window.size())
        window.reset()
        assertEquals(0, window.size())
    }

    private fun raw(value: Float) = HybridRawFeatures(
        relativePitchDeg = value,
        relativeYawDeg = value,
        scaleRatio = value,
        faceCenterX = value,
        faceCenterY = value,
        eyeOpenRatio = value,
        mouthOpenRatio = value,
        smileRatio = value,
        earX = value,
        earY = value,
        earZ = value,
        shoulderX = value,
        shoulderY = value,
        shoulderZ = value,
        shoulderAxisX = value,
        shoulderAxisY = value,
        shoulderAxisZ = value,
        lumFace = value,
        lumFrame = value,
    )
}
