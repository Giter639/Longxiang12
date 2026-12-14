package com.focusdu.app.hybrid

import com.focusdu.app.vision.protocol.HybridRawFeatures
import kotlin.math.sqrt

/**
 * 因果滚动窗口：只使用当前帧和过去数据，输出 current/mean/std/delta 四组统计量。
 */
class HybridFeatureWindow(
    private val windowMs: Long = 3_000L,
    private val minWindowMs: Long = 1_500L,
) {
    private data class Frame(val tsMs: Long, val values: FloatArray)

    private val frames = ArrayDeque<Frame>()

    fun append(tsMs: Long, raw: HybridRawFeatures): FloatArray? =
        appendVector(tsMs, raw.toVector())

    fun appendVector(tsMs: Long, raw: FloatArray): FloatArray? {
        if (raw.size != HybridRawFeatures.DIMENSION) return null
        if (frames.isNotEmpty() && tsMs < frames.last().tsMs) frames.clear()
        frames.addLast(Frame(tsMs, raw.copyOf()))
        while (frames.isNotEmpty() && frames.first().tsMs < tsMs - windowMs) {
            frames.removeFirst()
        }
        if (frames.size < 2 || tsMs - frames.first().tsMs < minWindowMs) return null
        return windowFeatures()
    }

    fun reset() {
        frames.clear()
    }

    fun size(): Int = frames.size

    private fun windowFeatures(): FloatArray {
        val count = frames.size
        val dimensions = HybridRawFeatures.DIMENSION
        val current = frames.last().values
        val first = frames.first().values
        val mean = DoubleArray(dimensions)
        val variance = DoubleArray(dimensions)
        frames.forEach { frame ->
            for (i in 0 until dimensions) mean[i] += frame.values[i].toDouble()
        }
        for (i in 0 until dimensions) mean[i] /= count.toDouble()
        frames.forEach { frame ->
            for (i in 0 until dimensions) {
                val delta = frame.values[i] - mean[i]
                variance[i] += delta * delta
            }
        }
        val result = FloatArray(dimensions * 4)
        for (i in 0 until dimensions) {
            result[i] = current[i]
            result[dimensions + i] = mean[i].toFloat()
            result[dimensions * 2 + i] = sqrt(variance[i] / count).toFloat()
            result[dimensions * 3 + i] = current[i] - first[i]
        }
        return result
    }
}
