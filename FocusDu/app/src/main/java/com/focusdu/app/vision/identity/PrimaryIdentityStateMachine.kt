package com.focusdu.app.vision.identity

import kotlin.math.hypot

/**
 * X83：主用户身份裁决状态机（唯一裁决源）。
 *
 * 三态：
 * - NO_EVIDENCE：无足够证据（无脸/背景人），不产出主用户数据；
 * - PENDING：有候选但无法唯一裁定（多人同分/新人进入），冻结主用户数据；
 * - PRIMARY_LOCKED：已锁定主用户，持续输出该候选数据。
 *
 * 规则：以脸为准（MISMATCH 禁止升级）；双人需领先 ≥[Config.minMargin] 且连续
 * [Config.lockStreakFrames] 帧才锁定，否则 PENDING；已锁定后短丢 1.2s 内保持，
 * 连续无证据 5 帧或 1.5s 解锁；PENDING 超过 3s 给出 ambiguous_multi。
 *
 * X85 稳定性修复：
 * - 锁定后不再用 FaceLandmarker 的帧内序号 index 认人（两人靠近时序号每帧可能交换），
 *   改为按锁定中心附近的强证据维持；短时换序不会解锁；
 * - 锁定后不会因为画面另一侧出现更高相似度的人脸而立即切换，避免两人换位时标签跳变；
 * - 人脸短丢时允许身体救援候选维持锁定，超过 1.2s 才重新裁决。
 */
class PrimaryIdentityStateMachine(config: Config = Config()) {
    data class Config(
        val minMargin: Float = 0.10f,
        val lockStreakFrames: Int = 3,
        val pendingTimeoutMs: Long = 3_000L,
        val lockFaceLostHoldMs: Long = 1_200L,
        val noEvidenceFrames: Int = 5,
        val noEvidenceHoldMs: Long = 1_500L,
        /** 锁定后判定“仍是同一个人”的中心容差（归一化画面坐标）。 */
        val lockCenterTolerance: Float = 0.22f,
    )

    data class Candidate(
        val index: Int,
        val tier: IdentityEvidenceTier,
        val faceSimilarity: Float? = null,
        val bodySimilarity: Float? = null,
        val anchorOk: Boolean = false,
        val continuity: Float = 0f,
        /** 人脸框中心；用于跨帧关联，null 时退化为按 index 关联（旧调用）。 */
        val centerX: Float? = null,
        val centerY: Float? = null,
    )

    data class Verdict(
        val state: String,
        val primaryIndex: Int? = null,
        val reason: String = "no_primary",
        val candidateCount: Int = 0,
        val runnerUpSimilarity: Float? = null,
        val margin: Float? = null,
        val evidenceTier: String = "none",
    )

    private val cfg = config
    private var state = PrimaryIdentityStates.NO_EVIDENCE
    private var lockedIndex: Int? = null
    private var lockedCenterX: Float? = null
    private var lockedCenterY: Float? = null
    private var lastStrongAtMs = 0L
    private var pendingSinceMs = 0L
    private var noEvidenceSinceMs: Long? = null
    private var noEvidenceFrames = 0
    private var topIndex: Int? = null
    private var topStreak = 0

    fun currentState(): String = state

    fun lockedPrimaryIndex(): Int? = lockedIndex

    fun reset() {
        state = PrimaryIdentityStates.NO_EVIDENCE
        lockedIndex = null
        lockedCenterX = null
        lockedCenterY = null
        lastStrongAtMs = 0L
        pendingSinceMs = 0L
        noEvidenceSinceMs = null
        noEvidenceFrames = 0
        topIndex = null
        topStreak = 0
    }

