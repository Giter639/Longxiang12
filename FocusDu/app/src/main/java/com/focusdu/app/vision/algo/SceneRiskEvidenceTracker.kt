package com.focusdu.app.vision.algo

import com.focusdu.app.vision.protocol.FusionState

/**
 * Adds scene context to an existing posture/off-screen risk without creating a seventh state.
 * A stationary phone on the desk is ignored; a phone only becomes supporting evidence after
 * the user has remained in an existing HEAD_DOWN or OFF_SCREEN risk for the confirmation time.
 */
class SceneRiskEvidenceTracker(
    private val phoneEvidenceMs: Long = PHONE_EVIDENCE_MS,
) {
    private var phoneInRiskSinceMs: Long? = null

    fun update(
        tsMs: Long,
        state: FusionState,
        phoneVisible: Boolean,
    ): Boolean {
        val inSupportedRisk = state == FusionState.HEAD_DOWN ||
            state == FusionState.DISTRACTED_LEFT ||
            state == FusionState.DISTRACTED_RIGHT
        if (!inSupportedRisk || !phoneVisible) {
            phoneInRiskSinceMs = null
            return false
        }
        val start = phoneInRiskSinceMs ?: tsMs.also { phoneInRiskSinceMs = it }
        return tsMs - start >= phoneEvidenceMs
    }

    fun reset() {
        phoneInRiskSinceMs = null
    }

    companion object {
        const val PHONE_EVIDENCE_MS = 1_500L
    }
}
