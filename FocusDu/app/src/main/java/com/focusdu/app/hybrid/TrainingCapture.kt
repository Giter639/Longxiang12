package com.focusdu.app.hybrid

import com.focusdu.app.vision.protocol.TrainingRawFeatures
import java.util.Locale

enum class TrainingCaptureStep(
    val label: String,
    val durationMs: Long,
) {
    CALIBRATION("calibration", 5_000L),
    NORMAL("normal", 25_000L),
    HEAD_DOWN("head_down", 20_000L),
    DISTRACTED_LEFT("distracted_left", 12_000L),
    DISTRACTED_RIGHT("distracted_right", 12_000L),
    DROWSY("drowsy", 12_000L),
    AWAY("away", 10_000L),
    RETURN("normal", 15_000L),
}

enum class TrainingScenario(val id: String) {
    FRONT("front_standard"),
    LEFT_30("left_30"),
    RIGHT_30("right_30"),
    LOW_POSITION("low_position"),
    HIGH_POSITION("high_position"),
    BACKLIGHT_OR_LOW_LIGHT("backlight_or_low_light"),
    DIFFERENT_SCENE("different_scene"),
}

data class TrainingCaptureProgress(
    val round: Int,
    val stepIndex: Int,
    val step: TrainingCaptureStep,
    val elapsedInStepMs: Long,
    val remainingMs: Long,
    val totalElapsedMs: Long,
)

data class TrainingCaptureRow(
    val round: Int,
    val tsSec: Double,
    val label: String,
    val features: TrainingRawFeatures,
)

object TrainingCapturePlan {
    const val DEFAULT_ROUNDS = 2
    const val MAX_ROUNDS = 10

    val roundDurationMs: Long = TrainingCaptureStep.entries.sumOf { it.durationMs }

    fun normalizedRounds(rounds: Int): Int = rounds.coerceIn(1, MAX_ROUNDS)

    fun totalDurationMs(rounds: Int = DEFAULT_ROUNDS): Long =
        roundDurationMs * normalizedRounds(rounds)

    fun progressAt(
        elapsedMs: Long,
        rounds: Int = DEFAULT_ROUNDS,
    ): TrainingCaptureProgress? {
        if (elapsedMs < 0L || elapsedMs >= totalDurationMs(rounds)) return null
        val round = (elapsedMs / roundDurationMs).toInt()
        var inRound = elapsedMs % roundDurationMs
        TrainingCaptureStep.entries.forEachIndexed { index, step ->
            if (inRound < step.durationMs) {
                return TrainingCaptureProgress(
                    round = round + 1,
                    stepIndex = index,
                    step = step,
                    elapsedInStepMs = inRound,
                    remainingMs = step.durationMs - inRound,
                    totalElapsedMs = elapsedMs,
                )
            }
            inRound -= step.durationMs
        }
        return null
    }

    fun labelAt(
        elapsedMs: Long,
        rounds: Int = DEFAULT_ROUNDS,
    ): String? = progressAt(elapsedMs, rounds)?.step?.label
}

object TrainingCsvEncoder {
    const val HEADER =
        "round,ts_s,label,raw_pitch,raw_yaw,face_scale,face_cx,face_cy," +
            "eye_open,mouth_open,smile,ear_x,ear_y,ear_z,sh_x,sh_y,sh_z," +
            "axis_x,axis_y,axis_z,lum_face,lum_frame"

    fun encode(rows: List<TrainingCaptureRow>): String = buildString {
        appendLine(HEADER)
        rows.forEach { row ->
            append("round")
            append(row.round)
            append(',')
            append(String.format(Locale.US, "%.4f", row.tsSec))
            append(',')
            append(row.label)
            row.features.csvValues().forEach { value ->
                append(',')
                append(String.format(Locale.US, "%.6f", value))
            }
            appendLine()
        }
    }
}
