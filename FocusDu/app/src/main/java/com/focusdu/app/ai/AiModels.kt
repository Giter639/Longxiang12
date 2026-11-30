package com.focusdu.app.ai

enum class AiErrorKind {
    NOT_CONFIGURED,
    NO_REPORT,
    AUTH,
    BAD_REQUEST,
    NOT_FOUND,
    TIMEOUT,
    RATE_LIMITED,
    SERVICE_UNAVAILABLE,
    NETWORK,
    INVALID_RESPONSE,
}

class AiServiceException(
    val kind: AiErrorKind,
    cause: Throwable? = null,
) : Exception(kind.name, cause)

data class AiSettingsSnapshot(
    val configured: Boolean,
    val model: String,
)

enum class CoachInsightSource {
    DEEPSEEK,
    CACHED,
    LOCAL,
}

data class CoachReportContext(
    val sessionId: Long,
    val generatedAtWall: Long,
    val focusMinutes: Double,
    val effectiveStudyMinutes: Double,
    val highRiskMinutes: Double,
    val riskRatePercent: Int,
    val nearMinutes: Double,
    val headDownMinutes: Double,
    val drowsyMinutes: Double,
    val lightAnomalyMinutes: Double,
    val sedentaryMinutes: Double,
    val offScreenMinutes: Double,
    val awayMinutes: Double,
    val riskFirstHalfPercent: Int?,
    val riskSecondHalfPercent: Int?,
    val reminderCount: Int,
    val improvementRatePercent: Int?,
    val effectiveRestCount: Int,
    val effectiveRestMinutes: Double,
    val completenessPercent: Int,
    val missingData: List<String>,
    val localSummary: String,
    val localSuggestions: List<String>,
) {
    fun toPromptText(): String = buildString {
        // The opaque local session id is only used for caching, not sent to the model.
        appendLine("Focus minutes: ${fmt(focusMinutes)}")
        appendLine("Effective study minutes: ${fmt(effectiveStudyMinutes)}")
        appendLine("High-risk minutes: ${fmt(highRiskMinutes)}")
        appendLine("High-risk share percent: $riskRatePercent")
        appendLine("Risk breakdown minutes: near=$nearMinutes, head_down=$headDownMinutes, drowsy=$drowsyMinutes, light=$lightAnomalyMinutes, sedentary=$sedentaryMinutes, off_screen=$offScreenMinutes, away=$awayMinutes")
        appendLine("Risk time distribution: first_half_percent=${riskFirstHalfPercent ?: "unknown"}, second_half_percent=${riskSecondHalfPercent ?: "unknown"}")
        appendLine("Reminder count: $reminderCount")
        appendLine("Improvement within 60s percent: ${improvementRatePercent ?: "not_applicable"}")
        appendLine("Effective rest count: $effectiveRestCount")
        appendLine("Effective rest minutes: ${fmt(effectiveRestMinutes)}")
        appendLine("Visual-data completeness percent: $completenessPercent")
        appendLine("Missing data: ${missingData.joinToString().ifBlank { "none" }}")
        appendLine("Local rule summary follows:")
        appendLine(localSummary.take(2_000))
        appendLine("Local rule suggestions: ${localSuggestions.take(3).joinToString(" | ")}")
    }

    private fun fmt(value: Double): String = "%.1f".format(value)
}

data class AiReportInsight(
    val sessionId: Long,
    val summary: String,
    val suggestions: List<String>,
    val model: String,
    val generatedAtWall: Long,
    val source: CoachInsightSource,
)

data class AiQaTurn(
    val question: String,
    val answer: String,
    val createdAtWall: Long,
)
