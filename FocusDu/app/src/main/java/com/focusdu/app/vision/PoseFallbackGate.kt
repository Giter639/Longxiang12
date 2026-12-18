package com.focusdu.app.vision

/**
 * X74：Pose Full → Lite 的回退判定。
 *
 * 相机暂停/继续、切后台或断流后，旧会话的时间和帧率窗口不能参与新会话判断。
 * 结果间隔超过 [sessionGapMs] 时，视为新一段 Pose 会话并重新开始预热计时。
 */
class PoseFallbackGate(
    private val warmupMs: Long = 15_000L,
    private val minFps: Float = 2f,
    private val sessionGapMs: Long = 1_500L,
    private val windowMs: Long = 5_000L,
) {
    data class Decision(
        val fps: Float,
        val sessionReset: Boolean,
        val fallbackEligible: Boolean,
    )

    private val timestamps = java.util.ArrayDeque<Long>()
    private var sessionStartedAtMs = -1L
    private var lastResultAtMs = -1L

    fun record(tsMs: Long): Decision {
        val gapReset = lastResultAtMs >= 0L && tsMs - lastResultAtMs > sessionGapMs
        if (lastResultAtMs < 0L || gapReset || tsMs < lastResultAtMs) {
            timestamps.clear()
            sessionStartedAtMs = tsMs
        }
        lastResultAtMs = tsMs
        timestamps.addLast(tsMs)
        while (timestamps.isNotEmpty() && timestamps.first < tsMs - windowMs) {
            timestamps.removeFirst()
        }

        val fps = if (timestamps.size < 2) {
            0f
        } else {
            val span = (timestamps.last - timestamps.first).coerceAtLeast(1L)
            (timestamps.size - 1) * 1000f / span
        }
        val elapsedSinceSessionStart = tsMs - sessionStartedAtMs
        return Decision(
            fps = fps,
            sessionReset = gapReset,
            fallbackEligible = timestamps.size >= 2 &&
                elapsedSinceSessionStart >= warmupMs &&
                fps < minFps,
        )
    }

    fun reset() {
        timestamps.clear()
        sessionStartedAtMs = -1L
        lastResultAtMs = -1L
    }
}