    fun update(tsMs: Long, candidates: List<Candidate>): Verdict {
        val strong = candidates
            .filter { isStrong(it.tier) }
            .sortedWith(
                compareByDescending<Candidate> { selectionScore(it) }
                    .thenByDescending { it.faceSimilarity ?: -1f },
            )
        val rescue = candidates.filter { it.tier == IdentityEvidenceTier.BODY_RESCUE }

        if (state == PrimaryIdentityStates.PRIMARY_LOCKED) {
            val lockedNow = strongestForLocked(strong)
            if (lockedNow != null) {
                lastStrongAtMs = tsMs
                noEvidenceFrames = 0
                noEvidenceSinceMs = null
                lockedIndex = lockedNow.index
                val centerX = lockedNow.centerX
                val centerY = lockedNow.centerY
                if (centerX != null && centerY != null) {
                    lockedCenterX = centerX
                    lockedCenterY = centerY
                }
                return lockedVerdict(lockedNow, candidates)
            }
            val rescueNow = rescueForLocked(rescue)
            if (rescueNow != null && tsMs - lastStrongAtMs <= cfg.lockFaceLostHoldMs) {
                lockedIndex = rescueNow.index
                return lockedVerdict(rescueNow, candidates, reason = "body_rescue")
            }
            if (tsMs - lastStrongAtMs <= cfg.lockFaceLostHoldMs) {
                return lockedVerdict(
                    candidates.firstOrNull { it.index == lockedIndex },
                    candidates,
                    reason = "body_rescue",
                )
            }
            state = PrimaryIdentityStates.NO_EVIDENCE
            lockedIndex = null
            lockedCenterX = null
            lockedCenterY = null
        }

        if (strong.size == 1) {
            val candidate = strong.first()
            topStreak = if (topIndex == candidate.index) topStreak + 1 else 1
            topIndex = candidate.index
            if (topStreak >= cfg.lockStreakFrames) {
                return lock(tsMs, candidate, candidates)
            }
            return pending(tsMs, candidate, null, candidates, "face_match")
        }
        if (strong.size >= 2) {
            val top = strong[0]
            val second = strong[1]
            val margin = margin(top, second)
            topStreak = if (topIndex == top.index) topStreak + 1 else 1
            topIndex = top.index
            if (margin != null && margin >= cfg.minMargin && topStreak >= cfg.lockStreakFrames) {
                return lock(tsMs, top, candidates)
            }
            return pending(tsMs, top, margin, candidates, "ambiguous_multi")
        }

        topIndex = null
        topStreak = 0
        val since = noEvidenceSinceMs ?: tsMs.also { noEvidenceSinceMs = it }
        noEvidenceFrames++
        if (noEvidenceFrames >= cfg.noEvidenceFrames || tsMs - since >= cfg.noEvidenceHoldMs) {
            state = PrimaryIdentityStates.NO_EVIDENCE
            lockedIndex = null
            lockedCenterX = null
            lockedCenterY = null
        }
        val rescueCandidate = rescue.maxByOrNull { it.faceSimilarity ?: -1f }
        return Verdict(
            state = state,
            primaryIndex = lockedIndex,
            reason = if (rescueCandidate != null) "body_rescue" else "no_primary",
            candidateCount = candidates.count { it.tier != IdentityEvidenceTier.NONE },
            evidenceTier = rescueCandidate?.tier?.name?.lowercase() ?: "none",
        )
    }

    /**
     * 锁定后只接受锁定中心附近的强证据。画面另一侧突然出现的高分人脸不会立刻抢走主用户身份，
     * 超过 [Config.lockFaceLostHoldMs] 仍无附近证据时才解锁并重新走首次锁定流程。
     */
    private fun strongestForLocked(strong: List<Candidate>): Candidate? {
        if (strong.isEmpty()) return null
        val originX = lockedCenterX
        val originY = lockedCenterY
        if (originX == null || originY == null) {
            return strong.maxByOrNull { selectionScore(it) }
        }
        val nearby = strong.filter { candidate ->
            val distance = distanceToLocked(candidate)
            distance != null && distance <= cfg.lockCenterTolerance
        }
        if (nearby.isEmpty()) return null
        return nearby.maxByOrNull { selectionScore(it) }
    }

    private fun rescueForLocked(rescue: List<Candidate>): Candidate? {
        if (rescue.isEmpty()) return null
        if (lockedCenterX == null || lockedCenterY == null) return rescue.first()
        return rescue.minByOrNull { distanceToLocked(it) ?: Float.MAX_VALUE }
    }

