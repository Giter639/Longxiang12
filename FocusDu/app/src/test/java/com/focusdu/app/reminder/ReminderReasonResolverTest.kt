package com.focusdu.app.reminder

import com.focusdu.app.vision.algo.LightClassifier
import com.focusdu.app.vision.protocol.FusionState
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class ReminderReasonResolverTest {

    @Test
    fun `attention outranks posture and drowsiness outranks all`() {
        assertEquals(
            ReminderReason.LOOKING_AT_DEVICE,
            ReminderReasonResolver.select(
                FusionState.LOOKING_AT_DEVICE,
                LightClassifier.CLASS_DARK,
                0L,
            ),
        )
        assertEquals(
            ReminderReason.DROWSINESS,
            ReminderReasonResolver.select(
                FusionState.DROWSY,
                LightClassifier.CLASS_DARK,
                0L,
            ),
        )
    }

    @Test
    fun `light and sedentary remain candidates during normal state`() {
        val candidates = ReminderReasonResolver.candidates(
            FusionState.NORMAL,
            LightClassifier.CLASS_BACKLIGHT,
            60_000L,
        )
        assertTrue(ReminderReason.LIGHT_BACKLIGHT in candidates)
        assertTrue(ReminderReason.SEDENTARY in candidates)
        assertEquals(ReminderReason.LIGHT_BACKLIGHT, candidates.maxByOrNull { it.priority })
    }

    @Test
    fun `unknown state produces no reason`() {
        assertNull(
            ReminderReasonResolver.select(
                FusionState.UNKNOWN,
                LightClassifier.CLASS_DARK,
                3_600_000L,
            ),
        )
    }

    @Test
    fun `pasting maps to posture reason with 15s persist`() {
        val reason = ReminderReasonResolver.select(
            FusionState.PASTING,
            LightClassifier.CLASS_DARK,
            0L,
        )
        assertEquals(ReminderReason.PASTING, reason)
        assertEquals(15_000L, ReminderReason.PASTING.persistMs)
        assertEquals(90_000L, ReminderPolicy().cooldownMs)
    }

    @Test
    fun `configured thresholds match product decision`() {
        assertEquals(20_000L, ReminderReason.DISTANCE_NEAR.persistMs)
        assertEquals(15_000L, ReminderReason.HEAD_DOWN.persistMs)
        assertEquals(20_000L, ReminderReason.LOOKING_AT_DEVICE.persistMs)
        assertEquals(15_000L, ReminderReason.DISTRACTED_LEFT.persistMs)
        assertEquals(13_000L, ReminderReason.DROWSINESS.persistMs)
        assertEquals(10_000L, ReminderReason.AWAY.persistMs)
        assertEquals(25_000L, ReminderReason.LIGHT_DARK.persistMs)
        assertEquals(30 * 60_000L + 5_000L, ReminderReason.SEDENTARY.persistMs)
        assertEquals(2_000L, ReminderReason.CAMERA_MOVED.persistMs)
        assertEquals(90_000L, ReminderPolicy().cooldownMs)
        assertNull(ReminderPolicy().capPerWindow)
    }
}
