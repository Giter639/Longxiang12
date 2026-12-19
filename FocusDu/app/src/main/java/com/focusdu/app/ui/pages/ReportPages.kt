package com.focusdu.app.ui.pages

import android.graphics.Typeface
import android.graphics.drawable.GradientDrawable
import android.content.res.ColorStateList
import android.text.InputType
import android.view.Gravity
import android.view.View
import android.widget.EditText
import android.widget.FrameLayout
import android.widget.LinearLayout
import android.widget.TextView
import androidx.appcompat.app.AlertDialog
import androidx.core.content.ContextCompat
import androidx.lifecycle.lifecycleScope
import com.focusdu.app.R
import com.focusdu.app.ai.CoachInsightSource
import com.focusdu.app.data.db.ReportEntity
import com.focusdu.app.report.HistoryComparator
import com.focusdu.app.report.ReportDashboardData
import com.focusdu.app.report.ReportRiskKind
import com.focusdu.app.ui.common.AppSessionViewModel
import com.focusdu.app.ui.common.BasePageFragment
import com.focusdu.app.ui.common.ReportComparisonView
import com.focusdu.app.ui.common.ReportDonutView
import com.focusdu.app.ui.common.ReportRingView
import com.focusdu.app.ui.common.ReportTimelineView
import com.focusdu.app.ui.common.TrendLineChart
import com.google.android.material.button.MaterialButton
import kotlinx.coroutines.launch
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import kotlin.math.abs
import kotlin.math.roundToInt

/**
 * P12–P14：报告与对比。数据全部来自 Room 埋点重算（口径见 MetricDefs，D5 前与 R2 定稿）。
 */

/** P12 本轮报告：交互式数据总览，所有值均从同一份埋点重算。 */
class P12RoundReportPage : BasePageFragment() {
    override val ownerTag = "R1 报告 T6-01/T6-02 · X57 数据可视化"
    override val hintText = "环形图、风险构成、专注时间线和历史对比均来自本地埋点重算。"

    private var currentReport: ReportEntity? = null
    private lateinit var dashboardRoot: LinearLayout
    private lateinit var aiBody: LinearLayout
    private lateinit var aiToggleButton: MaterialButton
    private lateinit var localSuggestionsText: TextView
    private lateinit var aiConfigStatus: TextView
    private lateinit var aiRuntimeStatus: TextView
    private lateinit var aiInsightText: TextView
    private lateinit var aiSuggestionsText: TextView
    private lateinit var aiQaLog: TextView
    private lateinit var aiQuestionInput: EditText
    private lateinit var aiGenerateButton: MaterialButton
    private lateinit var aiSendButton: MaterialButton
    private var aiExpanded = false

    override fun onPageReady(view: View) {
        dashboardRoot = LinearLayout(requireContext()).apply {
            orientation = LinearLayout.VERTICAL
            layoutParams = LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT,
                LinearLayout.LayoutParams.WRAP_CONTENT,
            )
        }
        binding.pageBody.addView(dashboardRoot)
        addAiCoachCard()

