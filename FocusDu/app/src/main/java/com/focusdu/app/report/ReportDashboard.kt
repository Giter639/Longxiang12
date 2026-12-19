package com.focusdu.app.report

import com.focusdu.app.core.EventTypes
import com.focusdu.app.core.TrackEvent
import com.focusdu.app.data.db.PomodoroSessionEntity
import com.focusdu.app.data.db.ReportEntity

enum class ReportRiskKind {
    HEAD_DOWN,
    LEANING_FORWARD,
    SHOULDER_TILT,
    PASTING,
    DISTANCE_NEAR,
    DROWSINESS,
    LIGHT,
    SEDENTARY,
    DISTRACTION,
    AWAY,
}

data class ReportTimelineSegment(
    val state: String,
    val startOffsetMs: Long,
    val durationMs: Long,
)

data class ReportDashboardData(
    val report: ReportEntity,
    val session: PomodoroSessionEntity,
    val metrics: RoundMetrics,
    val riskMs: Map<ReportRiskKind, Long>,
    val timeline: List<ReportTimelineSegment>,
    val reminderOffsetsMs: List<Long>,
    val comparison: HistoryComparator.ComparisonResult?,
    val suggestions: List<String>,
    val restSummary: String?,
)

object ReportDashboardBuilder {

    fun build(
        report: ReportEntity,
        session: PomodoroSessionEntity,
        events: List<TrackEvent>,
        metrics: RoundMetrics,
        history: List<ReportEntity>,
        restSummary: String?,
    ): ReportDashboardData {
        val ordered = events.sortedBy { it.atMs }
        val focusStart = ordered.firstOrNull { it.type == EventTypes.FOCUS_START }?.atMs
        val focusEnd = ordered.lastOrNull { it.type == EventTypes.FOCUS_END }?.atMs
        val timeline = buildTimeline(ordered, focusStart, focusEnd)
        val reminderOffsets = if (focusStart != null) {
            ordered.filter {
                it.type == EventTypes.REMINDER_SHOWN &&
                    it.atMs in focusStart..(focusEnd ?: focusStart)
            }.map { it.atMs - focusStart }
        } else {
            emptyList()
        }

        return ReportDashboardData(
            report = report,
            session = session,
            metrics = metrics,
            riskMs = buildRiskMap(ordered),
            timeline = timeline,
            reminderOffsetsMs = reminderOffsets,
            comparison = HistoryComparator.compare(report, history),
            suggestions = ReportAdvisor.advise(metrics).take(3),
            restSummary = restSummary,
        )
    }

    private fun buildRiskMap(events: List<TrackEvent>): Map<ReportRiskKind, Long> {
        val values = linkedMapOf<ReportRiskKind, Long>()
        events.filter { it.type == EventTypes.STATE_SPAN && it.refId == "FOCUS" }.forEach { event ->
            val kind = riskKind(event.detail ?: return@forEach) ?: return@forEach
            values[kind] = (values[kind] ?: 0L) + event.metricMs.coerceAtLeast(0)
        }
        return values.filterValues { it > 0L }
            .toList()
            .sortedByDescending { it.second }
            .toMap(LinkedHashMap())
    }

    private fun riskKind(state: String): ReportRiskKind? = when (state) {
        "HEAD_DOWN" -> ReportRiskKind.HEAD_DOWN
        "LEANING_FORWARD" -> ReportRiskKind.LEANING_FORWARD
        "SHOULDER_TILT" -> ReportRiskKind.SHOULDER_TILT
        "PASTING" -> ReportRiskKind.PASTING
        "NEAR" -> ReportRiskKind.DISTANCE_NEAR
        "DROWSY" -> ReportRiskKind.DROWSINESS
        "LIGHT_ANOMALY" -> ReportRiskKind.LIGHT
        MetricDefs.SEDENTARY_STATE -> ReportRiskKind.SEDENTARY
        "DISTRACTED_LEFT",
        "DISTRACTED_RIGHT",
        "OFF_SCREEN",
        -> ReportRiskKind.DISTRACTION
        "AWAY" -> ReportRiskKind.AWAY
        else -> null
    }

    private fun buildTimeline(
        events: List<TrackEvent>,
        focusStart: Long?,
        focusEnd: Long?,
    ): List<ReportTimelineSegment> {
        if (focusStart == null || focusEnd == null || focusEnd <= focusStart) return emptyList()
        val stateSpans = events.filter {
            it.type == EventTypes.STATE_SPAN &&
                it.refId == "FOCUS" &&
                !it.detail.isNullOrBlank()
        }.sortedBy { it.atMs }

        val result = mutableListOf<ReportTimelineSegment>()
        var cursor: Long = focusStart
        for (event in stateSpans) {
            val start = (event.atMs - event.metricMs).coerceIn(focusStart, focusEnd)
            val end = event.atMs.coerceIn(focusStart, focusEnd)
            if (start >= cursor + GAP_MIN_MS) {
                result += ReportTimelineSegment("NO_DATA", cursor - focusStart, start - cursor)
            }
            if (end > start) {
                result += ReportTimelineSegment(
                    state = event.detail!!,
                    startOffsetMs = start - focusStart,
                    durationMs = end - start,
                )
                cursor = maxOf(cursor, end)
            }
        }
        if (focusEnd >= cursor + GAP_MIN_MS) {
            result += ReportTimelineSegment("NO_DATA", cursor - focusStart, focusEnd - cursor)
        }
        return result
    }

    private const val GAP_MIN_MS = 2_000L
}
