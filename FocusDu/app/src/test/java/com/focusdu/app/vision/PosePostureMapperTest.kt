package com.focusdu.app.vision

import com.google.mediapipe.tasks.components.containers.Landmark
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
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
                leftHip = landmark(-0.15f, 1f, 0f, visibility = 0.1f),
                rightHip = landmark(0.15f, 1f, 0f, visibility = 0.1f),
                leftEar = landmark(-0.08f, -0.4f, 0.4f),
                rightEar = landmark(0.08f, -0.4f, 0.4f),
            )
        )

        assertEquals(45f, body!!.forwardLeanDeg, 0.5f)
    }

    private fun pose(
        leftShoulder: Landmark,
        rightShoulder: Landmark,
        leftHip: Landmark,
        rightHip: Landmark,
        leftEar: Landmark = landmark(0f, 0f, 0f, visibility = 0.1f),
        rightEar: Landmark = landmark(0f, 0f, 0f, visibility = 0.1f),
    ): List<Landmark> = MutableList(25) { landmark(0f, 0f, 0f) }.apply {
        this[PosePostureMapper.IDX_LEFT_SHOULDER] = leftShoulder
        this[PosePostureMapper.IDX_RIGHT_SHOULDER] = rightShoulder
        this[PosePostureMapper.IDX_LEFT_HIP] = leftHip
        this[PosePostureMapper.IDX_RIGHT_HIP] = rightHip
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