        viewLifecycleOwner.lifecycleScope.launch {
            binding.pageStatus.text = getString(R.string.p12_loading_report)
            val historicalSessionId = arguments?.getLong(ARG_SESSION_ID, 0L) ?: 0L
            val historical = historicalSessionId > 0L
            val report = if (historical) {
                vm.reportBySession(historicalSessionId)
            } else {
                vm.generateReport()
            }
            if (report == null) {
                renderNoReport()
            } else {
                loadReport(report, historical)
            }
        }
        viewLifecycleOwner.lifecycleScope.launch {
            vm.aiCoachUi.collect(::renderAiState)
        }
    }

    private suspend fun loadReport(report: ReportEntity, historical: Boolean) {
        currentReport = report
        if (historical) {
            binding.pageHint.visibility = View.VISIBLE
            binding.pageHint.text = getString(
                R.string.p12_history_banner_fmt,
                formatReportDate(report.generatedAtWall),
            )
        } else {
            binding.pageHint.visibility = View.GONE
        }
        vm.openAiReport(report.sessionId)
        val dashboard = vm.reportDashboard(report.sessionId)
        if (dashboard == null) {
            renderNoReport()
        } else {
            renderDashboard(dashboard)
            if (historical) {
                binding.pageStatus.text = getString(R.string.p12_history_page_status)
            }
        }
        renderAiState(vm.aiCoachUi.value)
    }

    private fun renderNoReport() {
        dashboardRoot.removeAllViews()
        updateLocalSuggestions(emptyList())
        binding.pageStatus.text = getString(R.string.p12_dashboard_no_report)
        val card = addCard(getString(R.string.p12_dashboard_insufficient_title), dashboardRoot)
        card.addView(bodyText(getString(R.string.p12_dashboard_no_report), 13f, R.color.focusdu_ink_secondary))
    }

    private fun renderDashboard(data: ReportDashboardData) {
        dashboardRoot.removeAllViews()
        binding.pageStatus.text = getString(R.string.p12_dashboard_page_status)
        updateLocalSuggestions(data.suggestions)
        if (!data.metrics.canSupportConclusions) {
            renderInsufficient(data)
            return
        }
        renderSummary(data)
        renderDistribution(data)
        renderTimeline(data)
        renderMiniMetrics(data)
        renderComparison(data)
    }

    private fun renderInsufficient(data: ReportDashboardData) {
        val card = addCard(getString(R.string.p12_dashboard_insufficient_title), dashboardRoot)
        card.addView(bodyText(
            getString(
                R.string.p12_dashboard_insufficient_body_fmt,
                data.metrics.sampleCount,
                data.metrics.expectedSamples,
                (data.metrics.completeness * 100).roundToInt(),
            ),
            13f,
            R.color.focusdu_ink_secondary,
        ))
    }

    private fun renderSummary(data: ReportDashboardData) {
        val ctx = requireContext()
        val card = addCard(null, dashboardRoot)
        val head = LinearLayout(ctx).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
        }
        val title = TextView(ctx).apply {
            text = data.session.taskTitleSnapshot ?: getString(R.string.p06_task_free)
            textSize = 18f
            setTextColor(ContextCompat.getColor(ctx, R.color.focusdu_ink))
            setTypeface(typeface, Typeface.BOLD)
            maxLines = 1
            ellipsize = android.text.TextUtils.TruncateAt.END
            layoutParams = LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f)
        }
        val trust = pill(
            getString(
                R.string.p12_dashboard_trust_fmt,
                (data.metrics.completeness * 100).roundToInt(),
            ),
            R.color.focusdu_primary_tint,
            R.color.focusdu_primary_dark,
        )
        head.addView(title)
        head.addView(trust, LinearLayout.LayoutParams(
            LinearLayout.LayoutParams.WRAP_CONTENT,
            LinearLayout.LayoutParams.WRAP_CONTENT,
        ).apply { marginStart = dp(8) })
        card.addView(head)

        val summary = LinearLayout(ctx).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            layoutParams = LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT,
                LinearLayout.LayoutParams.WRAP_CONTENT,
            ).apply { topMargin = dp(16) }
        }
        val ring = ReportRingView(ctx).apply {
            layoutParams = LinearLayout.LayoutParams(dp(126), dp(126))
            val ratio = if (data.metrics.focusMs > 0) {
                data.metrics.effectiveStudyMs.toFloat() / data.metrics.focusMs
            } else {
                0f
            }
            configure(
                progress = ratio,
                centerText = "${(ratio * 100).roundToInt()}%",
                labelText = getString(R.string.p12_dashboard_effective),
            )
        }
        val stats = LinearLayout(ctx).apply {
            orientation = LinearLayout.VERTICAL
            layoutParams = LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f)
                .apply { marginStart = dp(14) }
        }
        stats.addView(statLine(
            getString(R.string.p12_dashboard_focus_duration),
            fmtDuration(data.metrics.focusMs),
        ))
        stats.addView(statLine(
            getString(R.string.p12_dashboard_high_risk),
            fmtDuration(data.metrics.highRiskMs),
        ))
        stats.addView(statLine(
            getString(R.string.p12_dashboard_reminder_count),
            getString(R.string.p12_dashboard_count_fmt, data.metrics.reminderCount),
        ))
        summary.addView(ring)
        summary.addView(stats)
        card.addView(summary)
    }

    private fun renderDistribution(data: ReportDashboardData) {
        val ctx = requireContext()
        val card = addCard(getString(R.string.p12_dashboard_distribution_title), dashboardRoot)
        card.addView(bodyText(
            getString(R.string.p12_dashboard_distribution_hint),
            10f,
            R.color.focusdu_text_hint,
        ))
        val tabs = LinearLayout(ctx).apply {
            orientation = LinearLayout.HORIZONTAL
            layoutParams = LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT,
                LinearLayout.LayoutParams.WRAP_CONTENT,
            ).apply { topMargin = dp(10) }
        }
        val focusTab = dashboardTab(getString(R.string.p12_dashboard_tab_focus))
        val riskTab = dashboardTab(getString(R.string.p12_dashboard_tab_risk))
        tabs.addView(focusTab, LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f))
        tabs.addView(riskTab, LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f).apply {
            marginStart = dp(6)
        })
        card.addView(tabs)
        val modeContent = LinearLayout(ctx).apply {
            orientation = LinearLayout.VERTICAL
            layoutParams = LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT,
                LinearLayout.LayoutParams.WRAP_CONTENT,
            ).apply { topMargin = dp(12) }
        }
        card.addView(modeContent)
        fun showMode(risk: Boolean) {
            styleDashboardTab(focusTab, !risk)
            styleDashboardTab(riskTab, risk)
            renderDistributionMode(modeContent, data, risk)
        }
        focusTab.setOnClickListener { showMode(false) }
        riskTab.setOnClickListener { showMode(true) }
        showMode(false)
    }

    private fun renderDistributionMode(
        container: LinearLayout,
        data: ReportDashboardData,
        riskMode: Boolean,
    ) {
        val ctx = requireContext()
        container.removeAllViews()
        val row = LinearLayout(ctx).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
        }
        val chartFrame = FrameLayout(ctx).apply {
            layoutParams = LinearLayout.LayoutParams(0, dp(180), 1.08f)
        }
        val donut = ReportDonutView(ctx).apply {
            layoutParams = FrameLayout.LayoutParams(
                FrameLayout.LayoutParams.MATCH_PARENT,
                FrameLayout.LayoutParams.MATCH_PARENT,
                Gravity.CENTER,
            )
        }
        val center = LinearLayout(ctx).apply {
            orientation = LinearLayout.VERTICAL
            gravity = Gravity.CENTER
            layoutParams = FrameLayout.LayoutParams(dp(84), dp(84), Gravity.CENTER)
        }
        val centerValue = TextView(ctx).apply {
            gravity = Gravity.CENTER
            textSize = 17f
            setTextColor(ContextCompat.getColor(ctx, R.color.focusdu_ink))
            setTypeface(typeface, Typeface.BOLD)
        }
        val centerLabel = TextView(ctx).apply {
            gravity = Gravity.CENTER
            textSize = 10f
            setTextColor(ContextCompat.getColor(ctx, R.color.focusdu_ink_secondary))
        }
        center.addView(centerValue)
        center.addView(centerLabel)
        chartFrame.addView(donut)
        chartFrame.addView(center)
        val legend = LinearLayout(ctx).apply {
            orientation = LinearLayout.VERTICAL
            layoutParams = LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 0.92f)
                .apply { marginStart = dp(6) }
        }
        val detail = bodyText("", 11f, R.color.focusdu_ink_secondary)
        detail.setPadding(dp(10), dp(9), dp(10), dp(9))
        detail.background = roundedBackground(R.color.focusdu_primary_tint, 12)
        detail.layoutParams = LinearLayout.LayoutParams(
            LinearLayout.LayoutParams.MATCH_PARENT,
            LinearLayout.LayoutParams.WRAP_CONTENT,
        ).apply { topMargin = dp(8) }

        val segments = if (riskMode) riskSegments(data) else focusSegments(data)
        val legendViews = linkedMapOf<String, TextView>()
        val total = segments.sumOf { it.value }.coerceAtLeast(1L)

        fun updateSelection(segment: ReportDonutView.Segment) {
            val pct = (segment.value.toDouble() / total * 100).roundToInt()
            centerValue.text = fmtDuration(segment.value)
            centerLabel.text = "${segment.label} · $pct%"
            detail.text = if (riskMode) {
                getString(
                    R.string.p12_dashboard_risk_detail_fmt,
                    segment.label,
                    pct,
                    fmtDuration(segment.value),
                )
            } else {
                getString(R.string.p12_dashboard_focus_detail_fmt, segment.label, pct)
            }
            legendViews.forEach { (key, view) ->
                view.background = if (key == segment.key) {
                    roundedBackground(R.color.focusdu_primary_tint, 999)
                } else {
                    null
                }
                view.setTextColor(ContextCompat.getColor(
                    ctx,
                    if (key == segment.key) R.color.focusdu_primary_dark else R.color.focusdu_ink_secondary,
                ))
            }
        }

        segments.forEach { segment ->
            val item = TextView(ctx).apply {
                text = segment.label
                textSize = 10.5f
                gravity = Gravity.CENTER_VERTICAL
                minHeight = dp(32)
                isClickable = true
                isFocusable = true
                compoundDrawablePadding = dp(6)
                setPadding(dp(7), dp(4), dp(8), dp(4))
                setCompoundDrawables(circleDrawable(segment.color), null, null, null)
                setOnClickListener { donut.select(segment.key) }
            }
            legendViews[segment.key] = item
            legend.addView(item, LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT,
                LinearLayout.LayoutParams.WRAP_CONTENT,
            ).apply { bottomMargin = dp(2) })
        }
        donut.onSelected = ::updateSelection
        if (segments.isNotEmpty()) {
            donut.setData(segments)
        } else {
            centerValue.text = getString(R.string.p12_dashboard_dash)
            centerLabel.text = getString(R.string.p12_dashboard_high_risk_time)
            detail.text = ""
        }
        row.addView(chartFrame)
        row.addView(legend)
        container.addView(row)
        container.addView(detail)
    }

    private fun renderTimeline(data: ReportDashboardData) {
        val ctx = requireContext()
        val card = addCard(getString(R.string.p12_dashboard_timeline_title), dashboardRoot)
        card.addView(bodyText(
            getString(R.string.p12_dashboard_timeline_markers_fmt, data.reminderOffsetsMs.size),
            10f,
            R.color.focusdu_text_hint,
        ))
        if (data.timeline.isEmpty()) {
            card.addView(bodyText(
                getString(R.string.p12_dashboard_timeline_empty),
                12f,
                R.color.focusdu_ink_secondary,
            ))
            return
        }
        val totalMs = data.timeline.sumOf { it.durationMs }.coerceAtLeast(1L)
        val range = LinearLayout(ctx).apply {
            orientation = LinearLayout.HORIZONTAL
            layoutParams = LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT,
                LinearLayout.LayoutParams.WRAP_CONTENT,
            ).apply { topMargin = dp(8) }
        }
        val rangeStart = bodyText(
            clockAt(data.session.startedAtWall, 0L),
            9f,
            R.color.focusdu_text_hint,
        )
        val rangeEnd = bodyText(
            clockAt(data.session.startedAtWall, totalMs),
            9f,
            R.color.focusdu_text_hint,
        ).apply { gravity = Gravity.END }
        range.addView(rangeStart, LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f))
        range.addView(rangeEnd, LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f))
        card.addView(range)

        val timeline = ReportTimelineView(ctx).apply {
            layoutParams = LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT,
                dp(50),
            ).apply { topMargin = dp(4) }
        }
        val detailRow = LinearLayout(ctx).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            setPadding(dp(10), dp(8), dp(10), dp(8))
            background = roundedBackground(R.color.focusdu_primary_tint, 12)
            layoutParams = LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT,
                LinearLayout.LayoutParams.WRAP_CONTENT,
            ).apply { topMargin = dp(8) }
        }
        val detailDot = View(ctx).apply {
            layoutParams = LinearLayout.LayoutParams(dp(10), dp(10)).apply { marginEnd = dp(9) }
            background = circleDrawable(ContextCompat.getColor(ctx, R.color.focusdu_warning))
        }
        val detailText = LinearLayout(ctx).apply {
            orientation = LinearLayout.VERTICAL
            layoutParams = LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f)
        }
        val detailTitle = bodyText("", 12f, R.color.focusdu_ink).apply {
            setTypeface(typeface, Typeface.BOLD)
        }
        val detailSub = bodyText("", 10f, R.color.focusdu_ink_secondary)
        detailText.addView(detailTitle)
        detailText.addView(detailSub)
        detailRow.addView(detailDot)
        detailRow.addView(detailText)
        card.addView(timeline)
        card.addView(detailRow)

        timeline.onSelected = { segment, _ ->
            detailDot.background = circleDrawable(stateColor(segment.state))
            detailTitle.text = getString(
                R.string.p12_dashboard_timeline_detail_fmt,
                stateLabel(segment.state),
                fmtDuration(segment.durationMs),
            )
            detailSub.text = getString(
                R.string.p12_dashboard_timeline_range_fmt,
                clockAt(data.session.startedAtWall, segment.startOffsetMs),
                clockAt(data.session.startedAtWall, segment.startOffsetMs + segment.durationMs),
            )
        }
        val selected = data.timeline.indexOfFirst { it.state != "NORMAL" }.takeIf { it >= 0 } ?: 0
        timeline.setData(
            data.timeline.map {
                ReportTimelineView.Segment(
                    state = it.state,
                    label = stateLabel(it.state),
                    startOffsetMs = it.startOffsetMs,
                    durationMs = it.durationMs,
                    color = stateColor(it.state),
                )
            },
            data.reminderOffsetsMs,
            selected,
        )
    }

    private fun renderMiniMetrics(data: ReportDashboardData) {
        val ctx = requireContext()
        val row = LinearLayout(ctx).apply {
            orientation = LinearLayout.HORIZONTAL
        }
        dashboardRoot.addView(row, LinearLayout.LayoutParams(
            LinearLayout.LayoutParams.MATCH_PARENT,
            LinearLayout.LayoutParams.WRAP_CONTENT,
        ))
        val improvementCard = addCard(null, row).apply {
            layoutParams = LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f)
                .apply { marginEnd = dp(6) }
        }
        val restCard = addCard(null, row).apply {
            layoutParams = LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f)
                .apply { marginStart = dp(6) }
        }
        val improvementRatio = if (data.metrics.reminderCount > 0) {
            data.metrics.improvementRate.coerceAtLeast(0.0).toFloat()
        } else {
            0f
        }
        miniMetric(
            improvementCard,
            getString(R.string.p12_dashboard_improvement_title),
            if (data.metrics.reminderCount > 0) {
                getString(
                    R.string.p12_dashboard_improvement_value_fmt,
                    data.metrics.improvementCount,
                    data.metrics.reminderCount,
                )
            } else {
                getString(R.string.p12_dashboard_dash)
            },
            if (data.metrics.reminderCount > 0) {
                getString(R.string.p12_dashboard_improvement_note)
            } else {
                getString(R.string.p12_dashboard_improvement_none)
            },
            if (data.metrics.reminderCount > 0) "${(improvementRatio * 100).roundToInt()}%" else "—",
            improvementRatio,
            R.color.focusdu_ok,
        )
        miniMetric(
            restCard,
            getString(R.string.p12_dashboard_rest_title),
            getString(R.string.p12_dashboard_rest_effective),
            getString(R.string.p12_dashboard_rest_note_fmt, fmtDuration(data.metrics.effectiveRestMs)),
            "${data.metrics.effectiveRestCount}",
            if (data.metrics.effectiveRestCount > 0) 1f else 0f,
            R.color.focusdu_break_blue,
        )
    }

    private fun renderComparison(data: ReportDashboardData) {
        val ctx = requireContext()
        val comparison = data.comparison
        val card = addCard(getString(R.string.p12_dashboard_compare_title), dashboardRoot)
        if (comparison == null || !comparison.ready) {
            card.addView(bodyText(
                comparison?.reason ?: getString(R.string.p12_dashboard_compare_prompt),
                12f,
                R.color.focusdu_ink_secondary,
            ))
            return
        }
        card.addView(bodyText(
            getString(R.string.p12_dashboard_compare_hint),
            10f,
            R.color.focusdu_text_hint,
        ))
        val note = bodyText(
            getString(R.string.p12_dashboard_compare_prompt),
            10f,
            R.color.focusdu_ink_secondary,
        ).apply {
            setPadding(dp(9), dp(8), dp(9), dp(8))
            background = roundedBackground(R.color.focusdu_primary_tint, 12)
            layoutParams = LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT,
                LinearLayout.LayoutParams.WRAP_CONTENT,
            ).apply { topMargin = dp(4) }
        }
        val chart = ReportComparisonView(ctx).apply {
            layoutParams = LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT,
                LinearLayout.LayoutParams.WRAP_CONTENT,
            )
        }
        val viewRows = comparison.rows.map { row ->
            val reference = row.medianLast7 ?: row.previous ?: row.current
            val maxValue = maxOf(row.current, row.previous ?: 0.0, reference, 1.0) * 1.15
            ReportComparisonView.Row(
                key = row.name,
                label = row.name,
                current = row.current,
                median = reference,
                maxValue = maxValue,
                currentText = fmtNumber(row.current),
                medianText = fmtNumber(reference),
                betterWhenLower = row.betterWhenLower,
            )
        }
        chart.onSelected = { row ->
            val reference = row.median
            val same = abs(reference) < 1e-9 || abs(row.current - reference) / abs(reference) <= 0.05
            val direction = when {
                same -> getString(R.string.p12_dashboard_compare_same)
                row.betterWhenLower && row.current < reference -> getString(R.string.p12_dashboard_compare_better)
                !row.betterWhenLower && row.current > reference -> getString(R.string.p12_dashboard_compare_better)
                else -> getString(R.string.p12_dashboard_compare_worse)
            }
            note.text = getString(
                R.string.p12_dashboard_compare_detail_fmt,
                row.label,
                row.currentText,
                row.medianText,
                direction,
            )
        }
        chart.setRows(viewRows)
        card.addView(chart)
        card.addView(note)
    }

    private fun addAiCoachCard() {
        val ctx = requireContext()
        val card = addCard(getString(R.string.p12_ai_section)).apply {
            tag = "ai_coach_card"
        }
        aiToggleButton = addButtonInto(card, getString(R.string.p12_dashboard_ai_expand)) {
            setAiExpanded(!aiExpanded)
        }
        aiBody = LinearLayout(ctx).apply {
            orientation = LinearLayout.VERTICAL
            visibility = View.GONE
            layoutParams = LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT,
                LinearLayout.LayoutParams.WRAP_CONTENT,
            ).apply { topMargin = dp(8) }
        }
        card.addView(aiBody)
        aiBody.addView(bodyText(
            getString(R.string.p12_dashboard_local_suggestion_title),
            13f,
            R.color.focusdu_ink,
            bold = true,
        ))
        localSuggestionsText = bodyText(
            getString(R.string.p12_dashboard_local_suggestion_empty),
            12f,
            R.color.focusdu_ink_secondary,
        )
        aiBody.addView(localSuggestionsText)
        aiBody.addView(bodyText(
            getString(R.string.p12_ai_description),
            12f,
            R.color.focusdu_ink_secondary,
            topMarginDp = 12,
        ))
        aiBody.addView(bodyText(
            getString(R.string.p12_ai_privacy),
            10f,
            R.color.focusdu_text_hint,
            topMarginDp = 6,
        ))

        aiConfigStatus = TextView(ctx).apply {
            textSize = 11f
            setTextColor(ContextCompat.getColor(ctx, R.color.focusdu_primary_dark))
            layoutParams = LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT,
                LinearLayout.LayoutParams.WRAP_CONTENT,
            ).apply { topMargin = dp(10) }
        }
        aiBody.addView(aiConfigStatus)

        val actionRow = LinearLayout(ctx).apply {
            orientation = LinearLayout.HORIZONTAL
            layoutParams = LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT,
                LinearLayout.LayoutParams.WRAP_CONTENT,
            ).apply { topMargin = dp(6) }
        }
        val configButton = addButtonInto(actionRow, getString(R.string.p12_ai_configure_button)) {
            showAiConfigDialog()
        }
        configButton.layoutParams = LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f).apply {
            marginEnd = dp(4)
        }
        aiGenerateButton = addButtonInto(actionRow, getString(R.string.p12_ai_generate)) {
            val report = currentReport
            if (report == null) {
                binding.pageStatus.text = getString(R.string.p12_ai_need_report)
            } else if (!vm.aiSettingsSnapshot().configured) {
                aiRuntimeStatus.text = getString(R.string.p12_ai_error_not_configured)
                aiRuntimeStatus.visibility = View.VISIBLE
                showAiConfigDialog()
            } else {
                vm.generateAiInsight(
                    report.sessionId,
                    force = vm.aiCoachUi.value.insight != null,
                )
            }
        }
        aiGenerateButton.layoutParams = LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f).apply {
            marginStart = dp(4)
        }
        aiBody.addView(actionRow)

        aiRuntimeStatus = TextView(ctx).apply {
            textSize = 11f
            setTextColor(ContextCompat.getColor(ctx, R.color.focusdu_warning))
            visibility = View.GONE
            layoutParams = LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT,
                LinearLayout.LayoutParams.WRAP_CONTENT,
            ).apply { topMargin = dp(6) }
        }
        aiBody.addView(aiRuntimeStatus)

        aiInsightText = TextView(ctx).apply {
            textSize = 14f
            setTextColor(ContextCompat.getColor(ctx, R.color.focusdu_ink))
            setLineSpacing(dp(3).toFloat(), 1f)
            visibility = View.GONE
            layoutParams = LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT,
                LinearLayout.LayoutParams.WRAP_CONTENT,
            ).apply { topMargin = dp(8) }
        }
        aiSuggestionsText = TextView(ctx).apply {
            textSize = 12f
            setTextColor(ContextCompat.getColor(ctx, R.color.focusdu_ink_secondary))
            setLineSpacing(dp(3).toFloat(), 1f)
            visibility = View.GONE
            layoutParams = LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT,
                LinearLayout.LayoutParams.WRAP_CONTENT,
            ).apply { topMargin = dp(6) }
        }
        aiBody.addView(aiInsightText)
        aiBody.addView(aiSuggestionsText)

        aiBody.addView(TextView(ctx).apply {
            setText(R.string.p12_ai_qa_title)
            textSize = 13f
            setTypeface(typeface, Typeface.BOLD)
            setTextColor(ContextCompat.getColor(ctx, R.color.focusdu_ink))
            layoutParams = LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT,
                LinearLayout.LayoutParams.WRAP_CONTENT,
            ).apply { topMargin = dp(14) }
        })

        val questionRow = LinearLayout(ctx).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            layoutParams = LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT,
                LinearLayout.LayoutParams.WRAP_CONTENT,
            ).apply { topMargin = dp(4) }
        }
        aiQuestionInput = EditText(ctx).apply {
            hint = getString(R.string.p12_ai_qa_hint)
            textSize = 12f
            maxLines = 3
            layoutParams = LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f)
        }
        questionRow.addView(aiQuestionInput)
        aiSendButton = addButtonInto(questionRow, getString(R.string.p12_ai_qa_send)) {
            val report = currentReport
            val question = aiQuestionInput.text?.toString().orEmpty()
            if (report == null) {
                binding.pageStatus.text = getString(R.string.p12_ai_need_report)
            } else if (!vm.aiSettingsSnapshot().configured) {
                aiRuntimeStatus.text = getString(R.string.p12_ai_error_not_configured)
                aiRuntimeStatus.visibility = View.VISIBLE
                showAiConfigDialog()
            } else {
                vm.askAiCoach(report.sessionId, question)
                if (question.isNotBlank()) aiQuestionInput.setText("")
            }
        }
        aiSendButton.layoutParams = LinearLayout.LayoutParams(
            LinearLayout.LayoutParams.WRAP_CONTENT,
            LinearLayout.LayoutParams.WRAP_CONTENT,
        ).apply { marginStart = dp(6) }
        aiBody.addView(questionRow)

        aiQaLog = TextView(ctx).apply {
            setText(R.string.p12_ai_qa_empty)
            textSize = 12f
            setTextColor(ContextCompat.getColor(ctx, R.color.focusdu_ink_secondary))
            setLineSpacing(dp(3).toFloat(), 1f)
            layoutParams = LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT,
                LinearLayout.LayoutParams.WRAP_CONTENT,
            ).apply { topMargin = dp(8) }
        }
        aiBody.addView(aiQaLog)
        refreshAiConfiguration()
        renderAiState(vm.aiCoachUi.value)
    }

    private fun setAiExpanded(expanded: Boolean) {
        aiExpanded = expanded
        aiBody.visibility = if (expanded) View.VISIBLE else View.GONE
        aiToggleButton.text = getString(
            if (expanded) R.string.p12_dashboard_ai_collapse else R.string.p12_dashboard_ai_expand,
        )
    }

    private fun updateLocalSuggestions(suggestions: List<String>) {
        if (!::localSuggestionsText.isInitialized) return
        localSuggestionsText.text = if (suggestions.isEmpty()) {
            getString(R.string.p12_dashboard_local_suggestion_empty)
        } else {
            suggestions.mapIndexed { index, suggestion ->
                getString(R.string.p12_ai_suggestion_item, index + 1, suggestion)
            }.joinToString("\n")
        }
    }

    private fun renderAiState(state: AppSessionViewModel.AiCoachUiState) {
        if (!::aiConfigStatus.isInitialized) return
        refreshAiConfiguration()
        aiGenerateButton.isEnabled = currentReport != null && !state.generatingInsight
        aiGenerateButton.text = getString(
            if (state.insight == null) R.string.p12_ai_generate else R.string.p12_ai_regenerate
        )
        aiSendButton.isEnabled = currentReport != null && !state.answering
        aiQuestionInput.isEnabled = currentReport != null

        val runtimeText = when {
            state.generatingInsight -> getString(R.string.p12_ai_generating)
            state.answering -> getString(R.string.p12_ai_qa_answering)
            state.error != null -> aiErrorText(state.error)
            else -> null
        }
        aiRuntimeStatus.text = runtimeText
        aiRuntimeStatus.visibility = if (runtimeText == null) android.view.View.GONE else android.view.View.VISIBLE

        val insight = state.insight
        if (insight == null) {
            aiInsightText.visibility = android.view.View.GONE
            aiSuggestionsText.visibility = android.view.View.GONE
        } else {
            aiInsightText.text = buildString {
                appendLine(getString(R.string.p12_ai_summary_title))
                append(insight.summary)
            }
            aiSuggestionsText.text = buildString {
                appendLine(getString(R.string.p12_ai_suggestions_title))
                insight.suggestions.take(3).forEachIndexed { index, suggestion ->
                    appendLine(getString(R.string.p12_ai_suggestion_item, index + 1, suggestion))
                }
                append(
                    getString(
                        if (insight.source == CoachInsightSource.CACHED) {
                            R.string.p12_ai_source_cached
                        } else {
                            R.string.p12_ai_source_deepseek
                        },
                        insight.model,
                    )
                )
            }
            aiInsightText.visibility = android.view.View.VISIBLE
            aiSuggestionsText.visibility = android.view.View.VISIBLE
        }

        aiQaLog.text = if (state.qaTurns.isEmpty()) {
            getString(R.string.p12_ai_qa_empty)
        } else {
            state.qaTurns.joinToString("\n\n") { turn ->
                getString(R.string.p12_ai_qa_question_fmt, turn.question) + "\n" +
                    getString(R.string.p12_ai_qa_answer_fmt, turn.answer)
            }
        }
    }

    private fun refreshAiConfiguration() {
        if (!::aiConfigStatus.isInitialized) return
        val settings = vm.aiSettingsSnapshot()
        aiConfigStatus.text = if (settings.configured) {
            getString(R.string.p12_ai_configured, settings.model)
        } else {
            getString(R.string.p12_ai_not_configured)
        }
    }

    private fun showAiConfigDialog() {
        val ctx = requireContext()
        val settings = vm.aiSettingsSnapshot()
        val panel = LinearLayout(ctx).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(20), dp(4), dp(20), 0)
        }
        val endpointInput = android.widget.EditText(ctx).apply {
            hint = getString(R.string.p12_ai_endpoint_label)
            setText(settings.endpoint)
            inputType = InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_VARIATION_URI
            setSingleLine(true)
        }
        val keyInput = android.widget.EditText(ctx).apply {
            hint = getString(
                if (settings.configured) R.string.p12_ai_key_existing_hint else R.string.p12_ai_key_new_hint
            )
            inputType = InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_VARIATION_PASSWORD
            setSingleLine(true)
            layoutParams = LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT,
                LinearLayout.LayoutParams.WRAP_CONTENT,
            ).apply { topMargin = dp(8) }
        }
        val modelInput = android.widget.EditText(ctx).apply {
            hint = getString(R.string.p12_ai_model_label)
            setText(settings.model)
            setSingleLine(true)
            layoutParams = LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT,
                LinearLayout.LayoutParams.WRAP_CONTENT,
            ).apply { topMargin = dp(8) }
        }
        panel.addView(endpointInput)
        panel.addView(keyInput)
        panel.addView(modelInput)

        val builder = AlertDialog.Builder(ctx)
            .setTitle(R.string.p12_ai_config_title)
            .setView(panel)
            .setPositiveButton(R.string.p12_ai_save) { _, _ ->
                val key = keyInput.text?.toString().orEmpty()
                if (!settings.configured && key.isBlank()) {
                    aiRuntimeStatus.text = getString(R.string.p12_ai_error_not_configured)
                    aiRuntimeStatus.visibility = android.view.View.VISIBLE
                    return@setPositiveButton
                }
                val saved = vm.saveAiConfig(
                    apiKey = key.ifBlank { null },
                    model = modelInput.text?.toString().orEmpty(),
                    endpoint = endpointInput.text?.toString().orEmpty(),
                )
                if (!saved) {
                    aiRuntimeStatus.text = getString(R.string.p12_ai_error_bad_request)
                    aiRuntimeStatus.visibility = android.view.View.VISIBLE
                    return@setPositiveButton
                }
                binding.pageStatus.text = getString(R.string.p12_ai_config_saved)
                renderAiState(vm.aiCoachUi.value)
            }
            .setNegativeButton(R.string.p12_ai_cancel, null)
        if (settings.configured) {
            builder.setNeutralButton(R.string.p12_ai_clear_key) { _, _ ->
                vm.clearAiApiKey()
                binding.pageStatus.text = getString(R.string.p12_ai_key_cleared)
                renderAiState(vm.aiCoachUi.value)
            }
        }
        builder.show()
    }

    private fun aiErrorText(error: com.focusdu.app.ai.AiErrorKind): String = getString(
        when (error) {
            com.focusdu.app.ai.AiErrorKind.NOT_CONFIGURED -> R.string.p12_ai_error_not_configured
            com.focusdu.app.ai.AiErrorKind.NO_REPORT -> R.string.p12_ai_error_no_report
            com.focusdu.app.ai.AiErrorKind.AUTH -> R.string.p12_ai_error_auth
            com.focusdu.app.ai.AiErrorKind.BAD_REQUEST -> R.string.p12_ai_error_bad_request
            com.focusdu.app.ai.AiErrorKind.NOT_FOUND -> R.string.p12_ai_error_not_found
            com.focusdu.app.ai.AiErrorKind.TIMEOUT -> R.string.p12_ai_error_timeout
            com.focusdu.app.ai.AiErrorKind.RATE_LIMITED -> R.string.p12_ai_error_rate_limited
            com.focusdu.app.ai.AiErrorKind.SERVICE_UNAVAILABLE -> R.string.p12_ai_error_service_unavailable
            com.focusdu.app.ai.AiErrorKind.INVALID_RESPONSE -> R.string.p12_ai_error_invalid_response
            com.focusdu.app.ai.AiErrorKind.NETWORK -> R.string.p12_ai_error_network
        }
    )

    private fun dp(value: Int): Int = (value * resources.displayMetrics.density).toInt()

    private fun statLine(label: String, value: String): LinearLayout {
        val ctx = requireContext()
        return LinearLayout(ctx).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            setPadding(0, 0, 0, dp(8))
            addView(bodyText(label, 10.5f, R.color.focusdu_ink_secondary), LinearLayout.LayoutParams(
                0,
                LinearLayout.LayoutParams.WRAP_CONTENT,
                1f,
            ))
            addView(bodyText(value, 13.5f, R.color.focusdu_ink, bold = true))
        }
    }

    private fun bodyText(
        text: String,
        textSize: Float,
        colorRes: Int,
        topMarginDp: Int = 0,
        bold: Boolean = false,
    ): TextView = TextView(requireContext()).apply {
        this.text = text
        this.textSize = textSize
        setTextColor(ContextCompat.getColor(requireContext(), colorRes))
        if (bold) setTypeface(typeface, Typeface.BOLD)
        layoutParams = LinearLayout.LayoutParams(
            LinearLayout.LayoutParams.MATCH_PARENT,
            LinearLayout.LayoutParams.WRAP_CONTENT,
        ).apply { topMargin = dp(topMarginDp) }
    }

    private fun pill(text: String, fillColorRes: Int, textColorRes: Int): TextView =
        TextView(requireContext()).apply {
            this.text = text
            textSize = 10f
            gravity = Gravity.CENTER
            setTextColor(ContextCompat.getColor(requireContext(), textColorRes))
            setPadding(dp(9), dp(6), dp(9), dp(6))
            background = roundedBackground(fillColorRes, 999)
        }

    private fun dashboardTab(label: String): MaterialButton =
        MaterialButton(requireContext()).apply {
            text = label
            textSize = 11f
            minHeight = 0
            minimumHeight = 0
            setPadding(dp(8), dp(8), dp(8), dp(8))
            cornerRadius = dp(18)
            insetTop = 0
            insetBottom = 0
        }

    private fun styleDashboardTab(button: MaterialButton, selected: Boolean) {
        button.backgroundTintList = ColorStateList.valueOf(
            ContextCompat.getColor(
                requireContext(),
                if (selected) R.color.focusdu_primary else R.color.focusdu_primary_tint,
            ),
        )
        button.setTextColor(ContextCompat.getColor(
            requireContext(),
            if (selected) R.color.focusdu_on_primary else R.color.focusdu_primary_dark,
        ))
        button.isSelected = selected
    }

    private fun focusSegments(data: ReportDashboardData): List<ReportDonutView.Segment> {
        val metrics = data.metrics
        return buildList {
            if (metrics.effectiveStudyMs > 0) add(ReportDonutView.Segment(
                key = "effective",
                label = getString(R.string.p12_dashboard_effective),
                value = metrics.effectiveStudyMs,
                color = ContextCompat.getColor(requireContext(), R.color.focusdu_primary),
            ))
            if (metrics.highRiskMs > 0) add(ReportDonutView.Segment(
                key = "risk",
                label = getString(R.string.p12_dashboard_high_risk_time),
                value = metrics.highRiskMs,
                color = ContextCompat.getColor(requireContext(), R.color.focusdu_warning),
            ))
        }
    }

    private fun riskSegments(data: ReportDashboardData): List<ReportDonutView.Segment> {
        val entries = data.riskMs.entries.toList()
        val top = entries.take(5).map { (kind, ms) ->
            ReportDonutView.Segment(
                key = kind.name,
                label = riskLabel(kind),
                value = ms,
                color = riskColor(kind),
            )
        }.toMutableList()
        val otherMs = entries.drop(5).sumOf { it.value }
        if (otherMs > 0) {
            top += ReportDonutView.Segment(
                key = "other",
                label = getString(R.string.p12_dashboard_risk_other),
                value = otherMs,
                color = ContextCompat.getColor(requireContext(), R.color.focusdu_chart_neutral),
            )
        }
        return top
    }

    private fun riskLabel(kind: ReportRiskKind): String = getString(
        when (kind) {
            ReportRiskKind.HEAD_DOWN -> R.string.p12_dashboard_risk_head_down
            ReportRiskKind.LEANING_FORWARD -> R.string.p12_dashboard_risk_leaning
            ReportRiskKind.SHOULDER_TILT -> R.string.p12_dashboard_risk_shoulder
            ReportRiskKind.PASTING -> R.string.p12_dashboard_risk_pasting
            ReportRiskKind.DISTANCE_NEAR -> R.string.p12_dashboard_risk_distance
            ReportRiskKind.DROWSINESS -> R.string.p12_dashboard_risk_drowsy
            ReportRiskKind.LIGHT -> R.string.p12_dashboard_risk_light
            ReportRiskKind.SEDENTARY -> R.string.p12_dashboard_risk_sedentary
            ReportRiskKind.DISTRACTION -> R.string.p12_dashboard_risk_distraction
            ReportRiskKind.AWAY -> R.string.p12_dashboard_risk_away
        },
    )

    private fun riskColor(kind: ReportRiskKind): Int = ContextCompat.getColor(
        requireContext(),
        when (kind) {
            ReportRiskKind.HEAD_DOWN -> R.color.focusdu_warning
            ReportRiskKind.LEANING_FORWARD -> R.color.focusdu_chart_forward
            ReportRiskKind.SHOULDER_TILT -> R.color.focusdu_mint
            ReportRiskKind.PASTING -> R.color.focusdu_warning
            ReportRiskKind.DISTANCE_NEAR -> R.color.focusdu_break_blue
            ReportRiskKind.DROWSINESS -> R.color.focusdu_danger
            ReportRiskKind.LIGHT -> R.color.focusdu_chart_light
            ReportRiskKind.SEDENTARY -> R.color.focusdu_chart_sedentary
            ReportRiskKind.DISTRACTION -> R.color.focusdu_break_blue
            ReportRiskKind.AWAY -> R.color.focusdu_chart_neutral
        },
    )

    private fun stateLabel(state: String): String = getString(
        when (state) {
            "NORMAL" -> R.string.p12_dashboard_state_normal
            "HEAD_DOWN" -> R.string.p12_dashboard_state_head_down
            "LEANING_FORWARD" -> R.string.p12_dashboard_state_leaning
            "SHOULDER_TILT" -> R.string.p12_dashboard_state_shoulder
            "PASTING" -> R.string.p12_dashboard_state_pasting
            "NEAR" -> R.string.p12_dashboard_state_near
            "LOOKING_AT_DEVICE" -> R.string.p12_dashboard_state_looking_device
            "DISTRACTED_LEFT" -> R.string.p12_dashboard_state_distracted_left
            "DISTRACTED_RIGHT" -> R.string.p12_dashboard_state_distracted_right
            "DROWSY" -> R.string.p12_dashboard_state_drowsy
            "AWAY" -> R.string.p12_dashboard_state_away
            "NO_DATA" -> R.string.p12_dashboard_state_no_data
            else -> R.string.p12_dashboard_state_unknown
        },
    )

    private fun stateColor(state: String): Int = ContextCompat.getColor(
        requireContext(),
        when (state) {
            "NORMAL" -> R.color.focusdu_primary
            "HEAD_DOWN" -> R.color.focusdu_warning
            "LEANING_FORWARD" -> R.color.focusdu_chart_forward
            "SHOULDER_TILT" -> R.color.focusdu_mint
            "PASTING" -> R.color.focusdu_warning
            "NEAR", "LOOKING_AT_DEVICE", "DISTRACTED_LEFT", "DISTRACTED_RIGHT" ->
                R.color.focusdu_break_blue
            "DROWSY" -> R.color.focusdu_danger
            "AWAY" -> R.color.focusdu_chart_neutral
            else -> R.color.focusdu_chart_neutral
        },
    )

    private fun miniMetric(
        card: LinearLayout,
        label: String,
        value: String,
        note: String,
        center: String,
        progress: Float,
        colorRes: Int,
    ) {
        val ctx = requireContext()
        val row = LinearLayout(ctx).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
        }
        val ring = ReportRingView(ctx).apply {
            layoutParams = LinearLayout.LayoutParams(dp(72), dp(72))
            configure(
                progress = progress,
                centerText = center,
                labelText = "",
                progressColor = ContextCompat.getColor(ctx, colorRes),
            )
        }
        val info = LinearLayout(ctx).apply {
            orientation = LinearLayout.VERTICAL
            layoutParams = LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f)
                .apply { marginStart = dp(8) }
        }
        info.addView(bodyText(label, 10f, R.color.focusdu_ink_secondary))
        info.addView(bodyText(value, 13f, R.color.focusdu_ink, bold = true))
        info.addView(bodyText(note, 9f, R.color.focusdu_text_hint))
        row.addView(ring)
        row.addView(info)
        card.addView(row)
    }

    private fun fmtDuration(ms: Long): String {
        val seconds = (ms.coerceAtLeast(0L) / 1000) % 60
        val minutes = ms.coerceAtLeast(0L) / 60_000
        return if (minutes == 0L) {
            getString(R.string.p12_dashboard_duration_fmt, 0, seconds.toInt())
        } else {
            getString(R.string.p12_dashboard_duration_fmt, minutes.toInt(), seconds.toInt())
        }
    }

    private fun fmtNumber(value: Double): String =
        if (value == value.toLong().toDouble()) value.toLong().toString()
        else "%.1f".format(Locale.SIMPLIFIED_CHINESE, value)

    private fun clockAt(startedAtWall: Long, offsetMs: Long): String =
        SimpleDateFormat("HH:mm", Locale.SIMPLIFIED_CHINESE).format(Date(startedAtWall + offsetMs))

    private fun formatReportDate(wallMs: Long): String =
        SimpleDateFormat(getString(R.string.p13_report_time_pattern), Locale.SIMPLIFIED_CHINESE)
            .format(Date(wallMs))

    private fun roundedBackground(colorRes: Int, radiusDp: Int): GradientDrawable =
        GradientDrawable().apply {
            shape = GradientDrawable.RECTANGLE
            setColor(ContextCompat.getColor(requireContext(), colorRes))
            cornerRadius = dp(if (radiusDp == 999) 40 else radiusDp).toFloat()
        }

    private fun circleDrawable(color: Int): GradientDrawable =
        GradientDrawable().apply {
            shape = GradientDrawable.OVAL
            setColor(color)
            setSize(dp(8), dp(8))
            setBounds(0, 0, dp(8), dp(8))
        }

    companion object {
        const val ARG_SESSION_ID = "report_session_id"
    }
}

