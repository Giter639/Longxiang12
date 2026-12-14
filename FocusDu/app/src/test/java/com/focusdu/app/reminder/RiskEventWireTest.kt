package com.focusdu.app.reminder

import com.focusdu.app.FakeTracker
import com.focusdu.app.core.FakeMonotonicClock
import com.focusdu.app.vision.StateStreamDebouncer
import com.focusdu.app.vision.algo.LightClassifier
import com.focusdu.app.vision.protocol.FusionState
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class RiskEventWireTest {

    @Test
    fun `head down waits fifteen seconds before reminding`() = runTest {
        val harness = harness()
        harness.wire.onUiState(live(harness.clock, FusionState.HEAD_DOWN))
        assertTrue(harness.engine.decisions.value.isEmpty())

        harness.clock.advance(14_999L)
        harness.wire.onUiState(live(harness.clock, FusionState.HEAD_DOWN))
        assertTrue(harness.engine.decisions.value.isEmpty())

        harness.clock.advance(1L)
        harness.wire.onUiState(live(harness.clock, FusionState.HEAD_DOWN))
        val reminded = harness.engine.decisions.value.single { it.action == ReminderAction.REMIND }
        assertEquals(ReminderReason.HEAD_DOWN, reminded.event.reason)
    }

    @Test
    fun `looking at device waits twenty seconds and outranks light`() = runTest {
        val harness = harness()
        harness.wire.onUiState(
            live(
                harness.clock,
                FusionState.LOOKING_AT_DEVICE,
                lightClass = LightClassifier.CLASS_DARK,
            ),
        )
        harness.clock.advance(19_999L)
        harness.wire.onUiState(
            live(
                harness.clock,
                FusionState.LOOKING_AT_DEVICE,
                lightClass = LightClassifier.CLASS_DARK,
            ),
        )
        assertTrue(harness.engine.decisions.value.none { it.action == ReminderAction.REMIND })

        harness.clock.advance(1L)
        harness.wire.onUiState(
            live(
                harness.clock,
                FusionState.LOOKING_AT_DEVICE,
                lightClass = LightClassifier.CLASS_DARK,
            ),
        )
        val reminded = harness.engine.decisions.value.single { it.action == ReminderAction.REMIND }
        assertEquals(ReminderReason.LOOKING_AT_DEVICE, reminded.event.reason)
    }

    @Test
    fun `normal state can still trigger sustained light reminder`() = runTest {
        val harness = harness()
        harness.wire.onUiState(
            live(harness.clock, FusionState.NORMAL, lightClass = LightClassifier.CLASS_BACKLIGHT),
        )
        harness.clock.advance(25_000L)
        harness.wire.onUiState(
            live(harness.clock, FusionState.NORMAL, lightClass = LightClassifier.CLASS_BACKLIGHT),
        )
        val reminded = harness.engine.decisions.value.single { it.action == ReminderAction.REMIND }
        assertEquals(ReminderReason.LIGHT_BACKLIGHT, reminded.event.reason)
    }

    @Test
    fun `leaving focus resets pending duration`() = runTest {
        val harness = harness()
        harness.wire.onUiState(live(harness.clock, FusionState.HEAD_DOWN))
        harness.clock.advance(10_000L)
        harness.focus.value = false
        harness.wire.onUiState(live(harness.clock, FusionState.HEAD_DOWN))
        harness.focus.value = true
        harness.wire.onUiState(live(harness.clock, FusionState.HEAD_DOWN))
        harness.clock.advance(14_999L)
        harness.wire.onUiState(live(harness.clock, FusionState.HEAD_DOWN))
        assertTrue(harness.engine.decisions.value.none { it.action == ReminderAction.REMIND })
    }

    private fun harness(): Harness {
        val clock = FakeMonotonicClock(1_000L)
        val engine = ReminderEngine(clock, FakeTracker())
        val focus = FocusFlag()
        val wire = RiskEventWire(
            clock = clock,
            reminderEngine = engine,
            ui = MutableStateFlow(StateStreamDebouncer.UiState.Idle),
            focusActive = { focus.value },
            onSevereRisk = {},
        )
        return Harness(clock, engine, wire, focus)
    }

    private fun live(
        clock: FakeMonotonicClock,
        state: FusionState,
        lightClass: String = LightClassifier.CLASS_NORMAL,
    ) = StateStreamDebouncer.UiState.Live(
        state = state,
        stateLabel = state.label,
        conf = 0.9f,
        distanceBand = "normal",
        drowsiness = "none",
        facePresent = true,
        headPitchDeg = 0f,
        headYawDeg = 0f,
        headForwardDeg = 0f,
        shoulderTiltDeg = 0f,
        eyeOpenRatio = 0.9f,
        offScreenRatio = 0f,
        lightClass = lightClass,
        continuousSittingMs = 0L,
        sinceMs = clock.nowMs(),
        updatedAtMs = clock.nowMs(),
    )

    private data class Harness(
        val clock: FakeMonotonicClock,
        val engine: ReminderEngine,
        val wire: RiskEventWire,
        val focus: FocusFlag,
    )

    private class FocusFlag(var value: Boolean = true)
}
