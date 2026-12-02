package com.focusdu.app.report.precision

/**
 * X41 精度基线评测（纯函数，无 Android 依赖）。
 *
 * 输入：
 *  - 预测：设备落盘的视觉样本序列（每秒 1 条，含 state / distanceBand / drowsiness）
 *  - 真值：人工标注的「区间列表」（某类风险从第几秒到第几秒确实是）
 * 输出：每类风险的 TP/FP/FN、精确率、召回率、F1。
 *
 * 口径（与 docs/精度自测说明.md 一致，答辩可解释）：
 *  - 以「时间区间重叠」判定命中：预测区间与真值区间有交集即算该真值被检出（召回）；
 *    预测区间若与任何真值都不重叠，计一次误报（精确率）。
 *  - 采样 1Hz，允许 [toleranceMs] 边界容差（默认 2000ms）——人工标注本身不可能精确到帧。
 *  - 每段录制独立评测后按类汇总（micro 平均），避免长短视频权重失衡。
 */
object PrecisionEvaluator {

    /** 一类风险的评测结果 */
    data class Result(
        val label: String,
        val truePositive: Int,     // 检出的真值区间数
        val falseNegative: Int,    // 漏检的真值区间数
        val falsePositive: Int,    // 无对应真值的误报区间数
    ) {
        val recall: Double get() = if (truePositive + falseNegative == 0) Double.NaN
        else truePositive.toDouble() / (truePositive + falseNegative)

        val precision: Double get() = if (truePositive + falsePositive == 0) Double.NaN
        else truePositive.toDouble() / (truePositive + falsePositive)

        val f1: Double
            get() {
                val p = precision; val r = recall
                if (p.isNaN() || r.isNaN() || p + r == 0.0) return Double.NaN
                return 2 * p * r / (p + r)
            }
    }

    /** 人工标注的一段真值区间（单调时钟毫秒） */
    data class TruthSpan(val label: String, val startMs: Long, val endMs: Long)

    /** 从样本序列还原出的预测区间 */
    data class PredictedSpan(val label: String, val startMs: Long, val endMs: Long)

    /**
     * 把逐样本的状态标签压缩成连续区间（相邻同标签合并；间隔 ≤ mergeGapMs 也算连续）。
     * @param labels 每个样本 (tsMs, label)；label 为 null 表示该样本不产生区间
     */
    fun toSpans(
        samples: List<Pair<Long, String?>>,
        mergeGapMs: Long = 1_500L,
    ): List<PredictedSpan> {
        val spans = mutableListOf<PredictedSpan>()
        var currentLabel: String? = null
        var start = 0L
        var last = 0L
        for ((ts, label) in samples) {
            if (label == currentLabel) {
                if (label != null) last = ts
                continue
            }
            // 标签变化：收口旧区间
            if (currentLabel != null) spans += PredictedSpan(currentLabel!!, start, last)
            currentLabel = label
            if (label != null) {
                start = ts
                last = ts
            }
        }
        currentLabel?.let { spans += PredictedSpan(it, start, last) }
        // 合并同类且间隔很小的碎片（采样抖动造成的断裂）
        return mergeAdjacent(spans, mergeGapMs)
    }

    /**
     * 合并同类碎片。注意间隙按「后一段起点 - 前一段终点」计算：
     * 采样 1Hz 时 endMs 是最后一个样本的时刻，中间空 1 个样本实际跨度是 2 个采样间隔，
     * 所以默认阈值取 2 个采样周期（2s）以上才断开，避免把单点抖动切成两段。
     */
    private fun mergeAdjacent(spans: List<PredictedSpan>, gapMs: Long): List<PredictedSpan> {
        if (spans.isEmpty()) return spans
        val out = mutableListOf<PredictedSpan>()
        var cur = spans.first()
        for (s in spans.drop(1)) {
            cur = if (s.label == cur.label && s.startMs - cur.endMs <= gapMs) {
                cur.copy(endMs = s.endMs)
            } else {
                out += cur
                s
            }
        }
        out += cur
        return out
    }

    /**
     * 评测一段录制（时间区间重叠判定）。
     * @param predicted 该类风险的预测区间
     * @param truth 该类风险的人工真值区间
     * @return Triple(TP, FN, FP)
     */
    fun score(
        predicted: List<PredictedSpan>,
        truth: List<TruthSpan>,
        toleranceMs: Long = 2_000L,
    ): Triple<Int, Int, Int> {
        var tp = 0
        var fn = 0
        val used = mutableSetOf<Int>()

        // 每条真值找一个未被占用的预测区间（一个预测不能命中两条真值）
        truth.forEach { t ->
            var idx = -1
            for (i in predicted.indices) {
                if (i in used) continue
                val p = predicted[i]
                if (p.startMs - toleranceMs <= t.endMs && p.endMs + toleranceMs >= t.startMs) {
                    idx = i
                    break
                }
            }
            if (idx >= 0) {
                used += idx
                tp++
            } else {
                fn++
            }
        }
        val fp = predicted.size - used.size
        return Triple(tp, fn, fp)
    }

    /** 汇总多段录制的结果（micro 平均：先累加计数再算比率） */
    fun aggregate(label: String, perRecording: List<Triple<Int, Int, Int>>): Result {
        var tp = 0; var fn = 0; var fp = 0
        perRecording.forEach { (a, b, c) -> tp += a; fn += b; fp += c }
        return Result(label, tp, fn, fp)
    }
}