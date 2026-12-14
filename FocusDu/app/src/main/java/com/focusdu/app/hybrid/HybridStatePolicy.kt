package com.focusdu.app.hybrid

import com.focusdu.app.vision.protocol.FusionState

/**
 * 规则 + 模型路由。第一阶段只用于影子对比，不修改界面状态。
 */
object HybridStatePolicy {
    const val DEFAULT_CONFIDENCE = 0.65f

    fun shadowDecision(ruleState: FusionState): FusionState = ruleState

    fun routedDecision(
        ruleState: FusionState,
        prediction: HybridTemporalModel.Prediction?,
        confidenceThreshold: Float = DEFAULT_CONFIDENCE,
    ): FusionState {
        if (prediction == null || prediction.confidence < confidenceThreshold) return ruleState

        // 缺校准、相机异常和确定性规则状态始终由规则接管。
        if (ruleState == FusionState.UNKNOWN ||
            ruleState == FusionState.AWAY ||
            ruleState == FusionState.NEAR ||
            ruleState == FusionState.LEANING_FORWARD ||
            ruleState == FusionState.SHOULDER_TILT ||
            ruleState == FusionState.LOOKING_AT_DEVICE
        ) {
            return ruleState
        }

        return when (prediction.label) {
            "head_down" -> FusionState.HEAD_DOWN
            "distracted_left" -> FusionState.DISTRACTED_LEFT
            "distracted_right" -> FusionState.DISTRACTED_RIGHT
            "drowsy" -> FusionState.DROWSY
            "normal" -> if (ruleState == FusionState.NORMAL) FusionState.NORMAL else ruleState
            // 离开类模型明显弱于规则，不接管。
            "away" -> ruleState
            else -> ruleState
        }
    }
}

/** 只有连续 [required] 次模型判断一致且达到置信度时才允许输出。 */
class HybridStablePredictionGate(
    private val required: Int = 4,
    private val confidenceThreshold: Float = HybridStatePolicy.DEFAULT_CONFIDENCE,
) {
    private var pendingLabel: String? = null
    private var pendingCount = 0
    private var accepted: HybridTemporalModel.Prediction? = null

    fun offer(prediction: HybridTemporalModel.Prediction?): HybridTemporalModel.Prediction? {
        if (prediction == null || prediction.confidence < confidenceThreshold) {
            reset()
            return null
        }
        if (prediction.label == pendingLabel) {
            pendingCount++
        } else {
            pendingLabel = prediction.label
            pendingCount = 1
        }
        if (pendingCount >= required) accepted = prediction
        return accepted
    }

    fun reset() {
        pendingLabel = null
        pendingCount = 0
        accepted = null
    }
}
