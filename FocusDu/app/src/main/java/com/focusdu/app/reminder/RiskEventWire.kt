package com.focusdu.app.reminder

import com.focusdu.app.core.MonotonicClock
import com.focusdu.app.vision.StateStreamDebouncer
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.launch

/**
 * 将实时融合状态映射为具体提醒原因。
 *
 * - 姿态、注意力、光照、久坐都保留独立原因；
 * - 状态必须持续达到 ReminderReason.persistMs 才投递；
 * - 多个原因同时成立时只投递最高优先级原因；
 * - 每个原因单独冷却，默认不限制全局提醒次数。
 */
class RiskEventWire(
    private val clock: MonotonicClock,
    private val reminderEngine: ReminderEngine,
    private val ui: StateFlow<StateStreamDebouncer.UiState>,
    private val focusActive: () -> Boolean,
    private val onSevereRisk: suspend () -> Unit,
) {
    private var currentSelected: ReminderReason? = null
    private var lastEmitted: Pair<ReminderReason, RiskLevel>? = null
    private val candidateSince = HashMap<ReminderReason, Long>()
    private val openReminders = HashMap<ReminderReason, String>()

    fun start(scope: CoroutineScope) {
        scope.launch {
            ui.collect { onUiState(it) }
        }
    }

    internal suspend fun onUiState(u: StateStreamDebouncer.UiState) {
        when (u) {
            is StateStreamDebouncer.UiState.Live -> handleLive(u)
            else -> resetAll()
        }
    }

    private suspend fun handleLive(u: StateStreamDebouncer.UiState.Live) {
        if (!focusActive()) {
            resetAll()
            return
        }

        val now = clock.nowMs()
        val candidates = ReminderReasonResolver.candidates(
            state = u.state,
            lightClass = u.lightClass,
            continuousSittingMs = u.continuousSittingMs,
        )
        candidateSince.keys.retainAll(candidates)
        candidates.forEach { candidateSince.putIfAbsent(it, now) }
        clearOpenRemindersExcept(candidates)

        val reason = ReminderReasonResolver.select(
            state = u.state,
            lightClass = u.lightClass,
            continuousSittingMs = u.continuousSittingMs,
        )
        if (reason == null) {
            currentSelected = null
            lastEmitted = null
            clearOpenReminders()
            return
        }
        if (currentSelected != reason) {
            currentSelected = reason
            lastEmitted = null
        }

        val duration = if (reason == ReminderReason.SEDENTARY) {
            u.continuousSittingMs
        } else {
            now - (candidateSince[reason] ?: now)
        }
        if (duration < reason.persistMs) return

        val level = when {
            duration >= reason.persistMs * 4 -> RiskLevel.SEVERE
            duration >= reason.persistMs * 2 -> RiskLevel.MODERATE
            else -> RiskLevel.LIGHT
        }
        val key = reason to level
        if (key == lastEmitted) return
        lastEmitted = key

        val event = RiskEvent(
            type = reason.riskType,
            level = level,
            startMs = now - duration,
            durationMs = duration,
            reason = reason,
        )
        val decision = reminderEngine.onRiskEvent(event)
        if (decision.action == ReminderAction.REMIND && decision.reminderId != null) {
            openReminders[reason] = decision.reminderId
        }
        if (level == RiskLevel.SEVERE) {
            onSevereRisk()
        }
    }

    private suspend fun clearOpenRemindersExcept(active: Set<ReminderReason>) {
        val iterator = openReminders.iterator()
        while (iterator.hasNext()) {
            val (reason, id) = iterator.next()
            if (reason !in active) {
                reminderEngine.onRiskCleared(id)
                iterator.remove()
            }
        }
    }

    private suspend fun clearOpenReminders() {
        for ((_, id) in openReminders) reminderEngine.onRiskCleared(id)
        openReminders.clear()
    }

    private fun resetAll() {
        currentSelected = null
        lastEmitted = null
        candidateSince.clear()
        // 断流或暂停无法确认风险是否恢复：只关闭未决提醒，不记录“风险解除”。
        openReminders.clear()
    }
}
