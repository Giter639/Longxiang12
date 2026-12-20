package com.focusdu.app.vision.identity

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import kotlin.math.abs

class PrimaryIdentityRuntimeTest {
    @Test
    fun `temporal window needs two consistent results before confirming`() {
        val window = IdentityTemporalWindow()

        assertEquals(
            PrimaryIdentityGate.Match.UNCERTAIN,
            window.add(PrimaryIdentityGate.Match.MATCH),
        )
        assertEquals(
            PrimaryIdentityGate.Match.MATCH,
            window.add(PrimaryIdentityGate.Match.MATCH),
        )
        assertEquals(
            PrimaryIdentityGate.Match.MATCH,
            window.add(PrimaryIdentityGate.Match.MISMATCH),
        )
        assertEquals(
            PrimaryIdentityGate.Match.MISMATCH,
            window.add(PrimaryIdentityGate.Match.MISMATCH),
        )
        window.reset()
        assertEquals(PrimaryIdentityGate.Match.UNCERTAIN, window.confirmed())
    }

    @Test
    fun `locked window needs five mismatch frames or one point five seconds to exit`() {
        val window = IdentityTemporalWindow()
        window.add(PrimaryIdentityGate.Match.MATCH, 0L)
        window.add(PrimaryIdentityGate.Match.MATCH, 100L)
        assertEquals(PrimaryIdentityGate.Match.MATCH, window.add(PrimaryIdentityGate.Match.MATCH, 200L))

        assertEquals(
            PrimaryIdentityGate.Match.MATCH,
            window.add(PrimaryIdentityGate.Match.MISMATCH, 300L, wasLocked = true),
        )
        window.add(PrimaryIdentityGate.Match.MISMATCH, 400L, wasLocked = true)
        window.add(PrimaryIdentityGate.Match.MISMATCH, 500L, wasLocked = true)
        window.add(PrimaryIdentityGate.Match.MISMATCH, 600L, wasLocked = true)
        assertEquals(
            PrimaryIdentityGate.Match.MISMATCH,
            window.add(PrimaryIdentityGate.Match.MISMATCH, 700L, wasLocked = true),
        )

        val timed = IdentityTemporalWindow()
        timed.add(PrimaryIdentityGate.Match.MATCH, 0L)
        timed.add(PrimaryIdentityGate.Match.MATCH, 100L)
        timed.add(PrimaryIdentityGate.Match.MATCH, 200L)
        timed.add(PrimaryIdentityGate.Match.MISMATCH, 300L, wasLocked = true)
        assertEquals(
            PrimaryIdentityGate.Match.MISMATCH,
            timed.add(PrimaryIdentityGate.Match.MISMATCH, 1_900L, wasLocked = true),
        )
    }

    @Test
    fun `candidate selector prioritizes identity then anchor and continuity`() {
        val primary = PrimaryCandidateSelector.Candidate(
            index = 0,
            match = PrimaryIdentityGate.Match.MATCH,
            similarity = 0.72f,
            anchorOk = false,
            continuity = 0.1f,
        )
        val background = PrimaryCandidateSelector.Candidate(
            index = 1,
            match = PrimaryIdentityGate.Match.MISMATCH,
            similarity = 0.05f,
            anchorOk = true,
            continuity = 1f,
        )
        assertEquals(primary, PrimaryCandidateSelector.choose(listOf(background, primary)))

        val primaryContinuity = primary.copy(index = 2, anchorOk = true, continuity = 0.9f)
        val primaryOtherSide = primary.copy(index = 3, anchorOk = true, continuity = 0.1f)
        assertEquals(
            primaryContinuity,
            PrimaryCandidateSelector.choose(listOf(primaryOtherSide, primaryContinuity)),
        )
        assertTrue(PrimaryCandidateSelector.continuityScore(0.5f, 0.5f, Point2(0.5f, 0.5f)) == 1f)
        assertEquals(
            0f,
            PrimaryCandidateSelector.continuityScore(0.2f, 0.2f, Point2(0.9f, 0.9f)),
            1e-6f,
        )
    }

    @Test
    fun `second candidate is enabled only for multiple people at sufficient camera rate`() {
        assertFalse(
            PrimaryCandidateSelector.shouldEvaluateSecondCandidate(
                multiCandidatesPresent = false,
                effectiveFps = 30f,
            ),
        )
        assertTrue(
            PrimaryCandidateSelector.shouldEvaluateSecondCandidate(
                multiCandidatesPresent = true,
                effectiveFps = 8f,
            ),
        )
        assertFalse(
            PrimaryCandidateSelector.shouldEvaluateSecondCandidate(
                multiCandidatesPresent = true,
                effectiveFps = 3.9f,
            ),
        )
    }

