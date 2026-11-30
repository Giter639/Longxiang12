package com.focusdu.app.ai

import com.focusdu.app.core.EventTypes
import com.focusdu.app.core.TrackEvent
import com.focusdu.app.data.db.ReportEntity
import com.focusdu.app.report.RoundMetrics
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class ReportCoachContextBuilderTest {

    @Test
    fun `calculates first and second half risk distribution`() {
        val events = listOf(
            event(0, EventTypes.FOCUS_START),
            event(60_000, EventTypes.STATE_SPAN, refId = "FOCUS", metricMs = 60_000, detail = "NEAR"),
            event(100_000, EventTypes.STATE_SPAN, refId = "FOCUS", metricMs = 40_000, detail = "HEAD_DOWN"),
            event(120_000, EventTypes.FOCUS_END, metricMs = 120_000),
        )

        val context = ReportCoachContextBuilder.build(
            report = report(),
            metrics = metrics(),
            events = events,
            localSuggestions = listOf("one", "two", "three", "four"),
        )

        assertEquals(60, context.riskFirstHalfPercent)
        assertEquals(40, context.riskSecondHalfPercent)
        assertEquals(listOf("one", "two", "three"), context.localSuggestions)
        assertEquals(120_000L / 60_000.0, context.focusMinutes, 1e-9)
    }

    @Test
    fun `prompt excludes local session id and raw sensor material`() {
        val prompt = ReportCoachContextBuilder.build(
            report = report(),
            metrics = metrics(),
            events = listOf(
                event(0, EventTypes.FOCUS_START),
                event(60_000, EventTypes.FOCUS_END, metricMs = 60_000),
            ),
            localSuggestions = emptyList(),
        ).toPromptText()

        assertFalse(prompt.contains("Session ID"))
        assertFalse(prompt.contains("camera"))
        assertFalse(prompt.contains("raw"))
        assertTrue(prompt.contains("High-risk share percent"))
    }

    private fun event(
        atMs: Long,
        type: String,
        refId: String? = null,
        metricMs: Long = 0L,
        detail: String? = null,
    ) = TrackEvent(
        sessionId = 42L,
        atMs = atMs,
        type = type,
        refId = refId,
        metricMs = metricMs,
        detail = detail,
    )

    private fun report() = ReportEntity(
        sessionId = 42L,
        generatedAtWall = 1_700_000_000_000L,
        summaryText = "Local summary",
        focusMs = 120_000L,
        effectiveMs = 60_000L,
        riskRate = 0.5,
        reminderCount = 2,
        improvementRate = 0.5,
        effectiveRestCount = 1,
        completeness = 1.0,
    )

    private fun metrics() = RoundMetrics(
        focusMs = 120_000L,
        effectiveStudyMs = 60_000L,
        highRiskMs = 100_000L,
        riskRate = 0.833,
        nearMs = 60_000L,
        headDownMs = 40_000L,
        drowsyMs = 0L,
        lightAnomalyMs = 0L,
        sedentaryMs = 0L,
        offScreenMs = 0L,
        awayMs = 0L,
        reminderCount = 2,
        improvementCount = 1,
        improvementRate = 0.5,
        breakMs = 60_000L,
        effectiveRestCount = 1,
        effectiveRestMs = 60_000L,
        sampleCount = 120,
        expectedSamples = 120,
        completeness = 1.0,
        missingDataFlags = emptyList(),
    )
}