/** P13 历史趋势 —— R1 存储（T7-03 离线可用）：近 7 次折线（有效学习时长 / 风险率），零依赖自绘 */
class P13HistoryTrendPage : BasePageFragment() {
    override val ownerTag = "R1 存储 T7-03 · 报告全本地不上传"
    override val hintText = "绿线=有效学习时长（分），橙线=高风险占比（%）。数据来自本地报告历史；样本不足 2 轮时显示提示。"

    override fun onPageReady(view: android.view.View) {
        val chartCard = addCard(getString(R.string.p13_chart_title))
        val chart = TrendLineChart(requireContext())
        chart.layoutParams = android.widget.LinearLayout.LayoutParams(
            android.widget.LinearLayout.LayoutParams.MATCH_PARENT, 620
        )
        chartCard.addView(chart)

        fun refresh() {
            viewLifecycleOwner.lifecycleScope.launch {
                val reports = vm.recentReports(7)
                    .filter { it.completeness >= com.focusdu.app.report.MetricDefs.MIN_RELIABLE_COMPLETENESS }
                    .sortedBy { it.generatedAtWall }
                if (reports.size < 2) {
                    chart.setData(emptyList())
                    binding.pageStatus.text = "完成至少 2 轮番茄后显示趋势（当前 ${reports.size} 轮）"
                } else {
                    chart.setData(
                        listOf(
                            TrendLineChart.Series(
                                "有效学习(分)",
                                reports.map { it.effectiveMs / 60000f },
                                { "${it.toInt()}分" },
                            ),
                            TrendLineChart.Series(
                                "高风险(%)",
                                reports.map { (it.riskRate * 100).toFloat() },
                                { "${it.toInt()}%" },
                            ),
                        )
                    )
                    binding.pageStatus.text = "近 ${reports.size} 轮趋势（时间从左到右）"
                }
            }
        }
        addButton("刷新趋势") { refresh() }
        refresh()
    }
}

