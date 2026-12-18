package com.focusdu.app.vision

import com.google.mediapipe.tasks.components.containers.Landmark
import com.focusdu.app.vision.protocol.PoseDiagnosticStatus
import com.focusdu.app.vision.protocol.PoseKeyPoint
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.util.Optional

class PosePostureMapperTest {

    @Test
    fun `直立身体输出接近零的肩线与前倾角`() {
        val body = PosePostureMapper.measure(
            pose(
                leftShoulder = landmark(-0.2f, 0f, 0f),
                rightShoulder = landmark(0.2f, 0f, 0f),
                leftHip = landmark(-0.15f, 1f, 0f),
                rightHip = landmark(0.15f, 1f, 0f),
            )
        )

        assertNotNull(body)
        assertEquals(0f, body!!.shoulderTiltDeg, 0.1f)
        assertEquals(0f, body.forwardLeanDeg, 0.1f)
    }

    @Test
    fun `肩膀高度差输出肩线倾角`() {
        val body = PosePostureMapper.measure(
            pose(
                leftShoulder = landmark(-0.2f, 0f, 0f),
                rightShoulder = landmark(0.2f, 0.4f, 0f),
                leftHip = landmark(-0.15f, 1f, 0f),
                rightHip = landmark(0.15f, 1f, 0f),
            )
        )

        assertEquals(45f, body!!.shoulderTiltDeg, 0.5f)
    }

    @Test
    fun `肩部相对髋部前后位移输出前倾角`() {
        val body = PosePostureMapper.measure(
            pose(
                leftShoulder = landmark(-0.2f, 0f, 0.5f),
                rightShoulder = landmark(0.2f, 0f, 0.5f),
                leftHip = landmark(-0.15f, 1f, 0f),
                rightHip = landmark(0.15f, 1f, 0f),
            )
        )

        assertEquals(26.56f, body!!.forwardLeanDeg, 0.5f)
    }

    @Test
    fun `关键点不可见时不输出身体姿态，避免误报`() {
        val points = pose(
            leftShoulder = landmark(-0.2f, 0f, 0f, visibility = 0.1f),
            rightShoulder = landmark(0.2f, 0f, 0f),
            leftHip = landmark(-0.15f, 1f, 0f),
            rightHip = landmark(0.15f, 1f, 0f),
        )

        assertNull(PosePostureMapper.measure(points))
    }

    @Test
    fun `髋部不可见时使用耳朵与肩部估计颈背前倾`() {
        val body = PosePostureMapper.measure(
            pose(
                leftShoulder = landmark(-0.2f, 0f, 0f),
                rightShoulder = landmark(0.2f, 0f, 0f),
                nose = landmark(0f, 0.2f, 0f),
                leftHip = landmark(-0.15f, 1f, 0f, visibility = 0.1f),
                rightHip = landmark(0.15f, 1f, 0f, visibility = 0.1f),
                leftEar = landmark(-0.08f, -0.4f, 0.4f),
                rightEar = landmark(0.08f, -0.4f, 0.4f),
            )
        )

        assertEquals(45f, body!!.forwardLeanDeg, 0.5f)
        assertEquals(45f, body.earShoulderLeanDeg!!, 0.5f)
        assertEquals(0.4f, body.shoulderWidthMeters!!, 0.01f)
        assertEquals(0.5f, body.noseShoulderDropRatio!!, 0.01f)
        assertEquals("partial", body.quality)
        assertEquals(false, body.hipVisible)
        assertEquals(0.4f, body.upperBody!!.shoulderWidthMeters, 0.01f)
        assertEquals(-0.4f, body.upperBody!!.earShoulder!!.y, 0.01f)
    }

