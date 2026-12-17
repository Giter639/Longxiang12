package com.focusdu.app.vision.algo

import com.focusdu.app.vision.protocol.PoseVector3
import com.focusdu.app.vision.protocol.UpperBodyGeometry
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import kotlin.math.cos
import kotlin.math.sin

class UpperBodyLeanAnalyzerTest {

    private val baselineGeometry = UpperBodyGeometry(
        earShoulder = PoseVector3(0f, -0.4f, 0f),
        shoulderAxis = PoseVector3(0.4f, 0f, 0f),
        shoulderWidthMeters = 0.4f,
    )

    @Test
    fun `unchanged pose has zero lean`() {
        val baseline = UpperBodyLeanAnalyzer.createBaseline(listOf(baselineGeometry))!!
        val result = UpperBodyLeanAnalyzer.measure(baselineGeometry, baseline)

        assertTrue(result.forwardValid)
        assertTrue(result.shoulderTiltValid)
        assertEquals(0f, result.forwardDeg, 0.01f)
        assertEquals(0f, result.sideDeg, 0.01f)
        assertEquals(0f, result.shoulderTiltDeg, 0.01f)
    }

    @Test
    fun `forward tilt produces signed forward angle`() {
        val baseline = UpperBodyLeanAnalyzer.createBaseline(listOf(baselineGeometry))!!
        val degrees = 20.0
        val current = baselineGeometry.copy(
            earShoulder = PoseVector3(
                0f,
                (-0.4f * cos(Math.toRadians(degrees))).toFloat(),
                (0.4f * sin(Math.toRadians(degrees))).toFloat(),
            ),
        )

        val result = UpperBodyLeanAnalyzer.measure(current, baseline)

        assertTrue(result.forwardValid)
        assertTrue(result.shoulderTiltValid)
        assertEquals(20f, result.forwardDeg, 0.5f)
        assertEquals(0f, result.sideDeg, 0.5f)
    }

    @Test
    fun `backward tilt is negative`() {
        val baseline = UpperBodyLeanAnalyzer.createBaseline(listOf(baselineGeometry))!!
        val current = baselineGeometry.copy(
            earShoulder = PoseVector3(0f, -0.375f, -0.137f),
        )

        val result = UpperBodyLeanAnalyzer.measure(current, baseline)

        assertEquals(-20f, result.forwardDeg, 0.5f)
    }

    @Test
    fun `shoulder tilt is relative to calibrated normal shoulder line`() {
        val baseline = UpperBodyLeanAnalyzer.createBaseline(listOf(baselineGeometry))!!
        val current = baselineGeometry.copy(
            shoulderAxis = PoseVector3(0.4f, -0.1f, 0f),
        )

        val result = UpperBodyLeanAnalyzer.measure(current, baseline)

        assertTrue(result.shoulderTiltValid)
        assertEquals(14f, result.shoulderTiltDeg, 0.5f)
    }

    @Test
    fun `shoulder tilt remains valid when ears are unavailable`() {
        val baseline = UpperBodyLeanAnalyzer.createBaseline(listOf(baselineGeometry))!!
        val current = baselineGeometry.copy(
            earShoulder = null,
            shoulderAxis = PoseVector3(0.4f, -0.1f, 0f),
        )

        val result = UpperBodyLeanAnalyzer.measure(current, baseline)

        assertFalse(result.forwardValid)
        assertTrue(result.shoulderTiltValid)
        assertEquals(14f, result.shoulderTiltDeg, 0.5f)
    }

    @Test
    fun `missing baseline is invalid`() {
        val result = UpperBodyLeanAnalyzer.measure(baselineGeometry, null)

        assertFalse(result.forwardValid)
        assertFalse(result.shoulderTiltValid)
        assertEquals(0f, result.forwardDeg, 0.001f)
        assertEquals(0f, result.shoulderTiltDeg, 0.001f)
    }
}
