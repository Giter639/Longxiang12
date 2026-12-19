package com.focusdu.app.report

import com.focusdu.app.core.EventTypes
import com.focusdu.app.core.TrackEvent
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * T6-02 指标引擎验收的自动化锚点：与埋点重算误差 <1%（按构造成立，重算两次逐字段相等）。
 */
class MetricsCalculatorTest {

    private fun event(
        atMs: Long, type: String, refId: String? = null, metricMs: Long = 0, detail: String? = null,
    ) = TrackEvent(sessionId = 1, atMs = atMs, type = type, refId = refId, metricMs = metricMs, detail = detail)

    private fun fixture() = listOf(
        event(0, EventTypes.FOCUS_START),
        event(300_000, EventTypes.STATE_SPAN, refId = "FOCUS", metricMs = 300_000, detail = "NEAR"),        // 偏近 5min
        event(500_000, EventTypes.STATE_SPAN, refId = "FOCUS", metricMs = 120_000, detail = "HEAD_DOWN"),   // 低头 2min
        event(600_000, EventTypes.REMINDER_SHOWN, refId = "r1"),
        event(640_000, EventTypes.RISK_CLEARED, refId = "r1", metricMs = 40_000),                           // 60s 内恢复 → 改善
        event(700_000, EventTypes.REMINDER_SHOWN, refId = "r2"),
        event(800_000, EventTypes.RISK_CLEARED, refId = "r2", metricMs = 100_000),                          // 超窗 → 不改善
        event(1_200_000, EventTypes.FOCUS_END, metricMs = 1_200_000),                                        // 专注 20min
        event(1_200_001, EventTypes.BREAK_START),
        event(1_300_000, EventTypes.STATE_SPAN, refId = "BREAK", metricMs = 70_000, detail = "AWAY"),       // 起身 70s → 有效休息
        event(1_400_000, EventTypes.BREAK_END, metricMs = 200_000),
    )

    @Test
    fun `各指标按口径正确`() {
        // 20min × 存储采样率1/s = 1200 预期样本；给 1200 → 完整度 100%
        val m = MetricsCalculator.calculate(fixture(), sampleCount = 1_200)

        assertEquals(1_200_000L, m.focusMs)
        assertEquals(420_000L, m.highRiskMs)
        assertEquals(780_000L, m.effectiveStudyMs)
        assertEquals(0.35, m.riskRate, 1e-9)
        assertEquals(300_000L, m.nearMs)
        assertEquals(120_000L, m.headDownMs)
        assertEquals(2, m.reminderCount)
        assertEquals(1, m.improvementCount)
        assertEquals(0.5, m.improvementRate, 1e-9)
        assertEquals(200_000L, m.breakMs)
        assertEquals(1, m.effectiveRestCount)
        assertEquals(1.0, m.completeness, 1e-9)
        assertTrue(m.missingDataFlags.isEmpty())
    }

    @Test
    fun `risk breakdown includes off screen and away durations`() {
        val events = listOf(
            event(0, EventTypes.FOCUS_START),
            event(10_000, EventTypes.STATE_SPAN, refId = "FOCUS", metricMs = 60_000, detail = "OFF_SCREEN"),
            event(20_000, EventTypes.STATE_SPAN, refId = "FOCUS", metricMs = 30_000, detail = "AWAY"),
            event(30_000, EventTypes.STATE_SPAN, refId = "FOCUS", metricMs = 20_000, detail = "DROWSY"),
            event(120_000, EventTypes.FOCUS_END, metricMs = 120_000),
        )

        val m = MetricsCalculator.calculate(events, sampleCount = 120)

        assertEquals(60_000L, m.offScreenMs)
        assertEquals(30_000L, m.awayMs)
        assertEquals(20_000L, m.drowsyMs)
        assertEquals(110_000L, m.highRiskMs)
        assertEquals(
            m.highRiskMs,
            m.nearMs + m.headDownMs + m.drowsyMs + m.lightAnomalyMs + m.sedentaryMs + m.offScreenMs + m.awayMs,
        )
    }

    @Test
    fun `趴着计入高风险并独立分桶`() {
        val events = listOf(
            event(0, EventTypes.FOCUS_START),
            event(40_000, EventTypes.STATE_SPAN, refId = "FOCUS", metricMs = 40_000, detail = "PASTING"),
            event(60_000, EventTypes.FOCUS_END, metricMs = 60_000),
        )
        val m = MetricsCalculator.calculate(events, sampleCount = 60)

        assertEquals(40_000L, m.pastingMs)
        assertEquals(40_000L, m.highRiskMs)
        assertEquals(0L, m.headDownMs)
        assertEquals(0L, m.awayMs)
        assertEquals(0L, m.offScreenMs)
    }

    @Test
    fun `重算结果与首次完全一致`() {
        val m1 = MetricsCalculator.calculate(fixture(), 1_200)
        val m2 = MetricsCalculator.calculate(fixture().shuffled(), 1_200)   // 乱序重算（内部排序）
        assertEquals(m1, m2)   // 逐字段相等 → 误差 0% < 1%
    }

    @Test
    fun `无数据时给出缺失标记且完整度为0`() {
        val m = MetricsCalculator.calculate(emptyList(), 0)
        assertEquals(0L, m.focusMs)
        assertEquals(0.0, m.completeness, 1e-9)
        assertTrue(m.missingDataFlags.contains("视觉样本缺失"))
        assertTrue(m.missingDataFlags.contains("无专注时长数据"))
        assertEquals(-1.0, m.improvementRate, 1e-9)   // 无提醒 → 显示为「—」
    }

    @Test
    fun `样本不足时完整度按比例且封顶1`() {
        val m = MetricsCalculator.calculate(fixture(), sampleCount = 600)   // 一半样本
        assertEquals(0.5, m.completeness, 1e-9)
    }

    @Test
    fun `有休息校验结论时以校验的离屏时长为准且不重复计数`() {
        val events = listOf(
            event(0, EventTypes.FOCUS_START),
            event(100_000, EventTypes.FOCUS_END, metricMs = 100_000),
            event(100_001, EventTypes.BREAK_START),
            event(163_000, EventTypes.STATE_SPAN, refId = "BREAK", metricMs = 63_000, detail = "AWAY"),
            event(236_000, EventTypes.BREAK_END, metricMs = 136_000),
            event(236_001, EventTypes.REST_VALIDATED, metricMs = 136_000, detail = "有效休息：离开屏幕 136 秒"),
        )
        val m = MetricsCalculator.calculate(events, sampleCount = 100)

        assertEquals(136_000L, m.effectiveRestMs)
        assertEquals(1, m.effectiveRestCount)
    }

    @Test
    fun `休息校验未达有效时长时不计有效休息次数`() {
        val events = listOf(
            event(0, EventTypes.FOCUS_START),
            event(100_000, EventTypes.FOCUS_END, metricMs = 100_000),
            event(100_001, EventTypes.BREAK_START),
            event(136_000, EventTypes.BREAK_END, metricMs = 36_000),
            event(136_001, EventTypes.REST_VALIDATED, metricMs = 36_000, detail = "休息期间基本未离开屏幕"),
        )
        val m = MetricsCalculator.calculate(events, sampleCount = 100)

        assertEquals(36_000L, m.effectiveRestMs)
        assertEquals(0, m.effectiveRestCount)
    }
}
