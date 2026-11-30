package com.focusdu.app.ui.pages

import android.text.InputType
import android.widget.LinearLayout
import android.widget.TextView
import androidx.appcompat.app.AlertDialog
import androidx.core.content.ContextCompat
import androidx.lifecycle.lifecycleScope
import com.focusdu.app.R
import com.focusdu.app.ai.AiReportInsight
import com.focusdu.app.ai.CoachInsightSource
import com.focusdu.app.data.db.ReportEntity
import com.focusdu.app.databinding.FragmentPageBinding
import com.focusdu.app.report.HistoryComparator
import com.focusdu.app.ui.common.AppSessionViewModel
import com.focusdu.app.ui.common.BasePageFragment
import com.focusdu.app.ui.common.TrendLineChart
import com.google.android.material.button.MaterialButton
import kotlinx.coroutines.launch

/**
 * P12–P14：报告与对比。数据全部来自 Room 埋点重算（口径见 MetricDefs，D5 前与 R2 定稿）。
 */

/** P12 本轮报告 —— R1（T6-01 结束 3s 内出报告 / T6-02 指标引擎）：按 docx 七区块卡片化 */
class P12RoundReportPage : BasePageFragment() {
    override val ownerTag = "R1 报告 T6-01/T6-02 · 口径 DRAFT_v0.1 待 R2 定稿"
    override val hintText = "按 docx 报告内容表分七个区块展示（摘要/风险构成/干预效果/休息恢复/历史对比/可信度/建议），数据全部来自埋点重算。"

    private var currentReport: ReportEntity? = null
    private lateinit var aiConfigStatus: TextView
    private lateinit var aiRuntimeStatus: TextView
    private lateinit var aiInsightText: TextView
    private lateinit var aiSuggestionsText: TextView
    private lateinit var aiQaLog: TextView
    private lateinit var aiQuestionInput: android.widget.EditText
    private lateinit var aiGenerateButton: MaterialButton
    private lateinit var aiSendButton: MaterialButton

    override fun onPageReady(view: android.view.View) {
        addAiCoachCard()
        addButton("生成本轮报告") {
            viewLifecycleOwner.lifecycleScope.launch {
                val report = vm.generateReport()
                binding.pageStatus.text = report?.let(::displaySummary)
                    ?: "暂无可生成报告的会话 —— 先在 P06 开始并完成（或放弃）一轮番茄"
                report?.let {
                    useReport(it)
                    renderSections(vm.reportSections(it.sessionId))
                }
            }
        }
        viewLifecycleOwner.lifecycleScope.launch {
            vm.latestReport()?.let { r ->
                binding.pageStatus.text = displaySummary(r)
                useReport(r)
                renderSections(vm.reportSections(r.sessionId))
            }
        }
        viewLifecycleOwner.lifecycleScope.launch {
            vm.aiCoachUi.collect(::renderAiState)
        }
    }

    private fun addAiCoachCard() {
        val ctx = requireContext()
        val card = addCard(getString(R.string.p12_ai_section)).apply {
            tag = "ai_coach_card"
        }
        card.addView(TextView(ctx).apply {
            setText(R.string.p12_ai_description)
            textSize = 13f
            setTextColor(ContextCompat.getColor(ctx, R.color.focusdu_ink_secondary))
            setLineSpacing(dp(3).toFloat(), 1f)
        })
        card.addView(TextView(ctx).apply {
            setText(R.string.p12_ai_privacy)
            textSize = 11f
            setTextColor(ContextCompat.getColor(ctx, R.color.focusdu_text_hint))
            setLineSpacing(dp(2).toFloat(), 1f)
            layoutParams = LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT,
                LinearLayout.LayoutParams.WRAP_CONTENT,
            ).apply { topMargin = dp(8) }
        })

