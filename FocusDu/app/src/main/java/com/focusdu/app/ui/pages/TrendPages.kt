package com.focusdu.app.ui.pages

import android.graphics.Typeface
import android.graphics.drawable.GradientDrawable
import android.os.Bundle
import android.view.Gravity
import android.view.View
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.TextView
import androidx.core.content.ContextCompat
import androidx.lifecycle.lifecycleScope
import androidx.navigation.fragment.findNavController
import com.focusdu.app.R
import com.focusdu.app.data.db.ReportEntity
import com.focusdu.app.report.MetricDefs
import com.focusdu.app.report.GrowthStageCalculator
import com.focusdu.app.ui.common.BasePageFragment
import com.focusdu.app.ui.common.TrendLineChart
import com.google.android.material.button.MaterialButton
import kotlinx.coroutines.launch
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import kotlin.math.roundToInt

class P13TrendCenterPage : BasePageFragment() {
    override val ownerTag = "R1 X45 · P13 趋势与成长档案"
    override val hintText = "历史趋势和芽叶成长两个视图，全部来自本地报告。"

    private lateinit var trendButton: MaterialButton
    private lateinit var growthButton: MaterialButton
    private lateinit var trendContainer: LinearLayout
    private lateinit var growthContainer: LinearLayout
    private var selectedTab = 0

