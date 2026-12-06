package com.focusdu.app.vision.algo

import com.focusdu.app.vision.protocol.FusionState
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class SceneRiskEvidenceTrackerTest {

    @Test
    fun `stationary phone without an existing risk is ignored`() {
        val tracker = SceneRiskEvidenceTracker()

        assertFalse(tracker.update(0L, FusionState.NORMAL, phoneVisible = true))
        assertFalse(tracker.update(5_000L, FusionState.NORMAL, phoneVisible = true))
    }

    @Test
    fun `phone becomes supporting evidence after risk confirmation window`() {
        val tracker = SceneRiskEvidenceTracker()

        assertFalse(tracker.update(1_000L, FusionState.HEAD_DOWN, phoneVisible = true))
        assertFalse(tracker.update(2_499L, FusionState.HEAD_DOWN, phoneVisible = true))
        assertTrue(tracker.update(2_500L, FusionState.HEAD_DOWN, phoneVisible = true))
    }

    @Test
    fun `risk resets when phone disappears`() {
        val tracker = SceneRiskEvidenceTracker()

        assertFalse(tracker.update(0L, FusionState.DISTRACTED_RIGHT, phoneVisible = true))
        assertFalse(tracker.update(1_000L, FusionState.DISTRACTED_RIGHT, phoneVisible = false))
        assertFalse(tracker.update(1_500L, FusionState.DISTRACTED_RIGHT, phoneVisible = true))
        assertTrue(tracker.update(3_000L, FusionState.DISTRACTED_RIGHT, phoneVisible = true))
    }

    @Test
    fun `away state does not create phone evidence`() {
        val tracker = SceneRiskEvidenceTracker()

        assertFalse(tracker.update(0L, FusionState.AWAY, phoneVisible = true))
        assertFalse(tracker.update(3_000L, FusionState.AWAY, phoneVisible = true))
    }
}
