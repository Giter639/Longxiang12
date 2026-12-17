package com.focusdu.app.ui.common

import com.focusdu.app.core.MonotonicClock
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.asStateFlow

/** X54: only a new focus round creates a deadline. A recreated view reuses the remaining time. */
internal class CalibrationTip(private val clock: MonotonicClock) {
    private val expiresAt = MutableStateFlow<Long?>(null)
    val deadline = expiresAt.asStateFlow()

    fun onStarted(enabled: Boolean) {
        expiresAt.value = if (enabled) clock.nowMs() + 5_000L else null
    }

    fun remainingMs(): Long = expiresAt.value?.let { (it - clock.nowMs()).coerceAtLeast(0L) } ?: 0L

    /** 只处理一次有效点击。离开专注页前暂停，返回时由用户决定是否继续。 */
    fun requestAdvice(pauseFocus: () -> Unit): Boolean {
        if (remainingMs() == 0L) return false
        dismiss()
        pauseFocus()
        return true
    }

    fun dismiss() {
        expiresAt.value = null
    }
}
