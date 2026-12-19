package com.focusdu.app.evaluation

import org.junit.Assert.assertEquals
import org.junit.Test

class ModelEvaluationMetricsTest {

    @Test
    fun `classification metrics match hand calculation`() {
        val truths = listOf("normal", "normal", "head_down", "head_down")
        val predictions = listOf("normal", "head_down", "head_down", "head_down")

        val metrics = ModelEvaluationMain.metrics(truths, predictions, listOf(0L, 100L, 200L, 300L))

        assertEquals(0.75, metrics.accuracy, 1e-9)
        assertEquals(2.0 / 3.0, metrics.perClassPrecision["head_down"]!!, 1e-9)
        assertEquals(1.0, metrics.perClassRecall["head_down"]!!, 1e-9)
        assertEquals(0.8, metrics.perClassF1["head_down"]!!, 1e-9)
        assertEquals(2, metrics.confusion["head_down"]?.get("head_down"))
        assertEquals(1, metrics.confusion["normal"]?.get("head_down"))
    }

    @Test
    fun `unpredicted frames are skipped from metrics`() {
        val metrics = ModelEvaluationMain.metrics(
            listOf("normal", "drowsy", "away"),
            listOf("normal", null, "away"),
            listOf(0L, 100L, 200L),
        )

        assertEquals(1.0, metrics.accuracy, 1e-9)
        assertEquals(2, metrics.confusion.values.sumOf { row -> row.values.sum() })
    }

    @Test
    fun `switch f1 rewards transitions within tolerance`() {
        val truths = listOf("normal", "normal", "head_down", "head_down", "away", "away")
        val predictions = listOf("normal", "normal", "normal", "head_down", "head_down", "away")

        val f1 = ModelEvaluationMain.switchF1(truths, predictions)

        // 预测切换点整体晚 1 帧，但仍在 ±2 帧容差内，应命中两次真实切换
        assertEquals(1.0, f1, 1e-9)
    }

    @Test
    fun `average latency is zero when prediction follows truth immediately`() {
        val truths = listOf("normal", "normal", "head_down", "head_down")
        val predictions = listOf("normal", "normal", "head_down", "head_down")
        val latency = ModelEvaluationMain.averageLatency(
            truths,
            predictions,
            listOf(0L, 100L, 200L, 300L),
        )

        assertEquals(0.0, latency, 1e-9)
    }
}