    private fun distanceToLocked(candidate: Candidate): Float? {
        val x = candidate.centerX ?: return null
        val y = candidate.centerY ?: return null
        val originX = lockedCenterX ?: return null
        val originY = lockedCenterY ?: return null
        return hypot((x - originX).toDouble(), (y - originY).toDouble()).toFloat()
    }

    private fun lock(tsMs: Long, candidate: Candidate, candidates: List<Candidate>): Verdict {
        state = PrimaryIdentityStates.PRIMARY_LOCKED
        lockedIndex = candidate.index
        lockedCenterX = candidate.centerX
        lockedCenterY = candidate.centerY
        lastStrongAtMs = tsMs
        pendingSinceMs = 0L
        noEvidenceSinceMs = null
        noEvidenceFrames = 0
        return lockedVerdict(candidate, candidates)
    }

    private fun lockedVerdict(
        locked: Candidate?,
        candidates: List<Candidate>,
        reason: String = "face_match",
    ): Verdict {
        val strong = candidates.filter { isStrong(it.tier) }
        val runnerUp = strong.firstOrNull { it.index != locked?.index }?.faceSimilarity
        val margin = locked?.let { lockedCandidate ->
            strong.firstOrNull { it.index != lockedCandidate.index }?.let { margin(lockedCandidate, it) }
        }
        return Verdict(
            state = PrimaryIdentityStates.PRIMARY_LOCKED,
            primaryIndex = locked?.index ?: lockedIndex,
            reason = when {
                locked?.tier == IdentityEvidenceTier.FACE_BODY_MATCH -> "face_body_match"
                else -> reason
            },
            candidateCount = candidates.count { it.tier != IdentityEvidenceTier.NONE },
            runnerUpSimilarity = runnerUp,
            margin = margin,
            evidenceTier = locked?.tier?.name?.lowercase() ?: "none",
        )
    }

    private fun pending(
        tsMs: Long,
        top: Candidate,
        margin: Float?,
        candidates: List<Candidate>,
        reason: String,
    ): Verdict {
        if (state != PrimaryIdentityStates.PENDING) {
            state = PrimaryIdentityStates.PENDING
            pendingSinceMs = tsMs
        }
        val strong = candidates.filter { isStrong(it.tier) }
        val runnerUp = strong.firstOrNull { it.index != top.index }?.faceSimilarity
        val settledReason = if (tsMs - pendingSinceMs >= cfg.pendingTimeoutMs) {
            "ambiguous_multi"
        } else {
            reason
        }
        return Verdict(
            state = PrimaryIdentityStates.PENDING,
            primaryIndex = null,
            reason = settledReason,
            candidateCount = candidates.count { it.tier != IdentityEvidenceTier.NONE },
            runnerUpSimilarity = runnerUp,
            margin = margin,
            evidenceTier = top.tier.name.lowercase(),
        )
    }

    private fun margin(a: Candidate, b: Candidate): Float? {
        val first = a.faceSimilarity ?: return null
        val second = b.faceSimilarity ?: return null
        return first - second
    }

    private fun isStrong(tier: IdentityEvidenceTier): Boolean =
        tier == IdentityEvidenceTier.FACE_MATCH || tier == IdentityEvidenceTier.FACE_BODY_MATCH

    /** 与引擎候选打分保持一致：以脸为主，锚点与连续性只在分差很小时辅助排序。 */
    private fun selectionScore(candidate: Candidate): Float =
        tierRank(candidate.tier) * 10f +
            (candidate.faceSimilarity ?: -1f) * 0.5f +
            (if (candidate.anchorOk) 0.35f else 0f) +
            candidate.continuity.coerceIn(0f, 1f) * 0.4f

    private fun tierRank(tier: IdentityEvidenceTier): Int = when (tier) {
        IdentityEvidenceTier.FACE_BODY_MATCH -> 2
        IdentityEvidenceTier.FACE_MATCH -> 1
        else -> 0
    }
}