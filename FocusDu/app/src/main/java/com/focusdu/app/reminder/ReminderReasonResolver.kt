package com.focusdu.app.reminder

import com.focusdu.app.vision.algo.LightClassifier
import com.focusdu.app.vision.protocol.FusionState

/**
 * 将融合状态、光照分类和连续久坐时长映射为具体提醒原因。
 * 同一时刻按 ReminderReason.priority 只选择一个最高优先级原因。
 */
object ReminderReasonResolver {

    fun candidates(
        state: FusionState,
        lightClass: String,
        continuousSittingMs: Long,
    ): Set<ReminderReason> = buildSet {
        when (state) {
            FusionState.DROWSY -> add(ReminderReason.DROWSINESS)
            FusionState.AWAY -> add(ReminderReason.AWAY)
            FusionState.LOOKING_AT_DEVICE -> add(ReminderReason.LOOKING_AT_DEVICE)
            FusionState.DISTRACTED_LEFT -> add(ReminderReason.DISTRACTED_LEFT)
            FusionState.DISTRACTED_RIGHT -> add(ReminderReason.DISTRACTED_RIGHT)
            FusionState.HEAD_DOWN -> add(ReminderReason.HEAD_DOWN)
            FusionState.PASTING -> add(ReminderReason.PASTING)
            FusionState.LEANING_FORWARD -> add(ReminderReason.LEANING_FORWARD)
            FusionState.SHOULDER_TILT -> add(ReminderReason.SHOULDER_TILT)
            FusionState.NEAR -> add(ReminderReason.DISTANCE_NEAR)
            FusionState.NORMAL, FusionState.UNKNOWN -> Unit
        }
        if (state != FusionState.UNKNOWN) {
            when (lightClass) {
                LightClassifier.CLASS_DARK,
                LightClassifier.CLASS_NIGHT,
                -> add(ReminderReason.LIGHT_DARK)
                LightClassifier.CLASS_BACKLIGHT -> add(ReminderReason.LIGHT_BACKLIGHT)
                LightClassifier.CLASS_GLARE,
                LightClassifier.CLASS_UNEVEN,
                -> add(ReminderReason.LIGHT_UNEVEN)
            }
            if (continuousSittingMs > 0L) add(ReminderReason.SEDENTARY)
        }
    }

    fun select(
        state: FusionState,
        lightClass: String,
        continuousSittingMs: Long,
    ): ReminderReason? = candidates(state, lightClass, continuousSittingMs)
        .maxByOrNull { it.priority }
}
