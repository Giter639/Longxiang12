package com.focusdu.app.ui.common

import android.content.Context
import androidx.appcompat.app.AlertDialog
import com.focusdu.app.R
import com.focusdu.app.vision.CalibrationPromptReason
import com.google.android.material.dialog.MaterialAlertDialogBuilder

/** X54：开始专注前询问是否做固定机位与坐姿校准；说法随机位状态分三种（见 calibrationPromptReason） */
object CalibrationPromptDialog {
    fun show(
        context: Context,
        reason: CalibrationPromptReason,
        onCalibrate: () -> Unit,
        onStartNow: () -> Unit,
    ): AlertDialog = MaterialAlertDialogBuilder(context)
        .setTitle(R.string.start_calibration_prompt_title)
        .setMessage(
            context.getString(
                when (reason) {
                    CalibrationPromptReason.NOT_CALIBRATED -> R.string.start_calibration_prompt_none
                    CalibrationPromptReason.IDENTITY_REQUIRED -> R.string.start_calibration_prompt_identity
                    CalibrationPromptReason.MOVED -> R.string.start_calibration_prompt_moved
                    CalibrationPromptReason.CALIBRATED -> R.string.start_calibration_prompt_ready
                },
            ),
        )
        .setPositiveButton(R.string.start_calibration_prompt_go) { _, _ -> onCalibrate() }
        .setNegativeButton(R.string.start_calibration_prompt_skip) { _, _ -> onStartNow() }
        .show()
}
