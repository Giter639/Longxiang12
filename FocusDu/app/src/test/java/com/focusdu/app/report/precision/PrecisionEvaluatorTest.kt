package com.focusdu.app.report.precision

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

/** X41 验收锚点：精度评测口径（区间压缩 / 重叠判定 / 指标计算） */
class PrecisionEvaluatorTest {

    private fun spans(vararg r: Triple<String, Long, Long>) =
        r.map { PrecisionEvaluator.PredictedSpan(it.first, it.second, it.third) }

    private fun truth(vararg r: Triple<String, Long, Long>) =
        r.map { PrecisionEvaluator.TruthSpan(it.first, it.second, it.third) }

    @Test
    fun `逐样本标签压缩成区间`() {
        val samples = listOf(
            0L to null,
            1000L to "headDown",
            2000L to "headDown",
            3000L to "headDown",
            4000L to null,
            5000L to null,
        )
        val result = PrecisionEvaluator.toSpans(samples)
        assertEquals(1, result.size)
        assertEquals("headDown", result[0].label)
        assertEquals(1000L, result[0].startMs)
        assertEquals(3000L, result[0].endMs)
    }

    @Test
    fun `同类短间隔碎片合并 异类不合并`() {
        val samples = listOf(
            0L to "near",
            1000L to null,        // 1s 抖动
            2000L to "near",
            3000L to "drowsy",    // 换类
        )
        // 采样 1Hz：near 的终点 0s、下一段起点 2000s，跨度 2000ms；
        // 阈值取 2s 表示「最多容忍空 1 个采样点」的抖动
        val result = PrecisionEvaluator.toSpans(samples, mergeGapMs = 2_000L)
        assertEquals(listOf("near", "drowsy"), result.map { it.label })
        assertEquals(0L, result[0].startMs)
        assertEquals(2000L, result[0].endMs)   // 抖动被合并
    }

    @Test
    fun `完美命中 TP=1 FN=0 FP=0`() {
        val p = spans(Triple("headDown", 1000L, 9000L))
        val t = truth(Triple("headDown", 1000L, 9000L))
        assertEquals(Triple(1, 0, 0), PrecisionEvaluator.score(p, t))
    }

    @Test
    fun `漏检 FN`() {
        val p = emptyList<PrecisionEvaluator.PredictedSpan>()
        val t = truth(Triple("headDown", 1000L, 9000L))
        assertEquals(Triple(0, 1, 0), PrecisionEvaluator.score(p, t))
    }

    @Test
    fun `误报 FP`() {
        val p = spans(Triple("headDown", 1000L, 9000L))
        val t = emptyList<PrecisionEvaluator.TruthSpan>()
        assertEquals(Triple(0, 0, 1), PrecisionEvaluator.score(p, t))
    }

    @Test
    fun `一个预测不能同时命中两条真值`() {
        val p = spans(Triple("headDown", 0L, 20_000L))
        val t = truth(
            Triple("headDown", 1000L, 5000L),
            Triple("headDown", 10_000L, 15_000L),
        )
        // 第一条命中，第二条应记漏检（同一个预测不重复计数）
        assertEquals(Triple(1, 1, 0), PrecisionEvaluator.score(p, t))
    }

    @Test
    fun `边界容差内的偏移仍算命中`() {
        val p = spans(Triple("headDown", 2500L, 9000L))
        val t = truth(Triple("headDown", 1000L, 9000L))
        // 起点晚 1.5s，在 2s 容差内
        assertEquals(Triple(1, 0, 0), PrecisionEvaluator.score(p, t, toleranceMs = 2_000L))
    }

    @Test
    fun `指标计算 精确率召回率F1`() {
        // TP=3, FN=1, FP=1 → recall 0.75, precision 0.75, f1 0.75
        val r = PrecisionEvaluator.Result("headDown", truePositive = 3, falseNegative = 1, falsePositive = 1)
        assertEquals(0.75, r.recall, 1e-9)
        assertEquals(0.75, r.precision, 1e-9)
        assertEquals(0.75, r.f1, 1e-9)
    }

    @Test
    fun `无真值且无预测时比率为 NaN 不崩溃`() {
        val r = PrecisionEvaluator.Result("x", 0, 0, 0)
        assertTrue(r.recall.isNaN())
        assertTrue(r.precision.isNaN())
        assertTrue(r.f1.isNaN())
    }

    @Test
    fun `多段录制汇总按 micro 平均`() {
        val agg = PrecisionEvaluator.aggregate(
            "near",
            listOf(
                Triple(2, 1, 0),   // 段 1
                Triple(3, 0, 2),   // 段 2
            ),
        )
        assertEquals(5, agg.truePositive)
        assertEquals(1, agg.falseNegative)
        assertEquals(2, agg.falsePositive)
        assertEquals(5.0 / 6.0, agg.recall, 1e-9)
        assertEquals(5.0 / 7.0, agg.precision, 1e-9)
    }
}