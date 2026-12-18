package com.focusdu.app.report

import com.focusdu.app.core.EventTypes
import com.focusdu.app.core.MonotonicClock
import com.focusdu.app.core.TrackEvent
import com.focusdu.app.pomodoro.Phase
import com.focusdu.app.track.Tracker
import com.focusdu.app.vision.protocol.FusionState

/**
 * T3-04 休息恢复校验：休息期间累计「离开屏幕/起身」时长，
 * 休息结束时结算结论（是否有效休息）→ 埋点 REST_VALIDATED 写入报告数据链，
 * 并供 P09 休息页展示恢复校验结果。
 * 有效判定口径：离开屏幕累计 ≥ MetricDefs.EFFECTIVE_REST_MIN_MS（60s）。
 *
 * 累计方式：状态 enter/exit 结算（内部对重复状态去重，累计结果与采样频率无关）。
 * 补充：真机上休息时用户常把手机放桌上、屏幕熄灭或切到后台，此时相机停流收不到视觉状态，
 * 但“屏幕不在前台”本身就代表离开屏幕，同样计入离屏时长（与视觉 AWAY 取并集，不重复计时）。
 * 单线程使用（容器主线程 scope）。
 */
class RestValidator(
    private val clock: MonotonicClock,
    private val tracker: Tracker,
) {
    data class RestCheckResult(
        val breakMs: Long,
        val awayMs: Long,
        val effective: Boolean,
        val summary: String,
    )

    private var inBreak = false
    private var breakStartMs = 0L
    private var awayMs = 0L
    private var lastState: FusionState? = null
    private var lastResult: RestCheckResult? = null

    /** 屏幕/应用是否在前台可交互（由 Activity 生命周期驱动）；熄灭或退到后台也算离开屏幕 */
    private var screenActive = true

    /** 当前是否正在累计一段离屏时间（视觉 AWAY 或屏幕不在前台），以及该段起点 */
    private var awayCounting = false
    private var awaySinceMs = 0L

    private fun isAway(s: FusionState) = s == FusionState.AWAY

    private fun awayNow(): Boolean =
        inBreak && (!screenActive || (lastState != null && isAway(lastState!!)))

    /** 按当前是否离屏刷新累计段：进入离屏记起点，退出时把这一段并入 awayMs */
    private fun refreshAway(now: Long) {
        val away = awayNow()
        if (away && !awayCounting) {
            awayCounting = true
            awaySinceMs = now
        } else if (!away && awayCounting) {
            awayMs += (now - awaySinceMs).coerceAtLeast(0)
            awayCounting = false
        }
    }

    /** 容器接线：番茄相位变化（BREAK 开始计时，离开 BREAK 结算） */
    fun onPhase(phase: Phase, sessionId: Long) {
        val now = clock.nowMs()
        when (phase) {
            Phase.BREAK -> {
                inBreak = true
                breakStartMs = now
                awayMs = 0L
                lastState = null
                awayCounting = false
                refreshAway(now)
            }
            else -> if (inBreak) {
                inBreak = false
                lastState = null
                refreshAway(now)   // 离开休息：把仍在进行的一段离屏时长结算掉
                awayCounting = false
                settle(sessionId, now)
            }
        }
    }

    /** 容器接线：实时状态流（重复状态自动去重，仅状态切换时结算上一段） */
    fun onVisionState(state: FusionState) {
        if (!inBreak) {
            lastState = state
            return
        }
        if (state == lastState) return
        val now = clock.nowMs()
        lastState = state
        refreshAway(now)
    }

    /**
     * Activity 前后台变化：休息期间屏幕熄灭/切到后台时相机停流、收不到视觉 AWAY，
     * 用“不在前台”补上这段离屏时间；回到前台后停止计入。
     */
    fun onScreenActive(active: Boolean) {
        if (screenActive == active) return
        screenActive = active
        refreshAway(clock.nowMs())
    }

    private fun settle(sessionId: Long, now: Long) {
        lastState = null
        val breakMs = (now - breakStartMs).coerceAtLeast(0)
        val effective = awayMs >= MetricDefs.EFFECTIVE_REST_MIN_MS
        val summary = if (effective) {
            "有效休息：离开屏幕 ${awayMs / 1000} 秒，距离与姿态可恢复"
        } else {
            "休息期间基本未离开屏幕（仅 ${awayMs / 1000} 秒），建议起身远眺"
        }
        lastResult = RestCheckResult(breakMs, awayMs, effective, summary)
        tracker.log(
            TrackEvent(sessionId, now, EventTypes.REST_VALIDATED, metricMs = awayMs, detail = summary)
        )
    }

    /** P09/P12 展示最近一次校验结论 */
    fun lastCheck(): RestCheckResult? = lastResult

    /** 休息中实时查看当前累计离屏时长 */
    fun currentAwayMs(): Long {
        if (!inBreak) return awayMs
        return awayMs + if (awayCounting) (clock.nowMs() - awaySinceMs).coerceAtLeast(0) else 0L
    }
}
