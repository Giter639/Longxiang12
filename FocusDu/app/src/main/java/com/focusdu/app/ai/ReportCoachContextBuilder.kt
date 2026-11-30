package com.focusdu.app.ai

import com.focusdu.app.core.EventTypes
import com.focusdu.app.core.TrackEvent
import com.focusdu.app.data.db.ReportEntity
import com.focusdu.app.report.MetricDefs
import com.focusdu.app.report.RoundMetrics
import kotlin.math.roundToInt

object ReportCoachContextBuilder {

    fun build(
        report: ReportEntity,
        metrics: RoundMetrics,
        events: List<TrackEvent>,
        localSuggestions: List<String>,
    ): CoachReportContext {
        val start = events.firstOrNull { it.type == EventTypes.FOCUS_START }?.atMs
        val end = events.lastOrNull { it.type == EventTypes.FOCUS_END || it.type == EventTypes.GIVE_UP }?.atMs
        val distribution = riskDistribution(events, start, end)
        return CoachReportContext(
            sessionId = report.sessionId,
            generatedAtWall = report.generatedAtWall,
            focusMinutes = minutes(metrics.focusMs),
            effectiveStudyMinutes = minutes(metrics.effectiveStudyMs),
            highRiskMinutes = minutes(metrics.highRiskMs),
            riskRatePercent = (metrics.riskRate * 100).roundToInt(),
            nearMinutes = minutes(metrics.nearMs),
            headDownMinutes = minutes(metrics.headDownMs),
            drowsyMinutes = minutes(metrics.drowsyMs),
            lightAnomalyMinutes = minutes(metrics.lightAnomalyMs),
            sedentaryMinutes = minutes(metrics.sedentaryMs),
            offScreenMinutes = minutes(metrics.offScreenMs),
            awayMinutes = minutes(metrics.awayMs),
            riskFirstHalfPercent = distribution?.first,
            riskSecondHalfPercent = distribution?.second,
            reminderCount = metrics.reminderCount,
            improvementRatePercent = metrics.improvementRate
                .takeIf { it >= 0.0 }
                ?.let { (it * 100).roundToInt() },
            effectiveRestCount = metrics.effectiveRestCount,
            effectiveRestMinutes = minutes(metrics.effectiveRestMs),
            completenessPercent = (metrics.completeness * 100).roundToInt(),
            missingData = metrics.missingDataFlags,
            localSummary = report.summaryText,
            localSuggestions = localSuggestions.take(3),
        )
    }

    private fun riskDistribution(
        events: List<TrackEvent>,
        sessionStartMs: Long?,
        sessionEndMs: Long?,
    ): Pair<Int, Int>? {
        if (sessionStartMs == null || sessionEndMs == null || sessionEndMs <= sessionStartMs) return null
        val midpoint = sessionStartMs + (sessionEndMs - sessionStartMs) / 2
        var firstHalfRiskMs = 0L
        var secondHalfRiskMs = 0L
        events.asSequence()
            .filter { it.type == EventTypes.STATE_SPAN && it.refId == "FOCUS" }
            .filter { it.detail in MetricDefs.HIGH_RISK_STATES }
            .forEach { span ->
                val spanStart = (span.atMs - span.metricMs).coerceAtLeast(sessionStartMs)
                val spanEnd = span.atMs.coerceAtMost(sessionEndMs)
                if (spanEnd > spanStart) {
                    firstHalfRiskMs += overlap(spanStart, spanEnd, sessionStartMs, midpoint)
                    secondHalfRiskMs += overlap(spanStart, spanEnd, midpoint, sessionEndMs)
                }
            }
        val total = firstHalfRiskMs + secondHalfRiskMs
        if (total <= 0L) return null
        return (
            (firstHalfRiskMs * 100.0 / total).roundToInt() to
                (secondHalfRiskMs * 100.0 / total).roundToInt()
            )
    }

    private fun overlap(start: Long, end: Long, windowStart: Long, windowEnd: Long): Long =
        (minOf(end, windowEnd) - maxOf(start, windowStart)).coerceAtLeast(0L)

    private fun minutes(ms: Long): Double = ms / 60_000.0
}