    override fun onPageReady(view: View) {
        binding.pageTitle.visibility = View.GONE
        binding.pageStatus.visibility = View.GONE
        binding.pageHint.visibility = View.GONE

        binding.pageBody.addView(TextView(requireContext()).apply {
            setText(R.string.p13_subtitle)
            textSize = 13f
            setTextColor(ContextCompat.getColor(requireContext(), R.color.focusdu_ink_secondary))
            setPadding(0, dp(8), 0, 0)
        })
        val tabs = LinearLayout(requireContext()).apply {
            orientation = LinearLayout.HORIZONTAL
            layoutParams = LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT,
                LinearLayout.LayoutParams.WRAP_CONTENT,
            ).apply { topMargin = dp(8); bottomMargin = dp(14) }
        }
        trendButton = MaterialButton(requireContext()).apply {
            setText(R.string.p13_tab_trend)
            isAllCaps = false
            layoutParams = LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f)
            setOnClickListener { selectTab(0) }
        }
        growthButton = MaterialButton(requireContext()).apply {
            setText(R.string.p13_tab_growth)
            isAllCaps = false
            layoutParams = LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f)
            setOnClickListener { selectTab(1) }
        }
        tabs.addView(trendButton)
        tabs.addView(growthButton)
        binding.pageBody.addView(tabs)

        trendContainer = LinearLayout(requireContext()).apply {
            orientation = LinearLayout.VERTICAL
            binding.pageBody.addView(this)
        }
        growthContainer = LinearLayout(requireContext()).apply {
            orientation = LinearLayout.VERTICAL
            binding.pageBody.addView(this)
        }
        selectTab(0)
        refresh()
    }

    private fun selectTab(index: Int) {
        selectedTab = index
        trendContainer.visibility = if (index == 0) View.VISIBLE else View.GONE
        growthContainer.visibility = if (index == 1) View.VISIBLE else View.GONE
        styleTab(trendButton, index == 0)
        styleTab(growthButton, index == 1)
    }

    private fun styleTab(button: MaterialButton, selected: Boolean) {
        button.backgroundTintList = ContextCompat.getColorStateList(
            requireContext(),
            if (selected) R.color.focusdu_primary else R.color.focusdu_primary_tint,
        )
        button.setTextColor(
            ContextCompat.getColor(
                requireContext(),
                if (selected) R.color.focusdu_on_primary else R.color.focusdu_primary_dark,
            ),
        )
    }

    private fun refresh() {
        viewLifecycleOwner.lifecycleScope.launch {
            val allReports = vm.recentReports(100)
            val reliable = vm.recentReports(7)
                .filter { it.completeness >= MetricDefs.MIN_RELIABLE_COMPLETENESS }
                .sortedBy { it.generatedAtWall }
            renderTrend(reliable)
            renderGrowth(allReports)
        }
    }

    private fun renderTrend(reports: List<ReportEntity>) {
        trendContainer.removeAllViews()
        val actions = LinearLayout(requireContext()).apply {
            orientation = LinearLayout.HORIZONTAL
            layoutParams = LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT,
                LinearLayout.LayoutParams.WRAP_CONTENT,
            ).apply { bottomMargin = dp(12) }
        }
        actions.addView(actionButton(
            labelRes = R.string.p13_open_round_reports,
            filled = true,
        ) { navigateTo(R.id.p13ReportListPage) }.apply {
            layoutParams = LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f)
                .apply { marginEnd = dp(6) }
        })
        actions.addView(actionButton(
            labelRes = R.string.p13_refresh,
            filled = false,
        ) { refresh() }.apply {
            layoutParams = LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f)
        })
        trendContainer.addView(actions)

        val chartCard = addCard(getString(R.string.p13_chart_title), into = trendContainer)
        val chart = TrendLineChart(requireContext()).apply {
            layoutParams = LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, dp(520))
        }
        chartCard.addView(chart)
        if (reports.size < 2) {
            chart.setData(emptyList())
            chartCard.addView(hintText(getString(R.string.p13_need_two_rounds, reports.size)))
        } else {
            chart.setData(
                listOf(
                    TrendLineChart.Series(
                        getString(R.string.p13_series_effective),
                        reports.map { it.effectiveMs / 60_000f },
                        { "${it.toInt()}分" },
                    ),
                    TrendLineChart.Series(
                        getString(R.string.p13_series_risk),
                        reports.map { (it.riskRate * 100).toFloat() },
                        { "${it.toInt()}%" },
                    ),
                ),
            )
        }
    }

    private fun actionButton(
        labelRes: Int,
        filled: Boolean,
        onClick: () -> Unit,
    ): MaterialButton = MaterialButton(requireContext()).apply {
        setText(labelRes)
        isAllCaps = false
        cornerRadius = resources.getDimensionPixelSize(R.dimen.button_radius)
        backgroundTintList = ContextCompat.getColorStateList(
            requireContext(),
            if (filled) R.color.focusdu_primary else R.color.focusdu_primary_tint,
        )
        setTextColor(ContextCompat.getColor(
            requireContext(),
            if (filled) R.color.focusdu_on_primary else R.color.focusdu_primary_dark,
        ))
        setOnClickListener { onClick() }
    }

    private fun renderGrowth(reports: List<ReportEntity>) {
        growthContainer.removeAllViews()
        val card = addCard(getString(R.string.p13_growth_title), into = growthContainer)
        val stage = GrowthStageCalculator.progress(reports.size)
        val stageIndex = stage.stageIndex
        val stageNames = listOf(
            R.string.p13_growth_stage_seed,
            R.string.p13_growth_stage_sprout,
            R.string.p13_growth_stage_seedling,
            R.string.p13_growth_stage_plant,
            R.string.p13_growth_stage_flower,
        )
        val nextText = if (stage.roundsToNext == null) {
            getString(R.string.p13_growth_ready_next)
        } else {
            getString(
                R.string.p13_growth_need_rounds,
                stage.roundsToNext,
            )
        }
        val imageRow = LinearLayout(requireContext()).apply {
            orientation = LinearLayout.VERTICAL
            gravity = Gravity.CENTER
            setPadding(0, dp(8), 0, dp(12))
        }
        imageRow.addView(ImageView(requireContext()).apply {
            setImageResource(R.drawable.ic_bud_leaf)
            contentDescription = getString(stageNames[stageIndex])
            layoutParams = LinearLayout.LayoutParams(dp(130), dp(130))
        })
        imageRow.addView(TextView(requireContext()).apply {
            text = getString(
                R.string.p13_growth_stage_fmt,
                getString(stageNames[stageIndex]),
                stageIndex + 1,
            )
            textSize = 18f
            typeface = Typeface.DEFAULT_BOLD
            setTextColor(ContextCompat.getColor(requireContext(), R.color.focusdu_ink))
        })
        card.addView(imageRow)
        card.addView(TextView(requireContext()).apply {
            text = getString(
                R.string.p13_growth_summary_fmt,
                reports.size,
                reports.take(7).sumOf { it.effectiveMs / 60_000L }.toInt(),
                nextText,
            )
            textSize = 13f
            setLineSpacing(dp(4).toFloat(), 1f)
            setTextColor(ContextCompat.getColor(requireContext(), R.color.focusdu_ink_secondary))
        })
        card.addView(hintText(stageNames.joinToString("   ›   ") { getString(it) }))

        growthContainer.addView(sectionText(getString(R.string.p13_growth_leaves)))
        if (reports.isEmpty()) {
            growthContainer.addView(hintText(getString(R.string.p13_growth_empty)))
        } else {
            reports.take(5).forEachIndexed { index, report ->
                growthContainer.addView(cardLine(
                    getString(
                        R.string.p13_growth_leaf_fmt,
                        reports.size - index,
                        report.effectiveMs / 60_000L,
                        (report.riskRate * 100).toInt(),
                    ),
                ))
            }
        }
        val actions = LinearLayout(requireContext()).apply {
            orientation = LinearLayout.HORIZONTAL
            layoutParams = LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT,
                LinearLayout.LayoutParams.WRAP_CONTENT,
            ).apply { topMargin = dp(10) }
        }
        actions.addView(MaterialButton(requireContext()).apply {
            setText(R.string.p13_refresh)
            isAllCaps = false
            layoutParams = LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f)
            setOnClickListener { refresh() }
        })
        actions.addView(MaterialButton(requireContext()).apply {
            setText(R.string.p13_growth_compare)
            isAllCaps = false
            layoutParams = LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f)
            setOnClickListener { navigateTo(R.id.p14ComparisonPage) }
        })
        growthContainer.addView(actions)
    }

    private fun hintText(text: String): TextView = TextView(requireContext()).apply {
        this.text = text
        textSize = 13f
        gravity = Gravity.CENTER
        setTextColor(ContextCompat.getColor(requireContext(), R.color.focusdu_ink_secondary))
        setPadding(dp(12), dp(16), dp(12), dp(16))
    }

    private fun sectionText(text: String): TextView = TextView(requireContext()).apply {
        this.text = text
        textSize = 17f
        typeface = Typeface.DEFAULT_BOLD
        setTextColor(ContextCompat.getColor(requireContext(), R.color.focusdu_ink))
        setPadding(0, dp(12), 0, dp(8))
    }

    private fun cardLine(text: String): TextView = TextView(requireContext()).apply {
        this.text = text
        textSize = 13f
        setTextColor(ContextCompat.getColor(requireContext(), R.color.focusdu_ink_secondary))
        setPadding(dp(16), dp(14), dp(16), dp(14))
        background = ContextCompat.getDrawable(requireContext(), R.drawable.bg_status_card)
        layoutParams = LinearLayout.LayoutParams(
            LinearLayout.LayoutParams.MATCH_PARENT,
            LinearLayout.LayoutParams.WRAP_CONTENT,
        ).apply { bottomMargin = dp(8) }
    }

    private fun dp(value: Int): Int =
        (value * resources.displayMetrics.density).toInt()
}

