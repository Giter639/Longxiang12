package com.focusdu.app.ui.common

import com.focusdu.app.FakePomodoroStore
import com.focusdu.app.FakeTracker
import com.focusdu.app.core.FakeMonotonicClock
import com.focusdu.app.pomodoro.Phase
import com.focusdu.app.pomodoro.PomodoroEngine
import com.focusdu.app.pomodoro.PomodoroMode
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class CalibrationTipTest {
    private val clock = FakeMonotonicClock(200L)
    private val tip = CalibrationTip(clock)

    @Test fun openingPageWithoutStartingDoesNotPrompt() {
        assertNull(tip.deadline.value)
        assertEquals(0L, tip.remainingMs())
    }

    @Test fun expiresAtFiveSecondsEvenAfterTimeAway() {
        tip.onStarted(true)
        clock.advance(4_999L)
        assertEquals(1L, tip.remainingMs())
        clock.advance(1L)
        assertEquals(0L, tip.remainingMs())
        clock.advance(60_000L)
        assertEquals(0L, tip.remainingMs())
    }

    @Test fun reattachingMidRoundUsesOnlyTimeLeft() {
        tip.onStarted(true)
        clock.advance(1_700L)
        assertEquals(3_300L, tip.remainingMs())
        clock.advance(1_500L)
        assertEquals(1_800L, tip.remainingMs())
    }

    @Test fun nextRoundGetsItsOwnTimeout() {
        tip.onStarted(true)
        clock.advance(4_000L)
        tip.onStarted(true)
        clock.advance(1_000L)
        assertEquals(4_000L, tip.remainingMs())
    }

    @Test fun advicePausesUntilManualResumeAndExcludesCalibrationTime() = runTest {
        val engine = PomodoroEngine(clock, backgroundScope, FakeTracker(), FakePomodoroStore())
        engine.start(PomodoroMode.STANDARD, 1, taskId = 42L)
        tip.onStarted(true)
        clock.advance(2_000L)
        assertTrue(tip.requestAdvice(engine::pause))
        val paused = engine.state.value
        assertEquals(Phase.FOCUS_PAUSED, paused.phase)
        assertEquals(2_000L, paused.focusElapsedMs)
        clock.advance(30 * 60_000L)
        engine.tick()
        assertEquals(paused, engine.state.value)
        assertEquals(0L, tip.remainingMs())

        engine.resume()
        clock.advance(1_000L)
        engine.tick()
        assertEquals(3_000L, engine.state.value.focusElapsedMs)
        assertEquals(paused.focusRemainingMs - 1_000L, engine.state.value.focusRemainingMs)
        assertEquals(paused.sessionId, engine.state.value.sessionId)
        assertEquals(42L, engine.state.value.taskId)
        assertFalse(tip.requestAdvice(engine::pause))
        assertEquals(Phase.FOCUS, engine.state.value.phase)
    }

    @Test fun pausedRoundCanBeReplacedWithoutResuming() = runTest {
        val store = FakePomodoroStore()
        val engine = PomodoroEngine(clock, backgroundScope, FakeTracker(), store)
        engine.start(PomodoroMode.DEEP, 1)
        val firstId = engine.state.value.sessionId
        tip.onStarted(true)
        clock.advance(1_000L)
        assertTrue(tip.requestAdvice(engine::pause))
        clock.advance(60_000L)
        engine.giveUp()
        engine.startCustom(roundIndex = 2, focusMinutes = 42)
        engine.tick()
        tip.onStarted(true)
        assertEquals("GAVE_UP", store.sessions[firstId]?.outcome)
        assertEquals(Phase.FOCUS, engine.state.value.phase)
        assertEquals(42 * 60_000L, engine.state.value.focusRemainingMs)
        assertEquals(5_000L, tip.remainingMs())
    }

    @Test fun expiredOrDisabledTipCannotPauseFocus() {
        tip.onStarted(true)
        clock.advance(5_000L)
        assertFalse(tip.requestAdvice { error("expired tip paused focus") })
        tip.onStarted(false)
        assertFalse(tip.requestAdvice { error("disabled tip paused focus") })
    }

    @Test fun disablingSuppressesSuccessiveRoundsUntilReenabled() {
        tip.onStarted(true)
        repeat(3) {
            tip.onStarted(false)
            assertEquals(0L, tip.remainingMs())
            clock.advance(10_000L)
        }
        tip.onStarted(true)
        assertEquals(5_000L, tip.remainingMs())
    }

    @Test fun expiredRoundDoesNotExemptTheNextStart() {
        tip.onStarted(true)
        clock.advance(5_001L)
        tip.onStarted(true)
        assertEquals(5_000L, tip.remainingMs())
    }
}
