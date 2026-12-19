package com.focusdu.app.reminder

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class ReminderMessageResolverTest {

    @Test
    fun `seventeen scenarios have fifty one distinct persona resources`() {
        val events = listOf(
            event(ReminderReason.DISTANCE_NEAR, RiskLevel.LIGHT),
            event(ReminderReason.HEAD_DOWN, RiskLevel.LIGHT),
            event(ReminderReason.PASTING, RiskLevel.LIGHT),
            event(ReminderReason.LEANING_FORWARD, RiskLevel.LIGHT),
            event(ReminderReason.SHOULDER_TILT, RiskLevel.LIGHT),
            event(ReminderReason.LOOKING_AT_DEVICE, RiskLevel.LIGHT),
            event(ReminderReason.DISTRACTED_LEFT, RiskLevel.LIGHT),
            event(ReminderReason.DISTRACTED_RIGHT, RiskLevel.LIGHT),
            event(ReminderReason.DROWSINESS, RiskLevel.LIGHT),
            event(ReminderReason.DROWSINESS, RiskLevel.MODERATE),
            event(ReminderReason.DROWSINESS, RiskLevel.SEVERE),
            event(ReminderReason.LIGHT_DARK, RiskLevel.LIGHT),
            event(ReminderReason.LIGHT_BACKLIGHT, RiskLevel.LIGHT),
            event(ReminderReason.LIGHT_UNEVEN, RiskLevel.LIGHT),
            event(ReminderReason.SEDENTARY, RiskLevel.LIGHT),
            event(ReminderReason.AWAY, RiskLevel.LIGHT),
            event(ReminderReason.CAMERA_MOVED, RiskLevel.LIGHT),
        )
        val resources = events.flatMap { risk ->
            ReminderPersona.entries.map { persona ->
                ReminderMessageResolver.resourceId(risk, persona)
            }
        }

        assertEquals(51, resources.size)
        assertEquals(51, resources.toSet().size)
        assertTrue(resources.all { it != 0 })
    }

    @Test
    fun `posture subtypes map to distinct scenarios`() {
        assertEquals(
            ReminderScenario.HEAD_DOWN,
            ReminderMessageResolver.scenario(event(ReminderReason.HEAD_DOWN, RiskLevel.LIGHT)),
        )
        assertEquals(
            ReminderScenario.LEANING_FORWARD,
            ReminderMessageResolver.scenario(event(ReminderReason.LEANING_FORWARD, RiskLevel.LIGHT)),
        )
        assertEquals(
            ReminderScenario.SHOULDER_TILT,
            ReminderMessageResolver.scenario(event(ReminderReason.SHOULDER_TILT, RiskLevel.LIGHT)),
        )
        assertEquals(
            ReminderScenario.PASTING,
            ReminderMessageResolver.scenario(event(ReminderReason.PASTING, RiskLevel.LIGHT)),
        )
    }

    @Test
    fun `legacy event falls back to broad type scenario`() {
        val event = RiskEvent(
            type = RiskType.DISTANCE,
            level = RiskLevel.LIGHT,
            startMs = 1_000L,
            durationMs = 20_000L,
        )
        assertEquals(ReminderScenario.DISTANCE, ReminderMessageResolver.scenario(event))
    }

    @Test
    fun `persona storage falls back to gentle`() {
        assertEquals(ReminderPersona.GENTLE, ReminderPersona.fromStorage(null))
        assertEquals(ReminderPersona.COACH, ReminderPersona.fromStorage("coach"))
        assertEquals(ReminderPersona.GENTLE, ReminderPersona.fromStorage("unknown"))
    }

    private fun event(reason: ReminderReason, level: RiskLevel) = RiskEvent(
        type = reason.riskType,
        level = level,
        startMs = 1_000L,
        durationMs = reason.persistMs,
        reason = reason,
    )
}
