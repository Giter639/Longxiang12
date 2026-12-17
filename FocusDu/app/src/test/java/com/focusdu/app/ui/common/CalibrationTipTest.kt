package com.focusdu.app.ui.common

import com.focusdu.app.core.FakeMonotonicClock
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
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

    @Test fun adviceDismissesOnlyThisRound() {
        tip.onStarted(true)
        tip.dismiss()
        assertEquals(0L, tip.remainingMs())
        tip.onStarted(true)
        assertEquals(5_000L, tip.remainingMs())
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
