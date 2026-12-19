package com.focusdu.app.vision.algo

import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class PastingDetectorTest {

    private val detector = PastingDetector()

    @Test
    fun `低于最短保持时间不触发`() {
        assertFalse(detector.update(0L, true, 60f, 0f, 51.4f))
        assertFalse(detector.update(600L, true, 60f, 0f, 51.4f))
        assertFalse(detector.update(1_199L, true, 60f, 0f, 51.4f))
    }

    @Test
    fun `连续保持超过一点二秒触发`() {
        detector.update(0L, true, 60f, 0f, 51.4f)
        assertTrue(detector.update(1_200L, true, 60f, 0f, 51.4f))
    }

    @Test
    fun `没有在桌证据时不触发`() {
        repeat(5) { i ->
            assertFalse(detector.update(i * 500L, false, 70f, 50f, 51.4f))
        }
    }

    @Test
    fun `中断后重新计时`() {
        detector.update(0L, true, 60f, 0f, 51.4f)
        detector.update(600L, true, 60f, 0f, 51.4f)
        // 无在桌证据中断 → 清零
        assertFalse(detector.update(700L, false, 60f, 0f, 51.4f))
        assertFalse(detector.update(800L, true, 60f, 0f, 51.4f))
        assertFalse(detector.update(1_900L, true, 60f, 0f, 51.4f))
        assertTrue(detector.update(2_000L, true, 60f, 0f, 51.4f))
    }

    @Test
    fun `上身前倾超限也可触发`() {
        detector.update(0L, true, 20f, 50f, 51.4f)
        assertTrue(detector.update(1_200L, true, 20f, 50f, 51.4f))
    }

    @Test
    fun `头部极低阈值跟随低头线抬高`() {
        // headDownEnter 60 → 55 不再算极低
        detector.update(0L, true, 58f, 0f, 60f)
        assertFalse(detector.update(1_300L, true, 58f, 0f, 60f))
        // 61 超过 60 和 55 → 触发
        detector.update(2_000L, true, 61f, 0f, 60f)
        assertTrue(detector.update(3_200L, true, 61f, 0f, 60f))
    }

    @Test
    fun `重置后清空状态`() {
        detector.update(0L, true, 60f, 0f, 51.4f)
        assertTrue(detector.update(1_200L, true, 60f, 0f, 51.4f))
        detector.reset()
        assertFalse(detector.update(1_300L, true, 60f, 0f, 51.4f))
        assertFalse(detector.update(2_400L, true, 60f, 0f, 51.4f))
        assertTrue(detector.update(2_500L, true, 60f, 0f, 51.4f))
    }
}