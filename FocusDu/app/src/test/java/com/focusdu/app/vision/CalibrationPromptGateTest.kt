package com.focusdu.app.vision

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class CalibrationPromptGateTest {

    @Test
    fun `每次开始专注前都要询问`() {
        val gate = CalibrationPromptGate()

        assertTrue(gate.onRequestStart())
        assertTrue(gate.onRequestStart())
    }

    @Test
    fun `提示后没有完成校准 下次开始仍要询问`() {
        val gate = CalibrationPromptGate()

        gate.onRequestStart()
        gate.onChooseCalibrate()

        assertTrue(gate.onRequestStart())
    }

    @Test
    fun `提示后完成校准 下一次开始直接放行 再下一次恢复询问`() {
        val gate = CalibrationPromptGate()

        gate.onRequestStart()
        gate.onChooseCalibrate()
        gate.onCalibrated()

        assertFalse(gate.onRequestStart())
        assertTrue(gate.onRequestStart())
    }

    @Test
    fun `不是由提示触发的校准不豁免提醒`() {
        val gate = CalibrationPromptGate()

        gate.onCalibrated()

        assertTrue(gate.onRequestStart())
    }

    @Test
    fun `选去校准后没做 再次询问过的提示不再被基线写入满足`() {
        val gate = CalibrationPromptGate()

        gate.onRequestStart()
        gate.onChooseCalibrate()
        assertTrue(gate.onRequestStart())   // 第二次询问：这次用户选「直接开始」
        gate.onCalibrated()                 // 之后再写入基线（如从设置页校准）不应吞掉下一次提醒

        assertTrue(gate.onRequestStart())
    }

    @Test
    fun `弹窗原因 未校准优先于被移动`() {
        assertEquals(
            CalibrationPromptReason.NOT_CALIBRATED,
            CameraCalibrationStatus(hasBaseline = false, needsRecalibration = true).calibrationPromptReason(),
        )
        assertEquals(
            CalibrationPromptReason.MOVED,
            CameraCalibrationStatus(hasBaseline = true, needsRecalibration = true).calibrationPromptReason(),
        )
        assertEquals(
            CalibrationPromptReason.CALIBRATED,
            CameraCalibrationStatus(hasBaseline = true, needsRecalibration = false).calibrationPromptReason(),
        )
        assertEquals(
            CalibrationPromptReason.IDENTITY_REQUIRED,
            CameraCalibrationStatus(
                hasBaseline = true,
                needsIdentityEnrollment = true,
                needsRecalibration = true,
            ).calibrationPromptReason(),
        )
    }
}
