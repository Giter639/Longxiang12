package com.focusdu.app.ui.common

import com.focusdu.app.vision.CameraCalibrationStatus
import com.focusdu.app.vision.CameraState
import com.focusdu.app.vision.CameraStatus
import com.focusdu.app.vision.StateStreamDebouncer
import com.focusdu.app.vision.protocol.FusionState
import com.focusdu.app.vision.protocol.UnknownReason
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class UnknownReasonUiTest {

    @Test
    fun `camera failure has highest unknown reason priority`() {
        val reason = resolveUnknownReason(
            ui = StateStreamDebouncer.UiState.Interrupted(FusionState.NORMAL, 1L),
            camera = CameraStatus(CameraState.ERROR),
            calibration = CameraCalibrationStatus(hasBaseline = true, needsRecalibration = true),
        )

        assertEquals(UnknownReason.CAMERA_UNAVAILABLE, reason)
    }

    @Test
    fun `interrupted stream maps to interrupted reason`() {
        val reason = resolveUnknownReason(
            ui = StateStreamDebouncer.UiState.Interrupted(FusionState.NORMAL, 1L),
            camera = CameraStatus(CameraState.STREAMING),
            calibration = CameraCalibrationStatus(hasBaseline = true),
        )

        assertEquals(UnknownReason.STREAM_INTERRUPTED, reason)
    }

    @Test
    fun `stale calibration does not override a defined live state`() {
        val reason = resolveUnknownReason(
            ui = live(FusionState.NORMAL),
            camera = CameraStatus(CameraState.STREAMING),
            calibration = CameraCalibrationStatus(hasBaseline = true, needsRecalibration = true),
        )

        assertNull(reason)
    }

    @Test
    fun `specific unknown reason has priority over stale calibration`() {
        val reason = resolveUnknownReason(
            ui = live(FusionState.UNKNOWN, UnknownReason.FACE_OCCLUDED),
            camera = CameraStatus(CameraState.STREAMING),
            calibration = CameraCalibrationStatus(hasBaseline = true, needsRecalibration = true),
        )

        assertEquals(UnknownReason.FACE_OCCLUDED, reason)
    }

    @Test
    fun `stale calibration remains fallback when unknown state has no specific reason`() {
        val reason = resolveUnknownReason(
            ui = live(FusionState.UNKNOWN),
            camera = CameraStatus(CameraState.STREAMING),
            calibration = CameraCalibrationStatus(hasBaseline = true, needsRecalibration = true),
        )

        assertEquals(UnknownReason.STALE_CALIBRATION, reason)
    }

    @Test
    fun `defined live state has no unknown reason`() {
        val reason = resolveUnknownReason(
            ui = live(FusionState.HEAD_DOWN),
            camera = CameraStatus(CameraState.STREAMING),
            calibration = CameraCalibrationStatus(hasBaseline = true),
        )

        assertNull(reason)
    }

    private fun live(
        state: FusionState,
        unknownReason: UnknownReason? = null,
    ) = StateStreamDebouncer.UiState.Live(
        state = state,
        stateLabel = state.label,
        conf = 0.95f,
        distanceBand = "normal",
        drowsiness = "none",
        facePresent = true,
        headPitchDeg = 8f,
        headYawDeg = 3f,
        headForwardDeg = 0f,
        shoulderTiltDeg = 0f,
        eyeOpenRatio = 0.9f,
        offScreenRatio = 0f,
        sinceMs = 0L,
        updatedAtMs = 1L,
        unknownReason = unknownReason,
    )
}
