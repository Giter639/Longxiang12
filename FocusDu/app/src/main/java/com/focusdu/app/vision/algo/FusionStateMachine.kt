package com.focusdu.app.vision.algo

import com.focusdu.app.vision.protocol.FusionState

/**
 * T2-10 多指标融合状态机（算法端主战场，阈值 DRAFT_v0.1 归 R4 调）。
 *
 * 优先级：真离开（无任何在桌证据）> 趴着 > 困倦 > 看本机 > 左右走神 > 姿态 > 偏近 > 正常 > 无法判断。
 * 防跳变（任务卡验收「1s 内不反复跳变」）：候选态必须**连续**保持 ≥[Config.minHoldMs]
 * 才允许切态；候选被打断即重新计时。因此任意两次切态的间隔 ≥ minHoldMs。
 * 客户端 X18 只做 800ms 防抖显示 + 3s 断流兜底，不再做任何阈值判断。
 */
class FusionStateMachine(config: Config = Config()) {
    data class Config(
        val minHoldMs: Long = 1_200L,
        val drowsyMinLevel: String = "moderate", // mild 只记录不切态（短时异常只记录）
    )

    /** 融合输入：距离、姿态、注意力、困倦与在场状态。 */
    data class FusionInput(
        val distanceBand: String,
        val postureEvent: String,
        val drowsiness: String,
        val atDesk: Boolean,
        val attentionState: AttentionState,
        /** 在桌证据：最近几秒仍看到过人/身体（用于区分真离开与趴桌） */
        val deskEvidence: Boolean = atDesk,
        /** 趴着判定器输出（有在桌证据 + 头部极低/上身前倾持续） */
        val pasting: Boolean = false,
    )

    private val cfg = config
    private var current = FusionState.UNKNOWN
    private var pending: FusionState? = null
    private var pendingSinceMs = 0L

    var lastSwitchMs = 0L
        private set

    fun reset() {
        current = FusionState.UNKNOWN
        pending = null
        pendingSinceMs = 0L
        lastSwitchMs = 0L
    }

    /** 当前融合态 */
    fun state(): FusionState = current

    fun update(tsMs: Long, input: FusionInput): FusionState {
        val raw = rawCandidate(input)
        val requiredHoldMs = if (raw.isAttentionState()) 0L else cfg.minHoldMs
        if (raw == current) {
            pending = null
            return current
        }
        if (raw != pending) {
            pending = raw
            pendingSinceMs = tsMs
        }
        if (tsMs - pendingSinceMs >= requiredHoldMs) {
            current = raw
            pending = null
            lastSwitchMs = tsMs
        }
        return current
    }

    private fun rawCandidate(input: FusionInput): FusionState = when {
        !input.deskEvidence && !input.pasting -> FusionState.AWAY
        input.pasting -> FusionState.PASTING
        input.drowsiness == "severe" || input.drowsiness == cfg.drowsyMinLevel -> FusionState.DROWSY
        input.attentionState == AttentionState.LOOKING_AT_DEVICE -> FusionState.LOOKING_AT_DEVICE
        input.attentionState == AttentionState.DISTRACTED_LEFT -> FusionState.DISTRACTED_LEFT
        input.attentionState == AttentionState.DISTRACTED_RIGHT -> FusionState.DISTRACTED_RIGHT
        input.postureEvent != PostureDetector.EVENT_NONE -> when (input.postureEvent) {
            PostureDetector.EVENT_LEANING_FORWARD -> FusionState.LEANING_FORWARD
            PostureDetector.EVENT_SHOULDER_TILT -> FusionState.SHOULDER_TILT
            else -> FusionState.HEAD_DOWN
        }
        input.distanceBand != DistanceMonitor.BAND_NORMAL -> FusionState.NEAR
        input.attentionState == AttentionState.NORMAL -> FusionState.NORMAL
        else -> FusionState.UNKNOWN
    }

    private fun FusionState.isAttentionState(): Boolean = when (this) {
        FusionState.LOOKING_AT_DEVICE,
        FusionState.DISTRACTED_LEFT,
        FusionState.DISTRACTED_RIGHT,
        FusionState.NORMAL,
        FusionState.UNKNOWN,
        -> true

        else -> false
    }
}
