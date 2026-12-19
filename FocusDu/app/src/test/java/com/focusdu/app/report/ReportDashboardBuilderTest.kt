package com.focusdu.app.report

import com.focusdu.app.core.EventTypes
import com.focusdu.app.core.TrackEvent
import com.focusdu.app.data.db.PomodoroSessionEntity
import com.focusdu.app.data.db.ReportEntity
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class ReportDashboardBuilderTest {

    @Test
    fun `builds separate risk categories timeline gaps and reminder offsets`() {
        val session = session()
        val report = report()
        val events = listOf(
            TrackEvent(10L, 1_000L, EventTypes.FOCUS_START),
            TrackEvent(10L, 6_000L, EventTypes.STATE_SPAN, "FOCUS", 5_000L, "HEAD_DOWN"),
            TrackEvent(10L, 7_000L, EventTypes.REMINDER_SHOWN, "r1", detail = "POSTURE:LIGHT"),
            TrackEvent(10L, 9_000L, EventTypes.STATE_SPAN, "FOCUS", 3_000L, "LEANING_FORWARD"),
            TrackEvent(10L, 11_000L, EventTypes.FOCUS_END, metricMs = 10_000L),
        )

        val dashboard = ReportDashboardBuilder.build(
            report = report,
            session = session,
            events = events,
            metrics = metrics(),
            history = emptyList(),
            restSummary = "有效休息",
        )

        assertEquals(5_000L, dashboard.riskMs[ReportRiskKind.HEAD_DOWN])
        assertEquals(3_000L, dashboard.riskMs[ReportRiskKind.LEANING_FORWARD])
        assertEquals(listOf(6_000L), dashboard.reminderOffsetsMs)
        assertEquals(
            listOf("HEAD_DOWN", "LEANING_FORWARD", "NO_DATA"),
            dashboard.timeline.map { it.state },
        )
        assertEquals(2_000L, dashboard.timeline.last().durationMs)
        assertFalse(dashboard.comparison!!.ready)
        assertEquals("有效休息", dashboard.restSummary)
    }

    @Test
    fun `attention states aggregate into distraction while posture remains separate`() {
        val events = listOf(
            TrackEvent(10L, 1_000L, EventTypes.FOCUS_START),
            TrackEvent(10L, 3_000L, EventTypes.STATE_SPAN, "FOCUS", 2_000L, "DISTRACTED_LEFT"),
            TrackEvent(10L, 5_000L, EventTypes.STATE_SPAN, "FOCUS", 2_000L, "DISTRACTED_RIGHT"),
            TrackEvent(10L, 7_000L, EventTypes.STATE_SPAN, "FOCUS", 2_000L, "SHOULDER_TILT"),
            TrackEvent(10L, 8_000L, EventTypes.FOCUS_END, metricMs = 7_000L),
        )

        val dashboard = ReportDashboardBuilder.build(
            report = report(),
            session = session(),
            events = events,
            metrics = metrics(),
            history = emptyList(),
            restSummary = null,
        )

        assertEquals(4_000L, dashboard.riskMs[ReportRiskKind.DISTRACTION])
        assertEquals(2_000L, dashboard.riskMs[ReportRiskKind.SHOULDER_TILT])
        assertTrue(dashboard.timeline.any { it.state == "DISTRACTED_RIGHT" })
        assertTrue(dashboard.timeline.none { it.state == "DISTRACTION" })
    }

    @Test
    fun `pasting maps to its own risk category`() {
        val events = listOf(
            TrackEvent(10L, 1_000L, EventTypes.FOCUS_START),
            TrackEvent(10L, 3_000L, EventTypes.STATE_SPAN, "FOCUS", 2_000L, "PASTING"),
            TrackEvent(10L, 5_000L, EventTypes.FOCUS_END, metricMs = 4_000L),
        )

        val dashboard = ReportDashboardBuilder.build(
            report = report(),
            session = session(),
            events = events,
            metrics = metrics(),
            history = emptyList(),
            restSummary = null,
        )

        assertEquals(2_000L, dashboard.riskMs[ReportRiskKind.PASTING])
        assertEquals("PASTING", dashboard.timeline.first().state)
    }

    private fun session() = PomodoroSessionEntity(
        sessionId = 10L,
        mode = "STANDARD",
        roundIndex = 1,
        focusTargetMs = 25 * 60_000L,
        breakTargetMs = 5 * 60_000L,
        startedAtWall = 1_700_000_000_000L,
        endedAtWall = 1_700_000_600_000L,
        outcome = "FINISHED",
        taskTitleSnapshot = "整理产品需求文档",
    )

    private fun report() = ReportEntity(
        sessionId = 10L,
        generatedAtWall = 1_700_000_700_000L,
        summaryText = "",
        focusMs = 10_000L,
        effectiveMs = 2_000L,
        riskRate = 0.8,
        reminderCount = 1,
        improvementRate = 1.0,
        effectiveRestCount = 1,
        completeness = 0.92,
        taskTitleSnapshot = "整理产品需求文档",
    )

    private fun metrics() = RoundMetrics(
        focusMs = 10_000L,
        effectiveStudyMs = 2_000L,
        highRiskMs = 8_000L,
        riskRate = 0.8,
        nearMs = 0L,
        headDownMs = 5_000L,
        drowsyMs = 0L,
        lightAnomalyMs = 0L,
        sedentaryMs = 0L,
        offScreenMs = 0L,
        awayMs = 0L,
        reminderCount = 1,
        improvementCount = 1,
        improvementRate = 1.0,
        breakMs = 300_000L,
        effectiveRestCount = 1,
        effectiveRestMs = 120_000L,
        sampleCount = 9,
        expectedSamples = 10,
        completeness = 0.92,
        missingDataFlags = emptyList(),
    )
}
