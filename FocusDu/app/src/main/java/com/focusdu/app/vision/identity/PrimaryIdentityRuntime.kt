package com.focusdu.app.vision.identity

import kotlin.math.hypot

/**
 * X68/X83：时间窗口投票。
 * 进入：最近 3 帧至少 2 帧 MATCH；退出：已锁定时需连续 5 帧或 1.5s 非 MATCH 才降级，避免单帧抖动。
 */
class IdentityTemporalWindow(
    private val windowSize: Int = 3,
    private val minVotes: Int = 2,
    private val exitFrames: Int = 5,
    private val exitHoldMs: Long = 1_500L,
) {
    private val history = ArrayDeque<PrimaryIdentityGate.Match>()
    private var lastConfirmed = PrimaryIdentityGate.Match.UNCERTAIN
    private var exitSinceMs: Long? = null
    private var consecutiveMismatch = 0

    fun add(
        result: PrimaryIdentityGate.Match,
        tsMs: Long = 0L,
        wasLocked: Boolean = false,
    ): PrimaryIdentityGate.Match {
        history.addLast(result)
        while (history.size > windowSize) history.removeFirst()
        if (result == PrimaryIdentityGate.Match.MISMATCH) {
            consecutiveMismatch++
        } else if (result == PrimaryIdentityGate.Match.MATCH) {
            consecutiveMismatch = 0
        }
        if (wasLocked) {
            when (result) {
                PrimaryIdentityGate.Match.MATCH -> {
                    exitSinceMs = null
                    lastConfirmed = PrimaryIdentityGate.Match.MATCH
                }

                else -> {
                    val since = exitSinceMs ?: tsMs.also { exitSinceMs = it }
                    val exit = consecutiveMismatch >= exitFrames || tsMs - since >= exitHoldMs
                    if (exit) {
                        lastConfirmed = PrimaryIdentityGate.Match.MISMATCH
                        exitSinceMs = null
                    } else {
                        lastConfirmed = PrimaryIdentityGate.Match.MATCH
                    }
                }
            }
            return lastConfirmed
        }
        val matches = history.count { it == PrimaryIdentityGate.Match.MATCH }
        val mismatches = history.count { it == PrimaryIdentityGate.Match.MISMATCH }
        lastConfirmed = when {
            matches >= minVotes -> PrimaryIdentityGate.Match.MATCH
            mismatches >= minVotes -> PrimaryIdentityGate.Match.MISMATCH
            else -> PrimaryIdentityGate.Match.UNCERTAIN
        }
        exitSinceMs = null
        return lastConfirmed
    }

    fun confirmed(): PrimaryIdentityGate.Match = lastConfirmed

    fun reset() {
        history.clear()
        lastConfirmed = PrimaryIdentityGate.Match.UNCERTAIN
        exitSinceMs = null
        consecutiveMismatch = 0
    }
}

/**
 * X85：锁定后只允许“锁定中心附近的那个候选”使用退出阈值（脸 0.36 / 半身 0.50）。
 * 其他候选一律使用进入阈值（脸 0.50 / 半身 0.72），避免室友站得近或站到镜头前时
 * 因 0.36 的低阈值被误判为主用户。
 */
object PrimaryIdentityCandidatePolicy {
    data class CandidateInfo(
        val index: Int,
        val centerX: Float?,
        val centerY: Float?,
        val similarity: Float?,
    )

    fun trackedPrimaryIndex(
        locked: Boolean,
        lockedCenter: Point2?,
        candidates: List<CandidateInfo>,
        maxDistance: Float = 0.22f,
    ): Int? {
        if (!locked || lockedCenter == null || candidates.isEmpty()) return null
        val within = candidates.mapNotNull { candidate ->
            val x = candidate.centerX ?: return@mapNotNull null
            val y = candidate.centerY ?: return@mapNotNull null
            val distance = hypot((x - lockedCenter.x).toDouble(), (y - lockedCenter.y).toDouble())
                .toFloat()
            if (distance <= maxDistance) candidate to distance else null
        }
        if (within.isEmpty()) return null
        // 同一位置附近有多张脸时取相似度更高者，分差并列时取中心更近者。
        return within.sortedWith(
            compareByDescending<Pair<CandidateInfo, Float>> { it.first.similarity ?: -1f }
                .thenBy { it.second },
        ).first().first.index
    }
}

/** X68/X83：身份相似度为主，位置锚点和上一帧连续性只作为候选排序的辅助分。 */
object PrimaryCandidateSelector {
    data class Candidate(
        val index: Int,
        val match: PrimaryIdentityGate.Match,
        val similarity: Float?,
        val anchorOk: Boolean,
        val continuity: Float,
        /** X83：人脸相似度（分差计算用），缺省与 similarity 一致 */
        val faceSimilarity: Float? = similarity,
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

    /**
     * X83 证据分级：以脸为准。
     * - 人脸 MISMATCH → BACKGROUND，禁止上半身升级；
     * - 仅人脸 UNCERTAIN 且上半身严格匹配 + 锚点正常 → BODY_RESCUE（只维持在场）；
     * - 模型不可用 → NONE（调用方退回几何模式）。
     */
    fun evidenceTier(
        faceMatch: PrimaryIdentityGate.Match,
        bodyMatch: PrimaryIdentityGate.Match,
        faceModelAvailable: Boolean,
        bodyModelAvailable: Boolean,
        anchorOk: Boolean,
    ): IdentityEvidenceTier = when {
        !faceModelAvailable || !bodyModelAvailable -> IdentityEvidenceTier.NONE
        faceMatch == PrimaryIdentityGate.Match.MISMATCH -> IdentityEvidenceTier.BACKGROUND
        faceMatch == PrimaryIdentityGate.Match.MATCH &&
            bodyMatch == PrimaryIdentityGate.Match.MATCH && anchorOk -> IdentityEvidenceTier.FACE_BODY_MATCH

        faceMatch == PrimaryIdentityGate.Match.MATCH -> IdentityEvidenceTier.FACE_MATCH
        faceMatch == PrimaryIdentityGate.Match.UNCERTAIN &&
            bodyMatch == PrimaryIdentityGate.Match.MATCH && anchorOk -> IdentityEvidenceTier.BODY_RESCUE

        else -> IdentityEvidenceTier.NONE
    }

    /** X83：前两名候选人的人脸相似度分差。 */
    fun margin(top: Candidate, second: Candidate): Float? {
        val topSimilarity = top.faceSimilarity ?: return null
        val secondSimilarity = second.faceSimilarity ?: return null
        return topSimilarity - secondSimilarity
    }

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
