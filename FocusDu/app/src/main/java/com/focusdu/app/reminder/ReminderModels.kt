package com.focusdu.app.reminder

/**
 * 分级提醒引擎（T3-03）的数据模型。
 * 输入是 R4 算法侧已确认的风险事件（多帧确认、起止误差≤1s），客户端不再做阈值判断。
 */
enum class RiskType { DISTANCE, POSTURE, DROWSINESS, LIGHT, SEDENTARY, OFF_SCREEN }

enum class RiskLevel { LIGHT, MODERATE, SEVERE }

/**
 * 具体提醒原因。RiskType 继续用于报告和历史口径，ReminderReason 用于冷却、文案和语音。
 * priority 越大越优先；同一时刻只提醒最高优先级原因，避免连续播报多条语音。
 */
enum class ReminderReason(
    val riskType: RiskType,
    val priority: Int,
    val persistMs: Long,
) {
    DROWSINESS(RiskType.DROWSINESS, 120, 13_000L),
    AWAY(RiskType.OFF_SCREEN, 110, 10_000L),
    LOOKING_AT_DEVICE(RiskType.OFF_SCREEN, 100, 20_000L),
    DISTRACTED_LEFT(RiskType.OFF_SCREEN, 90, 15_000L),
    DISTRACTED_RIGHT(RiskType.OFF_SCREEN, 90, 15_000L),
    HEAD_DOWN(RiskType.POSTURE, 80, 15_000L),
    PASTING(RiskType.POSTURE, 75, 15_000L),
    LEANING_FORWARD(RiskType.POSTURE, 70, 15_000L),
    SHOULDER_TILT(RiskType.POSTURE, 60, 15_000L),
    DISTANCE_NEAR(RiskType.DISTANCE, 50, 20_000L),
    LIGHT_DARK(RiskType.LIGHT, 40, 25_000L),
    LIGHT_BACKLIGHT(RiskType.LIGHT, 39, 25_000L),
    LIGHT_UNEVEN(RiskType.LIGHT, 38, 25_000L),
    SEDENTARY(RiskType.SEDENTARY, 30, 30 * 60_000L + 5_000L),
    CAMERA_MOVED(RiskType.OFF_SCREEN, 1_000, 2_000L),
}

data class RiskEvent(
    val type: RiskType,
    val level: RiskLevel,
    val startMs: Long,      // 单调时钟：事件开始
    val durationMs: Long,   // 事件持续时长
    val reason: ReminderReason? = null,
)

enum class ReminderAction {
    LOG_ONLY,              // 短时异常只记录（验收硬规则）
    REMIND,                // 边缘提示
    DEFER_TO_REST,         // 延后到休息阶段
    COOLDOWN_SUPPRESSED,   // 具体原因冷却期压制（默认 90s）
    SNOOZE_SUPPRESSED,     // 用户延后窗口内压制
    CAP_SUPPRESSED,        // 显式启用次数上限时的窗口压制（默认关闭）
    EDGE_SUPPRESSED,       // 同一持续事件重复压制（边缘触发）
    SILENT_LOGGED,         // 静默模式只记录
}

data class ReminderDecision(
    val event: RiskEvent,
    val action: ReminderAction,
    val rule: String,           // 命中的规则名，答辩可解释性用
    val reminderId: String? = null,
)

data class ReminderPolicy(
    /** 持续低于该时长的异常只记录不提醒（毫秒）——「短时异常只记录」 */
    val persistMsByType: Map<RiskType, Long> = mapOf(
        RiskType.DISTANCE to 20_000L,
        RiskType.POSTURE to 15_000L,
        RiskType.DROWSINESS to 13_000L,
        RiskType.LIGHT to 25_000L,
        RiskType.SEDENTARY to 30 * 60_000L + 5_000L,
        RiskType.OFF_SCREEN to 10_000L,
    ),
    val cooldownMs: Long = 90_000L,            // 每个具体原因单独冷却 1.5min
    val snoozeMs: Long = 60_000L,              // 用户「延后」窗口
    val capPerWindow: Int? = null,              // 默认不限制全局次数；显式配置时仍可启用
    val capWindowMs: Long = 25 * 60_000L,
    val episodeGapMs: Long = 5_000L,           // 同类型间隔 ≤5s 视为同一持续事件
) {
    fun persistMsFor(event: RiskEvent): Long =
        event.reason?.persistMs ?: persistMsByType[event.type] ?: 15_000L

    fun reasonFor(event: RiskEvent): ReminderReason = event.reason ?: when (event.type) {
        RiskType.DISTANCE -> ReminderReason.DISTANCE_NEAR
        RiskType.POSTURE -> ReminderReason.HEAD_DOWN
        RiskType.DROWSINESS -> ReminderReason.DROWSINESS
        RiskType.LIGHT -> when (event.level) {
            RiskLevel.LIGHT -> ReminderReason.LIGHT_DARK
            RiskLevel.MODERATE -> ReminderReason.LIGHT_BACKLIGHT
            RiskLevel.SEVERE -> ReminderReason.LIGHT_UNEVEN
        }
        RiskType.SEDENTARY -> ReminderReason.SEDENTARY
        RiskType.OFF_SCREEN -> ReminderReason.AWAY
    }
}
