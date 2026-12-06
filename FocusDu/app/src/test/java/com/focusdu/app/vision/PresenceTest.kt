package com.focusdu.app.vision

import com.focusdu.app.vision.algo.DistanceMonitor
import com.focusdu.app.vision.algo.FusionStateMachine
import com.focusdu.app.vision.algo.AttentionState
import com.focusdu.app.vision.algo.PostureDetector
import com.focusdu.app.vision.protocol.FusionState
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/** X47 验收锚点：喂给融合状态机的「在场」不得取反（真机在位被判离开的根因） */
class PresenceTest {

    private val machine = FusionStateMachine()

    @Test
    fun `人在工位且未判离座时为在场`() {
        assertTrue(Presence.resolve(atDesk = true, sittingAway = false))
    }

    @Test
    fun `不在工位时为离座`() {
        assertFalse(Presence.resolve(atDesk = false, sittingAway = false))
    }

    @Test
    fun `久坐监测仍判离座时不算在场`() {
        assertFalse(Presence.resolve(atDesk = true, sittingAway = true))
    }

    @Test
    fun `人在工位时状态机不得判离开`() {
        // 在位、脸可见、无姿态事件、离屏占比为 0 → 必须停在 NORMAL。
        // 旧接线（sitting.away || !atDesk）在这里喂进去的是 false，状态机会切到 AWAY
        assertEquals(FusionState.NORMAL, run(atDesk = true))
    }

    @Test
    fun `不在工位持续超过最短保持时间后状态机判离开`() {
        assertEquals(FusionState.AWAY, run(atDesk = false))
    }

    /** 连续 3 秒按同一在场状态喂真实状态机（500ms 一帧，覆盖 minHoldMs=1200） */
    private fun run(atDesk: Boolean): FusionState {
        var state = machine.state()
        for (i in 0..5) {
            state = machine.update(
                i * 500L,
                FusionStateMachine.FusionInput(
                    distanceBand = DistanceMonitor.BAND_NORMAL,
                    postureEvent = PostureDetector.EVENT_NONE,
                    drowsiness = "none",
                    atDesk = Presence.resolve(atDesk, sittingAway = false),
                    attentionState = if (atDesk) AttentionState.NORMAL else AttentionState.UNKNOWN,
                ),
            )
        }
        return state
    }
}
