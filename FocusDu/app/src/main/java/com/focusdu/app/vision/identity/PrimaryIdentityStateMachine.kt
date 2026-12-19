package com.focusdu.app.vision.identity

/**
 * X83：主用户身份裁决状态机（唯一裁决源）。
 *
 * 三态：
 * - NO_EVIDENCE：无足够证据（无脸/背景人），不产出主用户数据；
 * - PENDING：有候选但无法唯一裁定（多人同分/新人进入），冻结主用户数据；
 * - PRIMARY_LOCKED：已锁定主用户，持续输出该候选数据。
 *
 * 规则：以脸为准（MISMATCH 候选禁止升级）；双人需领先 ≥[Config.minMargin] 且连续
 * [Config.lockStreakFrames] 帧才锁定，否则 PENDING；已锁定后短丢 1.2s 内保持，
 * 连续无证据 5 帧或 1.5s 解锁；PENDING 超过 3s 给出 ambiguous_multi。
 */
class PrimaryIdentityStateMachine(config: Config = Config()) {
    data class Config(
        val minMargin: Float = 0.10f,
        val lockStreakFrames: Int = 3,
        val pendingTimeoutMs: Long = 3_000L,
        val lockFaceLostHoldMs: Long = 1_200L,
        val noEvidenceFrames: Int = 5,
        val noEvidenceHoldMs: Long = 1_500L,
    )

    data class Candidate(
        val index: Int,
        val tier: IdentityEvidenceTier,
        val faceSimilarity: Float? = null,
        val bodySimilarity: Float? = null,
        val anchorOk: Boolean = false,
        val continuity: Float = 0f,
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
                compareByDescending<Candidate> { tierRank(it.tier) }
                    .thenByDescending { it.faceSimilarity ?: -1f },
            )
        val rescue = candidates.filter { it.tier == IdentityEvidenceTier.BODY_RESCUE }

        if (state == PrimaryIdentityStates.PRIMARY_LOCKED) {
            val locked = candidates.firstOrNull { it.index == lockedIndex }
            val lockedStrong = locked != null && isStrong(locked.tier)
            val lockedRescue = locked != null && locked.tier == IdentityEvidenceTier.BODY_RESCUE
            if (lockedStrong) {
                lastStrongAtMs = tsMs
                noEvidenceFrames = 0
                return lockedVerdict(locked, candidates)
            }
            if (lockedRescue && tsMs - lastStrongAtMs <= cfg.lockFaceLostHoldMs) {
                return lockedVerdict(locked, candidates, reason = "body_rescue")
            }
            if (tsMs - lastStrongAtMs <= cfg.lockFaceLostHoldMs) {
                return lockedVerdict(locked, candidates, reason = "body_rescue")
            }
            state = PrimaryIdentityStates.NO_EVIDENCE
            lockedIndex = null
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

    private fun lock(tsMs: Long, candidate: Candidate, candidates: List<Candidate>): Verdict {
        state = PrimaryIdentityStates.PRIMARY_LOCKED
        lockedIndex = candidate.index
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
            primaryIndex = lockedIndex,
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

    private fun tierRank(tier: IdentityEvidenceTier): Int = when (tier) {
        IdentityEvidenceTier.FACE_BODY_MATCH -> 2
        IdentityEvidenceTier.FACE_MATCH -> 1
        else -> 0
    }
}