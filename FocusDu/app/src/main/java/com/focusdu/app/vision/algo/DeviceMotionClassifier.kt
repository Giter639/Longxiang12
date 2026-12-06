package com.focusdu.app.vision.algo

import kotlin.math.abs
import kotlin.math.sqrt

/**
 * 把陀螺仪 / 加速度计采样整理成两路信号（X55）：
 *
 * - [isMoving]：瞬时晃动。任一采样越界后的一小段时间内为 true。校准采集据此暂停，语义沿用 X49。
 * - [isRelocated]：机位确实变了。X49 的机位移动提醒原来直接用瞬时晃动，结果轻点屏幕或碰一下
 *   支架也会触发——而开始专注必须碰手机。现在改为等一段连续动作结束后，看它是否真的改变了机位：
 *   - 净转动量（陀螺仪对时间的积分，矢量和）达到 [Config.rotationRad]：被转动或转向；
 *   - 加速度偏离重力的累计时长达到 [Config.accelDeviationMs]：被拿起来移动过。
 *   轻点的冲击和随后的晃动正负抵消，净转动接近 0，加速度偏离也只有一瞬，两者都不满足。
 *
 * 采样回调与取流线程会并发访问，所有方法同步。
 */
class DeviceMotionClassifier(
    private val config: Config = Config(),
) {
    data class Config(
        /** 单个采样的越界门槛（沿用 X49）：低于它视为静止噪声 */
        val gyroNoiseRadPerSec: Float = 0.35f,
        val accelNoiseMps2: Float = 1.3f,
        /** 越界采样结束后「瞬时晃动」保持的时长 */
        val rawHoldMs: Long = 500L,
        /** 一段动作的净转动量达到它（约 4°）才算机位被转动 */
        val rotationRad: Float = 0.07f,
        /** 一段动作里加速度偏离重力的累计时长达到它才算被拿起来移动过 */
        val accelDeviationMs: Long = 500L,
        /** 越界采样中断超过它，这段动作结束并结算 */
        val episodeGapMs: Long = 500L,
        /** 持续越界的最长结算周期：一直在动就按已累计的量先结算一次 */
        val maxEpisodeMs: Long = 10_000L,
        /** 采样间隔过大时，单个采样可计入的时长上限 */
        val maxSampleStepMs: Long = 100L,
        /** 一段动作里首个越界采样计入的时长：它的真实持续时间未知 */
        val firstSampleMs: Long = 10L,
        /** 判定成立后「机位已变」保持的时长，要够取流层至少读到一帧 */
        val relocatedHoldMs: Long = 400L,
    )

    private companion object {
        const val UNSET = -1L
        const val GRAVITY_MPS2 = 9.80665f
    }

    private var lastGyroMs = UNSET
    private var gyroOver = false
    private var lastAccelMs = UNSET
    private var accelOver = false

    private var episodeStartMs = UNSET
    private var lastOverMs = UNSET
    private var rotX = 0f
    private var rotY = 0f
    private var rotZ = 0f
    private var accelDevMs = 0L
    private var rawMovingUntilMs = UNSET
    private var relocatedUntilMs = UNSET

    @Synchronized
    fun onGyroscope(tsMs: Long, wx: Float, wy: Float, wz: Float) {
        val stepMs = stepMs(tsMs, lastGyroMs)
        lastGyroMs = tsMs
        val over = sqrt(wx * wx + wy * wy + wz * wz) > config.gyroNoiseRadPerSec
        if (over) {
            openEpisode(tsMs)
            val seconds = (if (gyroOver) stepMs else config.firstSampleMs) / 1000f
            rotX += wx * seconds
            rotY += wy * seconds
            rotZ += wz * seconds
            lastOverMs = tsMs
            rawMovingUntilMs = tsMs + config.rawHoldMs
        }
        gyroOver = over
        settle(tsMs)
    }

    @Synchronized
    fun onAccelerometer(tsMs: Long, ax: Float, ay: Float, az: Float) {
        val stepMs = stepMs(tsMs, lastAccelMs)
        lastAccelMs = tsMs
        val magnitude = sqrt(ax * ax + ay * ay + az * az)
        val over = abs(magnitude - GRAVITY_MPS2) > config.accelNoiseMps2
        if (over) {
            openEpisode(tsMs)
            accelDevMs += if (accelOver) stepMs else config.firstSampleMs
            lastOverMs = tsMs
            rawMovingUntilMs = tsMs + config.rawHoldMs
        }
        accelOver = over
        settle(tsMs)
    }

    /** 瞬时晃动；取流层每帧调用 */
    @Synchronized
    fun isMoving(nowMs: Long): Boolean {
        settle(nowMs)
        return nowMs < rawMovingUntilMs
    }

    /** 机位确实变了；取流层每帧调用，顺带结算可能已结束的动作 */
    @Synchronized
    fun isRelocated(nowMs: Long): Boolean {
        settle(nowMs)
        return nowMs < relocatedUntilMs
    }

    @Synchronized
    fun reset() {
        lastGyroMs = UNSET
        gyroOver = false
        lastAccelMs = UNSET
        accelOver = false
        episodeStartMs = UNSET
        lastOverMs = UNSET
        rotX = 0f
        rotY = 0f
        rotZ = 0f
        accelDevMs = 0L
        rawMovingUntilMs = UNSET
        relocatedUntilMs = UNSET
    }

    private fun stepMs(nowMs: Long, lastMs: Long): Long =
        if (lastMs == UNSET) 0L else (nowMs - lastMs).coerceIn(0L, config.maxSampleStepMs)

    private fun openEpisode(tsMs: Long) {
        if (episodeStartMs != UNSET) return
        episodeStartMs = tsMs
        rotX = 0f
        rotY = 0f
        rotZ = 0f
        accelDevMs = 0L
    }

    private fun settle(tsMs: Long) {
        if (episodeStartMs == UNSET) return
        val ended = tsMs - lastOverMs > config.episodeGapMs
        val tooLong = tsMs - episodeStartMs >= config.maxEpisodeMs
        if (!ended && !tooLong) return
        val rotation = sqrt(rotX * rotX + rotY * rotY + rotZ * rotZ)
        if (rotation >= config.rotationRad || accelDevMs >= config.accelDeviationMs) {
            relocatedUntilMs = tsMs + config.relocatedHoldMs
        }
        episodeStartMs = UNSET   // 之后继续动会开一段新动作，从零累计
    }
}