        aiConfigStatus = TextView(ctx).apply {
            textSize = 12f
            setTextColor(ContextCompat.getColor(ctx, R.color.focusdu_primary_dark))
            layoutParams = LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT,
                LinearLayout.LayoutParams.WRAP_CONTENT,
            ).apply { topMargin = dp(12) }
        }
        card.addView(aiConfigStatus)

        val actionRow = LinearLayout(ctx).apply {
            orientation = LinearLayout.HORIZONTAL
            layoutParams = LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT,
                LinearLayout.LayoutParams.WRAP_CONTENT,
            ).apply { topMargin = dp(8) }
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
                aiRuntimeStatus.visibility = android.view.View.VISIBLE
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
        card.addView(actionRow)

        aiRuntimeStatus = TextView(ctx).apply {
            textSize = 12f
            setTextColor(ContextCompat.getColor(ctx, R.color.focusdu_warning))
            visibility = android.view.View.GONE
            layoutParams = LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT,
                LinearLayout.LayoutParams.WRAP_CONTENT,
            ).apply { topMargin = dp(8) }
        }
        card.addView(aiRuntimeStatus)

        aiInsightText = TextView(ctx).apply {
            textSize = 15f
            setTextColor(ContextCompat.getColor(ctx, R.color.focusdu_ink))
            setLineSpacing(dp(4).toFloat(), 1f)
            visibility = android.view.View.GONE
            layoutParams = LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT,
                LinearLayout.LayoutParams.WRAP_CONTENT,
            ).apply { topMargin = dp(10) }
        }
        aiSuggestionsText = TextView(ctx).apply {
            textSize = 13f
            setTextColor(ContextCompat.getColor(ctx, R.color.focusdu_ink_secondary))
            setLineSpacing(dp(4).toFloat(), 1f)
            visibility = android.view.View.GONE
            layoutParams = LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT,
                LinearLayout.LayoutParams.WRAP_CONTENT,
            ).apply { topMargin = dp(8) }
        }
        card.addView(aiInsightText)
        card.addView(aiSuggestionsText)

        card.addView(TextView(ctx).apply {
            setText(R.string.p12_ai_qa_title)
            textSize = 14f
            setTypeface(typeface, android.graphics.Typeface.BOLD)
            setTextColor(ContextCompat.getColor(ctx, R.color.focusdu_ink))
            layoutParams = LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT,
                LinearLayout.LayoutParams.WRAP_CONTENT,
            ).apply { topMargin = dp(16) }
        })

        val questionRow = LinearLayout(ctx).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = android.view.Gravity.CENTER_VERTICAL
            layoutParams = LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT,
                LinearLayout.LayoutParams.WRAP_CONTENT,
            ).apply { topMargin = dp(6) }
        }
        aiQuestionInput = android.widget.EditText(ctx).apply {
            hint = getString(R.string.p12_ai_qa_hint)
            textSize = 13f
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
                aiRuntimeStatus.visibility = android.view.View.VISIBLE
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
        card.addView(questionRow)

        aiQaLog = TextView(ctx).apply {
            setText(R.string.p12_ai_qa_empty)
            textSize = 13f
            setTextColor(ContextCompat.getColor(ctx, R.color.focusdu_ink_secondary))
            setLineSpacing(dp(4).toFloat(), 1f)
            layoutParams = LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT,
                LinearLayout.LayoutParams.WRAP_CONTENT,
            ).apply { topMargin = dp(10) }
        }
        card.addView(aiQaLog)
        refreshAiConfiguration()
        renderAiState(vm.aiCoachUi.value)
    }

    private fun useReport(report: ReportEntity) {
        currentReport = report
        vm.openAiReport(report.sessionId)
        renderAiState(vm.aiCoachUi.value)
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

    private fun displaySummary(report: com.focusdu.app.data.db.ReportEntity): String =
        if (report.completeness < com.focusdu.app.report.MetricDefs.MIN_RELIABLE_COMPLETENESS) {
            getString(R.string.p12_report_unreliable)
        } else {
            report.summaryText
        }

    /** 动态渲染区块卡片（重复渲染前先清掉旧的，保留按钮）；UI 改版：白卡+粗体标题+灰字条目 */
    private fun renderSections(sections: List<com.focusdu.app.report.ReportGenerator.ReportSection>) {
        val ctx = requireContext()
        for (i in (binding.pageBody.childCount - 1) downTo 0) {
            if (binding.pageBody.getChildAt(i)?.tag == "section_card") {
                binding.pageBody.removeViewAt(i)
            }
        }
        sections.forEach { sec ->
            val card = LinearLayout(ctx).apply {
                tag = "section_card"
                orientation = android.widget.LinearLayout.VERTICAL
                setBackgroundResource(R.drawable.bg_status_card)
                setPadding(44, 34, 44, 40)   // px：≈16dp 卡内边距（2x 密度）
                layoutParams = android.widget.LinearLayout.LayoutParams(
                    android.widget.LinearLayout.LayoutParams.MATCH_PARENT,
                    android.widget.LinearLayout.LayoutParams.WRAP_CONTENT,
                ).apply { topMargin = 32 }
            }
            val title = TextView(ctx).apply {
                text = sec.title
                textSize = 14.5f
                setTextColor(ContextCompat.getColor(ctx, R.color.focusdu_ink))
                setTypeface(typeface, android.graphics.Typeface.BOLD)
            }
            val body = TextView(ctx).apply {
                text = sec.lines.joinToString("\n") { "· $it" }
                textSize = 13f
                setTextColor(ContextCompat.getColor(ctx, R.color.focusdu_ink_secondary))
                setLineSpacing(6f, 1f)
            }
            card.addView(title)
            card.addView(body)
            binding.pageBody.addView(card)
        }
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