    @Test
    fun `tracked primary policy follows the locked center and ignores far candidates`() {
        val lockedCenter = Point2(0.50f, 0.40f)
        val primary = PrimaryIdentityCandidatePolicy.CandidateInfo(0, 0.51f, 0.41f, 0.45f)
        val farStranger = PrimaryIdentityCandidatePolicy.CandidateInfo(1, 0.90f, 0.40f, 0.90f)
        assertEquals(
            0,
            PrimaryIdentityCandidatePolicy.trackedPrimaryIndex(
                locked = true,
                lockedCenter = lockedCenter,
                candidates = listOf(primary, farStranger),
            ),
        )
        assertEquals(
            null,
            PrimaryIdentityCandidatePolicy.trackedPrimaryIndex(
                locked = false,
                lockedCenter = lockedCenter,
                candidates = listOf(primary, farStranger),
            ),
        )
        assertEquals(
            null,
            PrimaryIdentityCandidatePolicy.trackedPrimaryIndex(
                locked = true,
                lockedCenter = null,
                candidates = listOf(primary),
            ),
        )
    }

    @Test
    fun `exit threshold is only used for tracked primary candidates`() {
        val config = PrimaryIdentityGate.Config()
        // 0.45 在进入阈值 0.50 与退出阈值 0.36 之间：陌生人不能靠低阈值过关。
        assertEquals(
            PrimaryIdentityGate.Match.UNCERTAIN,
            PrimaryIdentityGate.classifyFace(0.45f, wasLocked = false, config = config),
        )
        assertEquals(
            PrimaryIdentityGate.Match.MATCH,
            PrimaryIdentityGate.classifyFace(0.45f, wasLocked = true, config = config),
        )
        assertEquals(
            PrimaryIdentityGate.Match.MISMATCH,
            PrimaryIdentityGate.classifyFace(0.15f, wasLocked = true, config = config),
        )
        assertEquals(
            PrimaryIdentityGate.Match.UNCERTAIN,
            PrimaryIdentityGate.classifyBody(0.60f, wasLocked = false, config = config),
        )
        assertEquals(
            PrimaryIdentityGate.Match.MATCH,
            PrimaryIdentityGate.classifyBody(0.60f, wasLocked = true, config = config),
        )
    }

    @Test
    fun `adaptive body template updates only from confident primary evidence`() {
        val template = FloatArray(PrimaryIdentityMath.BODY_DIM) { index -> if (index == 0) 1f else 0f }
        val candidate = FloatArray(PrimaryIdentityMath.BODY_DIM) { index -> if (index == 1) 1f else 0f }
        val adaptive = AdaptiveBodyTemplate(alpha = 0.1f, minFaceSimilarity = 0.58f)
        adaptive.reset(template)

        assertFalse(
            adaptive.maybeUpdate(
                candidate = candidate,
                faceConfirmed = PrimaryIdentityGate.Match.UNCERTAIN,
                faceSimilarity = 0.7f,
                bodyConfirmed = PrimaryIdentityGate.Match.MATCH,
                anchorNormal = true,
            ),
        )
        assertFalse(
            adaptive.maybeUpdate(
                candidate = candidate,
                faceConfirmed = PrimaryIdentityGate.Match.MATCH,
                faceSimilarity = 0.5f,
                bodyConfirmed = PrimaryIdentityGate.Match.MATCH,
                anchorNormal = true,
            ),
        )
        assertFalse(
            adaptive.maybeUpdate(
                candidate = candidate,
                faceConfirmed = PrimaryIdentityGate.Match.MATCH,
                faceSimilarity = 0.8f,
                bodyConfirmed = PrimaryIdentityGate.Match.MATCH,
                anchorNormal = false,
            ),
        )
        assertTrue(
            adaptive.maybeUpdate(
                candidate = candidate,
                faceConfirmed = PrimaryIdentityGate.Match.MATCH,
                faceSimilarity = 0.8f,
                bodyConfirmed = PrimaryIdentityGate.Match.MATCH,
                anchorNormal = true,
            ),
        )
        val updated = adaptive.current()!!
        assertTrue(updated[0] > 0.9f)
        assertTrue(updated[1] > 0.05f)
        val norm = kotlin.math.sqrt(updated.sumOf { (it * it).toDouble() }).toFloat()
        assertTrue(abs(norm - 1f) < 1e-4f)

        adaptive.reset(template)
        assertTrue(adaptive.current()!!.contentEquals(template))
    }
}
