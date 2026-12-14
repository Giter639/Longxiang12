package com.focusdu.app.hybrid

import com.focusdu.app.vision.protocol.FusionState
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class HybridStatePolicyTest {

    @Test
    fun `rules keep unknown away near and rule-only states`() {
        val drowsy = prediction("drowsy", 0.99f)
        assertEquals(
            FusionState.UNKNOWN,
            HybridStatePolicy.routedDecision(FusionState.UNKNOWN, drowsy),
        )
        assertEquals(
            FusionState.AWAY,
            HybridStatePolicy.routedDecision(FusionState.AWAY, drowsy),
        )
        assertEquals(
            FusionState.NEAR,
            HybridStatePolicy.routedDecision(FusionState.NEAR, drowsy),
        )
        assertEquals(
            FusionState.LEANING_FORWARD,
            HybridStatePolicy.routedDecision(FusionState.LEANING_FORWARD, drowsy),
        )
        assertEquals(
            FusionState.SHOULDER_TILT,
            HybridStatePolicy.routedDecision(FusionState.SHOULDER_TILT, drowsy),
        )
        assertEquals(
            FusionState.LOOKING_AT_DEVICE,
            HybridStatePolicy.routedDecision(FusionState.LOOKING_AT_DEVICE, drowsy),
        )
    }

    @Test
    fun `model can take over only supported states above confidence`() {
        assertEquals(
            FusionState.DROWSY,
            HybridStatePolicy.routedDecision(
                FusionState.NORMAL,
                prediction("drowsy", 0.9f),
            ),
        )
        assertEquals(
            FusionState.DISTRACTED_LEFT,
            HybridStatePolicy.routedDecision(
                FusionState.NORMAL,
                prediction("distracted_left", 0.8f),
            ),
        )
        assertEquals(
            FusionState.HEAD_DOWN,
            HybridStatePolicy.routedDecision(
                FusionState.NORMAL,
                prediction("head_down", 0.8f),
                confidenceThreshold = 0.7f,
            ),
        )
        assertEquals(
            FusionState.NORMAL,
            HybridStatePolicy.routedDecision(
                FusionState.NORMAL,
                prediction("head_down", 0.5f),
            ),
        )
    }

    @Test
    fun `model away and normal cannot override safer rule state`() {
        assertEquals(
            FusionState.NORMAL,
            HybridStatePolicy.routedDecision(
                FusionState.NORMAL,
                prediction("away", 0.99f),
            ),
        )
        assertEquals(
            FusionState.HEAD_DOWN,
            HybridStatePolicy.routedDecision(
                FusionState.HEAD_DOWN,
                prediction("normal", 0.99f),
            ),
        )
    }

    @Test
    fun `stable gate requires consecutive identical predictions`() {
        val gate = HybridStablePredictionGate(required = 3)
        val drowsy = prediction("drowsy", 0.9f)
        assertNull(gate.offer(drowsy))
        assertNull(gate.offer(drowsy))
        assertNull(gate.offer(prediction("head_down", 0.9f)))
        assertNull(gate.offer(drowsy))
        assertNull(gate.offer(drowsy))
        assertEquals(drowsy, gate.offer(drowsy))
        assertNull(gate.offer(prediction("drowsy", 0.2f)))
    }

    private fun prediction(label: String, confidence: Float): HybridTemporalModel.Prediction {
        val labels = listOf(
            "normal",
            "head_down",
            "distracted_left",
            "distracted_right",
            "drowsy",
            "away",
        )
        val probabilities = FloatArray(labels.size)
        probabilities[labels.indexOf(label)] = confidence
        return HybridTemporalModel.Prediction(
            label = label,
            confidence = confidence,
            probabilities = probabilities,
            labels = labels,
        )
    }
}
