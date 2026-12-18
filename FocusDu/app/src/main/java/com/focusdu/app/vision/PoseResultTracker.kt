package com.focusdu.app.vision

import com.focusdu.app.vision.protocol.PoseDiagnosticStatus
import com.focusdu.app.vision.protocol.PoseDiagnostics

/**
 * X80：按 Pose 结果到达 App 的时间判断新鲜度，而不是比较 Face/Pose 两套异步模型的帧时间戳。
 *
 * - 最近一次 Pose 回调超过 [RESULT_FRESH_MS] 未到达：暂无新结果；
 * - 最近一次回调为空结果，但上一帧有效人体结果仍在 [RESULT_HOLD_MS] 内：短时沿用；
 * - 校准/身份采集阶段允许 [allowHold=false]，不向基线或训练帧提供缓存结果。
 */
internal class PoseResultTracker<T>(
    private val freshMs: Long = RESULT_FRESH_MS,
    private val holdMs: Long = RESULT_HOLD_MS,
) {
    data class Resolved<T>(
        val candidates: List<T>,
        val diagnostics: PoseDiagnostics,
        val usingHeldCandidates: Boolean,
    )

    private data class Snapshot<T>(
        val receivedAtMs: Long,
        val diagnostics: PoseDiagnostics,
        val candidates: List<T>,
    )

    private var latest: Snapshot<T>? = null
    private var lastPerson: Snapshot<T>? = null
    private var lastCandidates: Snapshot<T>? = null

    @Synchronized
    fun onPoseResult(
        receivedAtMs: Long,
        diagnostics: PoseDiagnostics,
        candidates: List<T>,
    ) {
        val snapshot = Snapshot(receivedAtMs, diagnostics, candidates)
        latest = snapshot
        if (diagnostics.personDetected) lastPerson = snapshot
        if (candidates.isNotEmpty()) lastCandidates = snapshot
    }

    @Synchronized
    fun resolve(
        nowMs: Long,
        allowHold: Boolean,
        sceneHasPerson: Boolean,
    ): Resolved<T> {
        val current = latest
        if (current == null || nowMs - current.receivedAtMs > freshMs) {
            return Resolved(
                candidates = emptyList(),
                diagnostics = PoseDiagnostics(status = PoseDiagnosticStatus.NO_RESULT),
                usingHeldCandidates = false,
            )
        }
        if (current.diagnostics.personDetected) {
            if (current.candidates.isNotEmpty()) {
                return Resolved(
                    candidates = current.candidates,
                    diagnostics = current.diagnostics,
                    usingHeldCandidates = false,
                )
            }
            val heldCandidates = if (allowHold) {
                lastCandidates?.takeIf { nowMs - it.receivedAtMs <= holdMs }?.candidates.orEmpty()
            } else {
                emptyList()
            }
            return Resolved(
                candidates = heldCandidates,
                diagnostics = current.diagnostics,
                usingHeldCandidates = heldCandidates.isNotEmpty(),
            )
        }

        val cachedPerson = lastPerson
        if (allowHold && cachedPerson != null && nowMs - cachedPerson.receivedAtMs <= holdMs) {
            return Resolved(
                candidates = cachedPerson.candidates,
                diagnostics = cachedPerson.diagnostics.copy(status = PoseDiagnosticStatus.HOLDING_LAST),
                usingHeldCandidates = cachedPerson.candidates.isNotEmpty(),
            )
        }
        val status = if (sceneHasPerson) {
            PoseDiagnosticStatus.NO_PERSON
        } else {
            PoseDiagnosticStatus.SCENE_NO_PERSON
        }
        return Resolved(
            candidates = emptyList(),
            diagnostics = PoseDiagnostics(status = status),
            usingHeldCandidates = false,
        )
    }

    @Synchronized
    fun reset() {
        latest = null
        lastPerson = null
        lastCandidates = null
    }

    companion object {
        const val RESULT_FRESH_MS = 1_000L
        const val RESULT_HOLD_MS = 800L
    }
}