/** P14 前后对比 —— R1（T6-03，验收：样本 <3 次提示数据不足，不硬出结论） */
class P14ComparisonPage : BasePageFragment() {
    override val ownerTag = "R1 对比 T6-03 · 已单测验证降级规则"
    override val hintText = "TODO：本轮 vs 上一轮 vs 近 7 次中位数的表格 + 箭头方向；降级提示样式。"

    override fun onPageReady(view: android.view.View) {
        addButton("生成对比") {
            viewLifecycleOwner.lifecycleScope.launch {
                val current = vm.latestReport()
                if (current == null) {
                    binding.pageStatus.text = "暂无本轮报告 —— 先完成一轮番茄并在 P12 生成报告"
                    return@launch
                }
                if (current.completeness < com.focusdu.app.report.MetricDefs.MIN_RELIABLE_COMPLETENESS) {
                    binding.pageStatus.text = getString(R.string.p12_report_unreliable)
                    return@launch
                }
                val history = vm.recentReports(10).filter {
                    it.sessionId != current.sessionId &&
                        it.completeness >= com.focusdu.app.report.MetricDefs.MIN_RELIABLE_COMPLETENESS
                }
                val result = HistoryComparator.compare(current, history)
                binding.pageStatus.text = if (!result.ready) {
                    "数据不足：${result.reason}"
                } else {
                    result.reason + "\n" + result.rows.joinToString("\n") { row ->
                        val arrow = when (HistoryComparator.direction(row)) {
                            1 -> "↑变差"
                            -1 -> "↓变好"
                            else -> "→持平"
                        }
                        "${row.name}: 本轮 ${fmt1(row.current)} / 上一轮 ${row.previous?.let { fmt1(it) } ?: "—"} / 近7中位 ${row.medianLast7?.let { fmt1(it) } ?: "—"}  $arrow"
                    }
                }
            }
        }
    }

    private fun fmt1(v: Double): String = if (v == v.toLong().toDouble()) "${v.toLong()}" else "%.1f".format(v)
}
