package com.focusdu.app.vision

import android.content.Context
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update

data class CameraCalibrationStatus(
    val hasBaseline: Boolean = false,
    val needsRecalibration: Boolean = false,
    val needsIdentityEnrollment: Boolean = false,
    /** X82：当前基线是否录了读写姿势；没录时页面提示重新校准（不拦截使用） */
    val hasStudyPosture: Boolean = false,
)

/**
 * Persistent operational state for the current camera mount.
 *
 * This is not a metrics data path: it only records whether a saved baseline still matches the
 * physically mounted phone. A successful calibration clears the warning.
 */
class CameraCalibrationStateStore(context: Context) {
    private val preferences = context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
    private val _status = MutableStateFlow(
        CameraCalibrationStatus(
            hasBaseline = false,
            needsRecalibration = preferences.getBoolean(KEY_NEEDS_RECALIBRATION, false),
        ),
    )
    val status: StateFlow<CameraCalibrationStatus> = _status.asStateFlow()

    fun setBaselineLoaded(present: Boolean, identityReady: Boolean = true, hasStudyPosture: Boolean = false) {
        synchronized(this) {
            if (!present) preferences.edit().putBoolean(KEY_NEEDS_RECALIBRATION, false).apply()
            val hasIdentity = present && identityReady
            _status.update {
                it.copy(
                    hasBaseline = present,
                    needsIdentityEnrollment = present && !identityReady,
                    needsRecalibration = hasIdentity && it.needsRecalibration,
                    hasStudyPosture = present && hasStudyPosture,
                )
            }
        }
    }

    fun markMovementDetected(): Boolean {
        synchronized(this) {
            val current = _status.value
            if (!current.hasBaseline ||
                current.needsRecalibration ||
                current.needsIdentityEnrollment
            ) return false
            preferences.edit().putBoolean(KEY_NEEDS_RECALIBRATION, true).apply()
            _status.value = current.copy(needsRecalibration = true)
            return true
        }
    }

    fun markCalibrated(hasStudyPosture: Boolean = false) {
        synchronized(this) {
            preferences.edit().putBoolean(KEY_NEEDS_RECALIBRATION, false).apply()
            _status.value = CameraCalibrationStatus(
                hasBaseline = true,
                needsRecalibration = false,
                needsIdentityEnrollment = false,
                hasStudyPosture = hasStudyPosture,
            )
        }
    }

    private companion object {
        const val PREFS_NAME = "camera_calibration_state"
        const val KEY_NEEDS_RECALIBRATION = "needs_recalibration"
    }
}
