package com.focusdu.app.vision.algo

import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class DeviceMotionClassifierTest {

    private val classifier = DeviceMotionClassifier()
    private var nowMs = 0L

    @Test
    fun `轻点屏幕的冲击和晃动不算法位移动 但瞬时晃动照常`() {
        gyro(5f, -5f, 3f, -2f)

        // 校准采集用的「瞬时晃动」在冲击后为真
        assertTrue(classifier.isMoving(nowMs))

        still(60)

        // 净转动约 -0.03 rad，远不到 0.07；瞬时晃动早已结束
        assertFalse(classifier.isRelocated(nowMs))
        assertFalse(classifier.isMoving(nowMs))
    }

    @Test
    fun `两下轻点挨得近也不会累计成转动`() {
        gyro(5f, -5f, 3f, -2f)
        still(5)
        gyro(-4f, 4f, -3f, 2f)
        still(60)

        assertFalse(classifier.isRelocated(nowMs))
    }

    @Test
    fun `手机被转动后才算机位移动`() {
        still(5)
        gyro(*FloatArray(50) { 0.5f })

        // 还在结算等待期：动作结束后要安静超过 500ms 才判定
        assertFalse(classifier.isRelocated(nowMs))

        still(26)
        assertTrue(classifier.isRelocated(nowMs))

        // 「机位已变」只保持 400ms，够取流层读到一帧
        still(20)
        assertFalse(classifier.isRelocated(nowMs))
    }

    @Test
    fun `被拿起来一段时间就算移动`() {
        accel(deviation = 4f, samples = 40)
        still(26)

        assertTrue(classifier.isRelocated(nowMs))
    }

    @Test
    fun `加速度的一瞬冲击不算法位移动`() {
        accel(deviation = 6f, samples = 2)
        still(26)

        assertFalse(classifier.isRelocated(nowMs))
    }

    @Test
    fun `采样很慢时单帧冲击也不会被积分成转动`() {
        nowMs += 200L
        classifier.onGyroscope(nowMs, 0f, 0f, 3f)
        repeat(30) {
            nowMs += 200L
            classifier.onGyroscope(nowMs, 0f, 0f, 0f)
        }

        assertFalse(classifier.isRelocated(nowMs))
    }

    @Test
    fun `一直动着时按最长周期先结算一次`() {
        // 0.5 rad/s 持续转动满 10 秒：不等动作结束就按已累计的转动量判定
        val slowTurn = FloatArray(501) { 0.5f }
        gyro(*slowTurn)

        assertTrue(classifier.isRelocated(nowMs))

        gyro(*FloatArray(30) { 0.5f })
        still(26)

        assertTrue(classifier.isRelocated(nowMs))
    }

    @Test
    fun `reset 清空两路信号`() {
        gyro(*FloatArray(50) { 0.5f })
        still(26)
        assertTrue(classifier.isRelocated(nowMs))

        classifier.reset()

        assertFalse(classifier.isRelocated(nowMs))
        assertFalse(classifier.isMoving(nowMs))
    }

    private fun gyro(vararg wzPerSample: Float) {
        wzPerSample.forEach {
            nowMs += STEP_MS
            classifier.onGyroscope(nowMs, 0f, 0f, it)
        }
    }

    private fun still(samples: Int) = gyro(*FloatArray(samples))

    private fun accel(deviation: Float, samples: Int) {
        repeat(samples) {
            nowMs += STEP_MS
            classifier.onAccelerometer(nowMs, 0f, 0f, 9.80665f + deviation)
        }
    }

    private companion object {
        const val STEP_MS = 20L
    }
}
