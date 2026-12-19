package com.focusdu.app.vision.algo

import com.focusdu.app.vision.StudyPosture
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * X82 验收锚点：录了读写姿势后，低头/前倾/肩线判定线以读写姿势为下界再留余量；
 * 没录（或读写姿势没有明显更低）时与单点校准的默认阈值完全一致。
 */
class StudyPostureThresholdsTest {

    // 真机实测（2026-12-19）：校准零点 pitch −10.8°，写作业 pitch 约 +28°～+30°
    private val uprightPitch = -10.8f
    private val uprightYaw = -2.1f
    private val writing = StudyPosture(
        pitchDeg = 28.6f, yawDeg = -4.5f, forwardDeg = 18f, shoulderTiltDeg = -9f, sampleCount = 150,
    )

    @Test
    fun `没录读写姿势时沿用默认阈值`() {
        val zones = StudyPostureThresholds.zones(uprightPitch, uprightYaw, null)

        assertFalse(zones.adopted)
        assertEquals(PostureDetector.Config(), zones.posture)
        assertEquals(AttentionStateTracker.Config(), zones.attention)
        assertEquals(8f, zones.faceLossMinPitchDeg)
        assertEquals(0f, zones.studyPitchRelDeg)
    }

    @Test
    fun `没有基线时同样沿用默认阈值`() {
        val zones = StudyPostureThresholds.zones(null, null, writing)

        assertFalse(zones.adopted)
        assertEquals(20f, zones.posture.headDownEnterDeg)
    }

    @Test
    fun `读写姿势没有明显低于坐正姿势时不采用`() {
        val zones = StudyPostureThresholds.zones(uprightPitch, uprightYaw, writing.copy(pitchDeg = uprightPitch + 5f))

        assertFalse(zones.adopted)
        assertEquals(20f, zones.posture.headDownEnterDeg)
        assertEquals(12f, zones.attention.normalPitchMaxDeg)
    }

    @Test
    fun `读写姿势低于坐正时低头线下移并保持滞回宽度`() {
        val zones = StudyPostureThresholds.zones(uprightPitch, uprightYaw, writing)

        assertTrue(zones.adopted)
        assertEquals(39.4f, zones.studyPitchRelDeg, 0.01f)
        assertEquals(51.4f, zones.posture.headDownEnterDeg, 0.01f)
        assertEquals(46.4f, zones.posture.headDownExitDeg, 0.01f)
        assertEquals(51.4f, zones.faceLossMinPitchDeg, 0.01f)
    }

    @Test
    fun `正常区延伸到读写姿势 坐直时允许略高于零点`() {
        val attention = StudyPostureThresholds.zones(uprightPitch, uprightYaw, writing).attention

        assertEquals(51.4f, attention.normalPitchMaxDeg, 0.01f)
        assertEquals(StudyPostureThresholds.NORMAL_PITCH_MIN_DEG, attention.normalPitchMinDeg)
        assertEquals(39.4f, attention.studyPitchDeg, 0.01f)
        assertEquals(-2.4f, attention.studyYawDeg, 0.01f)
    }

    @Test
    fun `前倾和肩线判定线以读写姿势为下界`() {
        val posture = StudyPostureThresholds.zones(uprightPitch, uprightYaw, writing).posture

        assertEquals(26f, posture.leanForwardEnterDeg)
        assertEquals(21f, posture.leanForwardExitDeg)
        assertEquals(14f, posture.shoulderTiltEnterDeg)
        assertEquals(11f, posture.shoulderTiltExitDeg)
    }

    @Test
    fun `读写姿势的前倾或肩线缺失时这两条线不下移`() {
        val posture = StudyPostureThresholds.zones(
            uprightPitch, uprightYaw, writing.copy(forwardDeg = null, shoulderTiltDeg = null),
        ).posture

        assertEquals(15f, posture.leanForwardEnterDeg)
        assertEquals(10f, posture.leanForwardExitDeg)
        assertEquals(8f, posture.shoulderTiltEnterDeg)
        assertEquals(5f, posture.shoulderTiltExitDeg)
    }

    @Test
    fun `读写姿势再夸张 低头线最多下移到45度加余量`() {
        val zones = StudyPostureThresholds.zones(uprightPitch, uprightYaw, writing.copy(pitchDeg = uprightPitch + 60f))

        assertEquals(45f, zones.studyPitchRelDeg)
        assertEquals(57f, zones.posture.headDownEnterDeg)
        assertEquals(52f, zones.posture.headDownExitDeg)
    }
}