/** 近 7 轮报告列表：点击任意一轮进入复用的 P12 报告详情。 */
class P13ReportListPage : BasePageFragment() {
    override val ownerTag = "R1 历史报告 · 近 7 轮"
    override val hintText = "按生成时间展示最近 7 轮报告；点击任一项查看完整报告详情。"

    override fun onPageReady(view: View) {
        binding.pageStatus.text = getString(R.string.p13_report_list_loading)
        viewLifecycleOwner.lifecycleScope.launch {
            renderReports(vm.recentReports(7))
        }
    }

    private fun renderReports(reports: List<ReportEntity>) {
        binding.pageBody.removeAllViews()
        if (reports.isEmpty()) {
            binding.pageStatus.text = getString(R.string.p13_report_list_empty)
            val card = addCard(getString(R.string.p13_report_list_empty_title))
            card.addView(itemText(
                getString(R.string.p13_report_list_empty_body),
                13f,
                R.color.focusdu_ink_secondary,
            ))
            return
        }
        binding.pageStatus.text = getString(R.string.p13_report_list_count_fmt, reports.size)
        reports.forEach(::addReportCard)
    }

    private fun addReportCard(report: ReportEntity) {
        val card = addCard()
        val top = LinearLayout(requireContext()).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
        }
        val title = TextView(requireContext()).apply {
            text = report.taskTitleSnapshot?.takeIf { it.isNotBlank() }
                ?: getString(R.string.p06_task_free)
            textSize = 15f
            typeface = Typeface.DEFAULT_BOLD
            setTextColor(ContextCompat.getColor(requireContext(), R.color.focusdu_ink))
            maxLines = 1
            ellipsize = android.text.TextUtils.TruncateAt.END
            layoutParams = LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f)
        }
        top.addView(title)
        if (report.completeness < MetricDefs.MIN_RELIABLE_COMPLETENESS) {
            top.addView(statusPill(getString(R.string.p13_report_insufficient)).apply {
                layoutParams = LinearLayout.LayoutParams(
                    LinearLayout.LayoutParams.WRAP_CONTENT,
                    LinearLayout.LayoutParams.WRAP_CONTENT,
                ).apply { marginStart = dp(8) }
            })
        }
        card.addView(top)
        card.addView(itemText(
            formatReportTime(report.generatedAtWall),
            12f,
            R.color.focusdu_ink_secondary,
            topMarginDp = 6,
        ))
        card.addView(itemText(
            getString(
                R.string.p13_report_item_meta_fmt,
                (report.effectiveMs / 60_000L).toInt(),
                (report.riskRate * 100).roundToInt(),
            ),
            13f,
            R.color.focusdu_ink,
            topMarginDp = 4,
        ))
        card.addView(itemText(
            getString(R.string.p13_report_item_action),
            12f,
            R.color.focusdu_primary_dark,
            topMarginDp = 10,
            bold = true,
        ))
        card.isClickable = true
        card.isFocusable = true
        card.contentDescription = getString(
            R.string.p13_report_item_accessibility_fmt,
            title.text,
            formatReportTime(report.generatedAtWall),
            getString(
                R.string.p13_report_item_meta_fmt,
                (report.effectiveMs / 60_000L).toInt(),
                (report.riskRate * 100).roundToInt(),
            ),
        )
        card.setOnClickListener {
            findNavController().navigate(
                R.id.p12RoundReportPage,
                Bundle().apply {
                    putLong(P12RoundReportPage.ARG_SESSION_ID, report.sessionId)
                },
            )
        }
    }

    private fun itemText(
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

    private fun statusPill(text: String): TextView = TextView(requireContext()).apply {
        this.text = text
        textSize = 10f
        gravity = Gravity.CENTER
        setTextColor(ContextCompat.getColor(requireContext(), R.color.focusdu_primary_dark))
        setPadding(dp(8), dp(4), dp(8), dp(4))
        background = GradientDrawable().apply {
            shape = GradientDrawable.RECTANGLE
            setColor(ContextCompat.getColor(requireContext(), R.color.focusdu_primary_tint))
            cornerRadius = dp(999).toFloat()
        }
    }

    private fun formatReportTime(wallMs: Long): String =
        SimpleDateFormat(getString(R.string.p13_report_time_pattern), Locale.SIMPLIFIED_CHINESE)
            .format(Date(wallMs))

    private fun dp(value: Int): Int =
        (value * resources.displayMetrics.density).toInt()
}
