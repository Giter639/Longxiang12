package com.focusdu.app.reminder

import com.focusdu.app.R

enum class ReminderScenario {
    DISTANCE,
    HEAD_DOWN,
    LEANING_FORWARD,
    SHOULDER_TILT,
    LOOKING_AT_DEVICE,
    DISTRACTED_LEFT,
    DISTRACTED_RIGHT,
    DROWSINESS_LIGHT,
    DROWSINESS_MODERATE,
    DROWSINESS_SEVERE,
    LIGHT_DARK,
    LIGHT_BACKLIGHT,
    LIGHT_UNEVEN,
    SEDENTARY,
    AWAY,
    PASTING,
    CAMERA_MOVED,
}

object ReminderMessageResolver {

    fun scenario(event: RiskEvent): ReminderScenario {
        val policy = ReminderPolicy()
        return scenario(event.reason ?: policy.reasonFor(event), event.level)
    }

    fun scenario(reason: ReminderReason, level: RiskLevel): ReminderScenario = when (reason) {
        ReminderReason.DISTANCE_NEAR -> ReminderScenario.DISTANCE
        ReminderReason.HEAD_DOWN -> ReminderScenario.HEAD_DOWN
        ReminderReason.LEANING_FORWARD -> ReminderScenario.LEANING_FORWARD
        ReminderReason.SHOULDER_TILT -> ReminderScenario.SHOULDER_TILT
        ReminderReason.LOOKING_AT_DEVICE -> ReminderScenario.LOOKING_AT_DEVICE
        ReminderReason.DISTRACTED_LEFT -> ReminderScenario.DISTRACTED_LEFT
        ReminderReason.DISTRACTED_RIGHT -> ReminderScenario.DISTRACTED_RIGHT
        ReminderReason.DROWSINESS -> when (level) {
            RiskLevel.LIGHT -> ReminderScenario.DROWSINESS_LIGHT
            RiskLevel.MODERATE -> ReminderScenario.DROWSINESS_MODERATE
            RiskLevel.SEVERE -> ReminderScenario.DROWSINESS_SEVERE
        }
        ReminderReason.LIGHT_DARK -> ReminderScenario.LIGHT_DARK
        ReminderReason.LIGHT_BACKLIGHT -> ReminderScenario.LIGHT_BACKLIGHT
        ReminderReason.LIGHT_UNEVEN -> ReminderScenario.LIGHT_UNEVEN
        ReminderReason.SEDENTARY -> ReminderScenario.SEDENTARY
        ReminderReason.AWAY -> ReminderScenario.AWAY
        ReminderReason.PASTING -> ReminderScenario.PASTING
        ReminderReason.CAMERA_MOVED -> ReminderScenario.CAMERA_MOVED
    }

    fun resourceId(event: RiskEvent, persona: ReminderPersona): Int =
        resourceId(scenario(event), persona)