    @Test
    fun `一只耳朵不可见时仍提供三维肩轴`() {
        val body = PosePostureMapper.measure(
            pose(
                leftShoulder = landmark(-0.2f, 0f, 0f),
                rightShoulder = landmark(0.2f, 0f, 0f),
                leftHip = landmark(-0.15f, 1f, 0f, visibility = 0.1f),
                rightHip = landmark(0.15f, 1f, 0f, visibility = 0.1f),
                leftEar = landmark(-0.08f, -0.4f, 0.4f),
                rightEar = landmark(0.08f, -0.4f, 0.4f, visibility = 0.1f),
            )
        )

        assertNotNull(body)
        val upperBody = body!!.upperBody
        assertNotNull(upperBody)
        assertNull(upperBody!!.earShoulder)
        assertEquals(0.4f, upperBody.shoulderAxis.x, 0.001f)
        assertEquals(0.4f, upperBody.shoulderWidthMeters, 0.01f)
    }

    @Test
    fun `左前方机位用双眼镜像估算缺失耳朵中点`() {
        val body = PosePostureMapper.measure(
            pose(
                leftShoulder = landmark(-0.2f, 0f, 0f),
                rightShoulder = landmark(0.2f, 0f, 0f),
                leftHip = landmark(-0.15f, 1f, 0f, visibility = 0.1f),
                rightHip = landmark(0.15f, 1f, 0f, visibility = 0.1f),
                leftEye = landmark(-0.03f, -0.2f, 0f),
                rightEye = landmark(0.03f, -0.2f, 0f),
                leftEar = landmark(-0.08f, -0.4f, 0f),
                rightEar = landmark(0.08f, -0.4f, 0f, visibility = 0.1f),
            ),
            cameraPlacement = CameraPlacement.LEFT,
        )

        assertNotNull(body)
        val upperBody = body!!.upperBody!!
        val earMid = upperBody.earMid!!
        assertEquals(0f, earMid.x, 0.001f)
        assertEquals(-0.4f, earMid.y, 0.01f)
        assertEquals(0f, upperBody.earShoulder!!.x, 0.001f)
        assertEquals(-0.4f, upperBody.earShoulder!!.y, 0.01f)
    }

    @Test
    fun `侧视机位缺少双眼时不强行估算耳朵中点`() {
        val body = PosePostureMapper.measure(
            pose(
                leftShoulder = landmark(-0.2f, 0f, 0f),
                rightShoulder = landmark(0.2f, 0f, 0f),
                leftHip = landmark(-0.15f, 1f, 0f, visibility = 0.1f),
                rightHip = landmark(0.15f, 1f, 0f, visibility = 0.1f),
                leftEye = landmark(-0.03f, -0.2f, 0f, visibility = 0.1f),
                rightEye = landmark(0.03f, -0.2f, 0f),
                leftEar = landmark(-0.08f, -0.4f, 0f),
                rightEar = landmark(0.08f, -0.4f, 0f, visibility = 0.1f),
            ),
            cameraPlacement = CameraPlacement.LEFT,
        )

        assertNotNull(body)
        assertNull(body!!.upperBody!!.earShoulder)
        assertEquals(0.4f, body.upperBody!!.shoulderAxis.x, 0.001f)
    }

    @Test
    fun `hips and ears visible mark full quality`() {
        val body = PosePostureMapper.measure(
            pose(
                leftShoulder = landmark(-0.2f, 0f, 0f),
                rightShoulder = landmark(0.2f, 0f, 0f),
                leftHip = landmark(-0.15f, 1f, 0f),
                rightHip = landmark(0.15f, 1f, 0f),
                leftEar = landmark(-0.08f, -0.4f, 0f),
                rightEar = landmark(0.08f, -0.4f, 0f),
            )
        )

        assertEquals("full", body!!.quality)
        assertEquals(true, body.hipVisible)
    }

