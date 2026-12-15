package com.focusdu.app.vision.identity

import kotlin.math.hypot

/** X68：最多保留最近 3 次身份结果，至少 2 次一致才确认，避免单帧抖动。 */
class IdentityTemporalWindow(
    private val windowSize: Int = 3,
    private val minVotes: Int = 2,
) {
    private val history = ArrayDeque<PrimaryIdentityGate.Match>()
    private var lastConfirmed = PrimaryIdentityGate.Match.UNCERTAIN

    fun add(result: PrimaryIdentityGate.Match): PrimaryIdentityGate.Match {
        history.addLast(result)
        while (history.size > windowSize) history.removeFirst()
        val matches = history.count { it == PrimaryIdentityGate.Match.MATCH }
        val mismatches = history.count { it == PrimaryIdentityGate.Match.MISMATCH }
        lastConfirmed = when {
            matches >= minVotes -> PrimaryIdentityGate.Match.MATCH
            mismatches >= minVotes -> PrimaryIdentityGate.Match.MISMATCH
            history.size >= windowSize -> PrimaryIdentityGate.Match.UNCERTAIN
            else -> PrimaryIdentityGate.Match.UNCERTAIN
        }
        return lastConfirmed
    }

    fun confirmed(): PrimaryIdentityGate.Match = lastConfirmed

    fun reset() {
        history.clear()
        lastConfirmed = PrimaryIdentityGate.Match.UNCERTAIN
    }
}

/** X68：身份相似度为主，位置锚点和上一帧连续性只作为候选排序的辅助分。 */
object PrimaryCandidateSelector {
    data class Candidate(
        val index: Int,
        val match: PrimaryIdentityGate.Match,
        val similarity: Float?,
        val anchorOk: Boolean,
        val continuity: Float,
    )

    fun choose(candidates: List<Candidate>): Candidate? = candidates.maxByOrNull(::score)

    fun shouldEvaluateSecondCandidate(
        multiCandidatesPresent: Boolean,
        effectiveFps: Float,
        minFps: Float = 4f,
    ): Boolean = multiCandidatesPresent && effectiveFps >= minFps

    fun score(candidate: Candidate): Float = when (candidate.match) {
        PrimaryIdentityGate.Match.MATCH -> 10f
        PrimaryIdentityGate.Match.UNCERTAIN -> 3f
        PrimaryIdentityGate.Match.MISMATCH -> 0f
    } + ((candidate.similarity ?: 0f).coerceIn(-1f, 1f) * 0.5f) +
        (if (candidate.anchorOk) 0.35f else 0f) +
        (candidate.continuity.coerceIn(0f, 1f) * 0.4f)

    fun continuityScore(
        centerX: Float?,
        centerY: Float?,
        previous: Point2?,
        maxDistance: Float = 0.55f,
    ): Float {
        if (centerX == null || centerY == null || previous == null) return 0f
        val distance = hypot(
            (centerX - previous.x).toDouble(),
            (centerY - previous.y).toDouble(),
        ).toFloat()
        return (1f - distance / maxDistance).coerceIn(0f, 1f)
    }
}

/** X68：只在会话内缓慢更新上半身模板；重启、重新校准或新一轮专注后恢复校准模板。 */
class AdaptiveBodyTemplate(
    private val alpha: Float = 0.05f,
    private val minFaceSimilarity: Float = 0.58f,
) {
    private var template: FloatArray? = null

    fun reset(initial: FloatArray?) {
        template = initial?.copyOf()
    }

    fun current(): FloatArray? = template

    fun maybeUpdate(
        candidate: FloatArray?,
        faceConfirmed: PrimaryIdentityGate.Match,
        faceSimilarity: Float?,
        bodyConfirmed: PrimaryIdentityGate.Match,
        anchorNormal: Boolean,
    ): Boolean {
        val current = template ?: return false
        if (candidate == null || candidate.size != PrimaryIdentityMath.BODY_DIM) return false
        if (faceConfirmed != PrimaryIdentityGate.Match.MATCH) return false
        if ((faceSimilarity ?: 0f) < minFaceSimilarity) return false
        if (bodyConfirmed != PrimaryIdentityGate.Match.MATCH || !anchorNormal) return false
        val step = alpha.coerceIn(0.01f, 0.2f)
        val mixed = FloatArray(PrimaryIdentityMath.BODY_DIM) { index ->
            current[index] * (1f - step) + candidate[index] * step
        }
        template = PrimaryIdentityMath.l2Normalize(mixed)
        return true
    }
}