    fun resourceId(scenario: ReminderScenario, persona: ReminderPersona): Int = when (scenario) {
        ReminderScenario.DISTANCE -> personaResource(
            persona,
            R.string.reminder_voice_distance_gentle,
            R.string.reminder_voice_distance_coach,
            R.string.reminder_voice_distance_strict,
        )
        ReminderScenario.HEAD_DOWN -> personaResource(
            persona,
            R.string.reminder_voice_head_down_gentle,
            R.string.reminder_voice_head_down_coach,
            R.string.reminder_voice_head_down_strict,
        )
        ReminderScenario.LEANING_FORWARD -> personaResource(
            persona,
            R.string.reminder_voice_leaning_forward_gentle,
            R.string.reminder_voice_leaning_forward_coach,
            R.string.reminder_voice_leaning_forward_strict,
        )
        ReminderScenario.SHOULDER_TILT -> personaResource(
            persona,
            R.string.reminder_voice_shoulder_tilt_gentle,
            R.string.reminder_voice_shoulder_tilt_coach,
            R.string.reminder_voice_shoulder_tilt_strict,
        )
        ReminderScenario.LOOKING_AT_DEVICE -> personaResource(
            persona,
            R.string.reminder_voice_looking_device_gentle,
            R.string.reminder_voice_looking_device_coach,
            R.string.reminder_voice_looking_device_strict,
        )
        ReminderScenario.DISTRACTED_LEFT -> personaResource(
            persona,
            R.string.reminder_voice_distracted_left_gentle,
            R.string.reminder_voice_distracted_left_coach,
            R.string.reminder_voice_distracted_left_strict,
        )
        ReminderScenario.DISTRACTED_RIGHT -> personaResource(
            persona,
            R.string.reminder_voice_distracted_right_gentle,
            R.string.reminder_voice_distracted_right_coach,
            R.string.reminder_voice_distracted_right_strict,
        )
        ReminderScenario.DROWSINESS_LIGHT -> personaResource(
            persona,
            R.string.reminder_voice_drowsiness_light_gentle,
            R.string.reminder_voice_drowsiness_light_coach,
            R.string.reminder_voice_drowsiness_light_strict,
        )
        ReminderScenario.DROWSINESS_MODERATE -> personaResource(
            persona,
            R.string.reminder_voice_drowsiness_moderate_gentle,
            R.string.reminder_voice_drowsiness_moderate_coach,
            R.string.reminder_voice_drowsiness_moderate_strict,
        )
        ReminderScenario.DROWSINESS_SEVERE -> personaResource(
            persona,
            R.string.reminder_voice_drowsiness_severe_gentle,
            R.string.reminder_voice_drowsiness_severe_coach,
            R.string.reminder_voice_drowsiness_severe_strict,
        )
        ReminderScenario.LIGHT_DARK -> personaResource(
            persona,
            R.string.reminder_voice_light_dark_gentle,
            R.string.reminder_voice_light_dark_coach,
            R.string.reminder_voice_light_dark_strict,
        )
        ReminderScenario.LIGHT_BACKLIGHT -> personaResource(
            persona,
            R.string.reminder_voice_light_backlight_gentle,
            R.string.reminder_voice_light_backlight_coach,
            R.string.reminder_voice_light_backlight_strict,
        )
        ReminderScenario.LIGHT_UNEVEN -> personaResource(
            persona,
            R.string.reminder_voice_light_uneven_gentle,
            R.string.reminder_voice_light_uneven_coach,
            R.string.reminder_voice_light_uneven_strict,
        )
        ReminderScenario.SEDENTARY -> personaResource(
            persona,
            R.string.reminder_voice_sedentary_gentle,
            R.string.reminder_voice_sedentary_coach,
            R.string.reminder_voice_sedentary_strict,
        )
        ReminderScenario.AWAY -> personaResource(
            persona,
            R.string.reminder_voice_away_gentle,
            R.string.reminder_voice_away_coach,
            R.string.reminder_voice_away_strict,
        )
        ReminderScenario.PASTING -> personaResource(
            persona,
            R.string.reminder_voice_pasting_gentle,
            R.string.reminder_voice_pasting_coach,
            R.string.reminder_voice_pasting_strict,
        )
        ReminderScenario.CAMERA_MOVED -> personaResource(
            persona,
            R.string.reminder_voice_camera_moved_gentle,
            R.string.reminder_voice_camera_moved_coach,
            R.string.reminder_voice_camera_moved_strict,
        )
    }

    fun titleResourceId(scenario: ReminderScenario): Int = when (scenario) {
        ReminderScenario.DISTANCE -> R.string.reminder_title_distance
        ReminderScenario.HEAD_DOWN,
        ReminderScenario.PASTING,
        ReminderScenario.LEANING_FORWARD,
        ReminderScenario.SHOULDER_TILT,
        -> R.string.reminder_title_posture
        ReminderScenario.LOOKING_AT_DEVICE,
        ReminderScenario.DISTRACTED_LEFT,
        ReminderScenario.DISTRACTED_RIGHT,
        -> R.string.reminder_title_attention
        ReminderScenario.DROWSINESS_LIGHT,
        ReminderScenario.DROWSINESS_MODERATE,
        ReminderScenario.DROWSINESS_SEVERE,
        -> R.string.reminder_title_drowsiness
        ReminderScenario.LIGHT_DARK,
        ReminderScenario.LIGHT_BACKLIGHT,
        ReminderScenario.LIGHT_UNEVEN,
        -> R.string.reminder_title_light
        ReminderScenario.SEDENTARY -> R.string.reminder_title_sedentary
        ReminderScenario.AWAY -> R.string.reminder_title_away
        ReminderScenario.CAMERA_MOVED -> R.string.reminder_title_camera
    }

    private fun personaResource(
        persona: ReminderPersona,
        gentle: Int,
        coach: Int,
        strict: Int,
    ): Int = when (persona) {
        ReminderPersona.GENTLE -> gentle
        ReminderPersona.COACH -> coach
        ReminderPersona.STRICT -> strict
    }
}