    @Test
    fun `诊断列出低于阈值或缺失的上半身关键点`() {
        val points = pose(
            leftShoulder = landmark(-0.2f, 0f, 0f),
            rightShoulder = landmark(0.2f, 0f, 0f, visibility = 0.2f),
            leftHip = landmark(-0.15f, 1f, 0f, visibility = 0.1f),
            rightHip = landmark(0.15f, 1f, 0f, visibility = 0.1f),
            leftEar = landmark(-0.08f, -0.4f, 0f),
            rightEar = landmark(0.08f, -0.4f, 0f, visibility = 0.1f),
        )

        val diagnostics = PosePostureMapper.diagnose(points)

        assertTrue(diagnostics.personDetected)
        assertEquals(PoseDiagnosticStatus.PERSON_DETECTED, diagnostics.status)
        assertEquals(
            listOf(PoseKeyPoint.RIGHT_EAR, PoseKeyPoint.RIGHT_SHOULDER),
            diagnostics.missingPoints.map { it.keyPoint },
        )
        assertEquals(0.1f, diagnostics.missingPoints[0].confidence, 0.001f)
        assertEquals(0.2f, diagnostics.missingPoints[1].confidence, 0.001f)
    }

    @Test
    fun `七个上半身关键点都有效时不报告缺失`() {
        val points = pose(
            leftShoulder = landmark(-0.2f, 0f, 0f),
            rightShoulder = landmark(0.2f, 0f, 0f),
            leftHip = landmark(-0.15f, 1f, 0f, visibility = 0.1f),
            rightHip = landmark(0.15f, 1f, 0f, visibility = 0.1f),
            leftEar = landmark(-0.08f, -0.4f, 0f),
            rightEar = landmark(0.08f, -0.4f, 0f),
        )

        val diagnostics = PosePostureMapper.diagnose(points)

        assertTrue(diagnostics.personDetected)
        assertEquals(PoseDiagnosticStatus.PERSON_DETECTED, diagnostics.status)
        assertEquals(7, diagnostics.keyPoints.size)
        assertTrue(diagnostics.missingPoints.isEmpty())
    }

    @Test
    fun `没有人体关键点时诊断报告未检测到人体`() {
        val diagnostics = PosePostureMapper.diagnose(emptyList())

        assertFalse(diagnostics.personDetected)
        assertEquals(PoseDiagnosticStatus.NO_PERSON, diagnostics.status)
        assertTrue(diagnostics.missingPoints.isEmpty())
    }

    private fun pose(
        leftShoulder: Landmark,
        rightShoulder: Landmark,
        leftHip: Landmark,
        rightHip: Landmark,
        nose: Landmark = landmark(0f, -0.2f, 0f),
        leftEye: Landmark = landmark(-0.03f, -0.2f, 0f),
        rightEye: Landmark = landmark(0.03f, -0.2f, 0f),
        leftEar: Landmark = landmark(0f, 0f, 0f, visibility = 0.1f),
        rightEar: Landmark = landmark(0f, 0f, 0f, visibility = 0.1f),
    ): List<Landmark> = MutableList(25) { landmark(0f, 0f, 0f) }.apply {
        this[PosePostureMapper.IDX_LEFT_SHOULDER] = leftShoulder
        this[PosePostureMapper.IDX_RIGHT_SHOULDER] = rightShoulder
        this[PosePostureMapper.IDX_LEFT_HIP] = leftHip
        this[PosePostureMapper.IDX_RIGHT_HIP] = rightHip
        this[PosePostureMapper.IDX_NOSE] = nose
        this[PosePostureMapper.IDX_LEFT_EYE] = leftEye
        this[PosePostureMapper.IDX_RIGHT_EYE] = rightEye
        this[PosePostureMapper.IDX_LEFT_EAR] = leftEar
        this[PosePostureMapper.IDX_RIGHT_EAR] = rightEar
    }

    private fun landmark(
        x: Float,
        y: Float,
        z: Float,
        visibility: Float = 1f,
        presence: Float = 1f,
    ) = Landmark.create(x, y, z, Optional.of(visibility), Optional.of(presence))
}
