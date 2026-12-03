package com.focusdu.app.ui.pages

import android.graphics.Typeface
import android.view.Gravity
import android.view.View
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.TextView
import androidx.core.content.ContextCompat
import androidx.lifecycle.lifecycleScope
import com.focusdu.app.R
import com.focusdu.app.data.db.ReportEntity
import com.focusdu.app.report.MetricDefs
import com.focusdu.app.report.GrowthStageCalculator
import com.focusdu.app.ui.common.BasePageFragment
import com.focusdu.app.ui.common.TrendLineChart
import com.google.android.material.button.MaterialButton
import kotlinx.coroutines.launch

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
        trendContainer.addView(
            MaterialButton(requireContext()).apply {
                setText(R.string.p13_refresh)
                isAllCaps = false
                setOnClickListener { refresh() }
            },
        )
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
