package com.focusdu.app.vision

/** X54 开始专注前的校准提示要说哪种原因 */
enum class CalibrationPromptReason { NOT_CALIBRATED, IDENTITY_REQUIRED, MOVED, CALIBRATED }

/** 未校准优先于「被移动过」：没有基线时谈不上重校准 */
fun CameraCalibrationStatus.calibrationPromptReason(): CalibrationPromptReason = when {
    !hasBaseline -> CalibrationPromptReason.NOT_CALIBRATED
    needsIdentityEnrollment -> CalibrationPromptReason.IDENTITY_REQUIRED
    needsRecalibration -> CalibrationPromptReason.MOVED
    else -> CalibrationPromptReason.CALIBRATED
}

/**
 * X54 开始专注前的机位校准提示闸门。
 *
 * 每次开始专注都先问一次「要不要做固定机位与坐姿校准」。唯一的例外：用户在这次提示里选了
 * 「去校准」并真的完成了校准（P02→P03→P04 再回来点开始），这时直接放行不重复追问；
 * 放行一次后恢复提醒。
 */
class CalibrationPromptGate {
    private var awaitingCalibration = false
    private var satisfied = false

    /** 每次开始专注前调用：true = 需要先弹窗询问 */
    fun onRequestStart(): Boolean {
        if (satisfied) {
            satisfied = false   // 刚校准过：只放行这一次
            return false
        }
        awaitingCalibration = false   // 上次选了去校准却没做，这次重新问过才算数
        return true
    }

    /** 用户在弹窗里选择了「去校准」 */
    fun onChooseCalibrate() {
        awaitingCalibration = true
    }

    /** 一次基线写入成功（P03 采集完成或演示基线）；只有此前选过「去校准」才豁免下一次询问 */
    fun onCalibrated() {
        if (!awaitingCalibration) return
        awaitingCalibration = false
        satisfied = true
    }
}
