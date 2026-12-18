package com.focusdu.app.ui.common

import android.content.Context
import com.focusdu.app.R
import com.focusdu.app.vision.CameraCalibrationStatus
import com.focusdu.app.vision.CameraState
import com.focusdu.app.vision.CameraStatus
import com.focusdu.app.vision.StateStreamDebouncer
import com.focusdu.app.vision.protocol.FusionState
import com.focusdu.app.vision.protocol.UnknownReason

fun resolveUnknownReason(
    ui: StateStreamDebouncer.UiState,
    camera: CameraStatus,
    calibration: CameraCalibrationStatus,
): UnknownReason? {
    if (camera.state == CameraState.UNAVAILABLE || camera.state == CameraState.ERROR) {
        return UnknownReason.CAMERA_UNAVAILABLE
    }
    if (ui is StateStreamDebouncer.UiState.Interrupted) {
        return ui.reason
    }
    if (ui is StateStreamDebouncer.UiState.Live && ui.state == FusionState.UNKNOWN) {
        return ui.unknownReason
            ?: if (calibration.needsRecalibration) {
                UnknownReason.STALE_CALIBRATION
            } else {
                UnknownReason.UNDEFINED_STATE
            }
    }
    return null
}

fun unknownStateLabel(context: Context, reason: UnknownReason): String =
    context.getString(R.string.unknown_state_reason_fmt, unknownReasonLabel(context, reason))

fun unknownReasonLabel(context: Context, reason: UnknownReason): String = context.getString(
    when (reason) {
        UnknownReason.NO_BASELINE -> R.string.unknown_reason_no_baseline
        UnknownReason.STALE_CALIBRATION -> R.string.unknown_reason_stale_calibration
        UnknownReason.FACE_OCCLUDED -> R.string.unknown_reason_face_occluded
        UnknownReason.PERSON_CHECKING -> R.string.unknown_reason_person_checking
        UnknownReason.UNDEFINED_STATE -> R.string.unknown_reason_undefined
        UnknownReason.SIGNAL_TOO_WEAK -> R.string.unknown_reason_signal_weak
        UnknownReason.CAMERA_UNAVAILABLE -> R.string.unknown_reason_camera_unavailable
        UnknownReason.STREAM_INTERRUPTED -> R.string.unknown_reason_interrupted
    },
)
