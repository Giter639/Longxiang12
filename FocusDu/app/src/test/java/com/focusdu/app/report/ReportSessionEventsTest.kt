package com.focusdu.app.report

import com.focusdu.app.core.EventTypes
import com.focusdu.app.core.TrackEvent
import org.junit.Assert.assertEquals
import org.junit.Test

/**
 * X81 报告读取本轮埋点时合并内存镜像：休息校验结果刚 log、尚未落盘也不能漏。
 */
class ReportSessionEventsTest {

    private fun event(
        atMs: Long, type: String, refId: String? = null, metricMs: Long = 0, detail: String? = null,
    ) = TrackEvent(sessionId = 1, atMs = atMs, type = type, refId = refId, metricMs = metricMs, detail = detail)

    @Test
    fun `尚未落盘的休息校验结果也会进入本轮事件`() {
        val fromDb = listOf(
            event(0, EventTypes.FOCUS_START),
            event(100_000, EventTypes.FOCUS_END, metricMs = 100_000),
            event(100_001, EventTypes.BREAK_START),
            event(163_000, EventTypes.STATE_SPAN, refId = "BREAK", metricMs = 63_000, detail = "AWAY"),
            event(236_000, EventTypes.BREAK_END, metricMs = 136_000),
        )
        val inMemory = listOf(
            event(236_001, EventTypes.REST_VALIDATED, metricMs = 136_000, detail = "有效休息：离开屏幕 136 秒"),
        )

        val m = MetricsCalculator.calculate(mergeSessionEvents(fromDb, inMemory), sampleCount = 100)

        assertEquals(136_000L, m.effectiveRestMs)
        assertEquals(1, m.effectiveRestCount)
    }

    @Test
    fun `已落盘的同一事件不重复计入`() {
        val span = event(163_000, EventTypes.STATE_SPAN, refId = "BREAK", metricMs = 63_000, detail = "AWAY")
        val reminder = event(600_000, EventTypes.REMINDER_SHOWN, refId = "r1")

        val events = mergeSessionEvents(fromDb = listOf(span, reminder), inMemory = listOf(span.copy(), reminder.copy()))

        assertEquals(2, events.size)
    }
}
