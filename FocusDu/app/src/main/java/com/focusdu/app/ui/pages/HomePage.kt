package com.focusdu.app.ui.pages

import android.graphics.Typeface
import android.view.Gravity
import android.view.View
import android.widget.ImageButton
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.ProgressBar
import android.widget.TextView
import androidx.core.content.ContextCompat
import androidx.lifecycle.lifecycleScope
import com.focusdu.app.R
import com.focusdu.app.pomodoro.Phase
import com.focusdu.app.ui.common.BasePageFragment
import kotlinx.coroutines.launch

/**
 * P05 首页。视觉结构与提供的 APK 对齐：
 * 品牌头 + 今日成长 + 实时状态 + 主行动 + 今日洞察 + 更多工具 + 最近报告。
 *
 * “专注守护”和“设备绑定”已迁入设置页，首页仅保留高频入口。
 */
class P05HomePage : BasePageFragment() {
    override val ownerTag = "R1 X02 · P05 今日概览"
    override val hintText = "首页提供今日状态、成长反馈和主行动；深层数据在 P12/P13/P14。"

    private lateinit var growthProgress: ProgressBar
    private lateinit var growthProgressText: TextView
    private lateinit var liveStatus: TextView
    private lateinit var metricRounds: TextView
    private lateinit var metricFocus: TextView
    private lateinit var metricRisk: TextView
    private lateinit var recentReportSummary: TextView

    override fun onPageReady(view: View) {
        binding.pageTitle.visibility = View.GONE
        binding.pageStatus.visibility = View.GONE
        binding.pageHint.visibility = View.GONE

        addBrandHeader()
        addGreeting()
        addGrowthCard()
        addCurrentStatus()

        addSectionLabel(getString(R.string.p05_section_focus))
        addPrimaryButton(getString(R.string.p05_cta_start_focus)) {
            navigateTo(R.id.p06PomodoroPage)
        }
        val actionRow = addButtonRow()
        addRowButton(actionRow, getString(R.string.p05_cta_monitor)) {
            navigateTo(R.id.p07VisionMonitorPage)
        }
        addRowButton(actionRow, getString(R.string.p05_cta_calibration)) {
            navigateTo(R.id.p03CalibrationPage)
        }

        addSectionLabel(getString(R.string.p05_section_insight))
        addInsightRow()

        addSectionLabel(getString(R.string.p05_section_tools))
        addToolRows()
        addRecentReport()

        viewLifecycleOwner.lifecycleScope.launch {
            vm.pomodoro.collect { state ->
                liveStatus.text = when (state.phase) {
                    Phase.IDLE -> getString(R.string.p05_status_idle)
                    Phase.FOCUS -> getString(
                        R.string.p05_status_focus,
                        state.roundIndex,
                        state.focusRemainingMs / 1000,
                    )
                    Phase.FOCUS_PAUSED -> getString(
                        R.string.p05_status_paused,
                        state.roundIndex,
                        state.focusElapsedMs / 1000,
                    )
                    Phase.BREAK -> getString(R.string.p05_status_break, state.breakRemainingMs / 1000)
                    Phase.FINISHED -> getString(R.string.p05_status_finished)
                }
                refreshTodaySummary()
            }
        }
        viewLifecycleOwner.lifecycleScope.launch { refreshTodaySummary() }
    }

    private fun addBrandHeader() {
        val context = requireContext()
        val row = LinearLayout(context).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            layoutParams = LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT,
                LinearLayout.LayoutParams.WRAP_CONTENT,
            ).apply { topMargin = dp(22) }
        }
        row.addView(ImageView(context).apply {
            setImageResource(R.drawable.ic_bud_leaf)
            contentDescription = getString(R.string.app_name)
            layoutParams = LinearLayout.LayoutParams(dp(42), dp(42)).apply {
                marginEnd = dp(10)
            }
        })
        row.addView(TextView(context).apply {
            setText(R.string.app_name)
            textSize = 25f
            typeface = Typeface.DEFAULT_BOLD
            setTextColor(ContextCompat.getColor(context, R.color.focusdu_ink))
            layoutParams = LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f)
        })
        row.addView(ImageButton(context).apply {
            setImageResource(R.drawable.ic_nav_settings)
            contentDescription = getString(R.string.nav_settings)
            setBackgroundColor(android.graphics.Color.TRANSPARENT)
            setPadding(dp(10), dp(10), dp(10), dp(10))
            setColorFilter(ContextCompat.getColor(context, R.color.focusdu_primary_dark))
            setOnClickListener { navigateTo(R.id.p11PersonaThemePage) }
            layoutParams = LinearLayout.LayoutParams(dp(48), dp(48))
        })
        binding.pageBody.addView(row, 0)
    }

    private fun addGreeting() {
        binding.pageBody.addView(TextView(requireContext()).apply {
            setText(R.string.p05_greeting)
            textSize = 14f
            setTextColor(ContextCompat.getColor(requireContext(), R.color.focusdu_ink_secondary))
            layoutParams = LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT,
                LinearLayout.LayoutParams.WRAP_CONTENT,
            ).apply { topMargin = dp(10) }
        })
    }

    private fun addGrowthCard() {
        val context = requireContext()
        val card = LinearLayout(context).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            setPadding(dp(16), dp(16), dp(16), dp(14))
            setBackgroundResource(R.drawable.bg_growth_card)
            isClickable = true
            contentDescription = getString(R.string.p05_today_section)
            setOnClickListener { navigateTo(R.id.p13HistoryTrendPage) }
            layoutParams = LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT,
                LinearLayout.LayoutParams.WRAP_CONTENT,
            ).apply {
                topMargin = dp(18)
                bottomMargin = dp(12)
            }
        }
        card.addView(ImageView(context).apply {
            setImageResource(R.drawable.ic_bud_leaf)
            contentDescription = getString(R.string.p05_growth_stage)
            layoutParams = LinearLayout.LayoutParams(dp(78), dp(78)).apply {
                marginEnd = dp(14)
            }
        })
        val copy = LinearLayout(context).apply {
            orientation = LinearLayout.VERTICAL
            layoutParams = LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f)
        }
        copy.addView(TextView(context).apply {
            setText(R.string.p05_today_section)
            textSize = 12f
            typeface = Typeface.DEFAULT_BOLD
            setTextColor(ContextCompat.getColor(context, R.color.focusdu_primary_dark))
        })
        copy.addView(TextView(context).apply {
            setText(R.string.p05_growth_stage)
            textSize = 19f
            typeface = Typeface.DEFAULT_BOLD
            setTextColor(ContextCompat.getColor(context, R.color.focusdu_ink))
            layoutParams = LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT,
                LinearLayout.LayoutParams.WRAP_CONTENT,
            ).apply { topMargin = dp(3) }
        })
        growthProgressText = TextView(context).apply {
            setText(getString(R.string.p05_growth_progress, 0))
            textSize = 12f
            setTextColor(ContextCompat.getColor(context, R.color.focusdu_ink_secondary))
            layoutParams = LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT,
                LinearLayout.LayoutParams.WRAP_CONTENT,
            ).apply { topMargin = dp(4) }
        }
        copy.addView(growthProgressText)
        growthProgress = ProgressBar(context, null, android.R.attr.progressBarStyleHorizontal).apply {
            max = 60
            progress = 0
            progressTintList = ContextCompat.getColorStateList(context, R.color.focusdu_primary)
            layoutParams = LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT,
                dp(7),
            ).apply { topMargin = dp(8) }
        }
        copy.addView(growthProgress)
        copy.addView(TextView(context).apply {
            setText(R.string.p05_growth_next)
            textSize = 11f
            setTextColor(ContextCompat.getColor(context, R.color.focusdu_primary_dark))
            layoutParams = LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT,
                LinearLayout.LayoutParams.WRAP_CONTENT,
            ).apply { topMargin = dp(6) }
        })
        card.addView(copy)
        binding.pageBody.addView(card)
    }

    private fun addCurrentStatus() {
        val context = requireContext()
        val card = addCard()
        card.setBackgroundResource(R.drawable.bg_home_status_card)
        card.setPadding(dp(16), dp(14), dp(16), dp(14))
        card.addView(TextView(context).apply {
            setText(R.string.p05_live_label)
            textSize = 11f
            typeface = Typeface.DEFAULT_BOLD
            setTextColor(ContextCompat.getColor(context, R.color.focusdu_primary_dark))
        })
        liveStatus = TextView(context).apply {
            setText(R.string.p05_status_idle)
            textSize = 16f
            typeface = Typeface.DEFAULT_BOLD
            setTextColor(ContextCompat.getColor(context, R.color.focusdu_ink))
            layoutParams = LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT,
                LinearLayout.LayoutParams.WRAP_CONTENT,
            ).apply { topMargin = dp(6) }
        }
        card.addView(liveStatus)
    }

    private fun addInsightRow() {
        val context = requireContext()
        val row = LinearLayout(context).apply {
            orientation = LinearLayout.HORIZONTAL
            layoutParams = LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT,
                LinearLayout.LayoutParams.WRAP_CONTENT,
            ).apply { bottomMargin = dp(4) }
        }
        metricRounds = addSnapshot(
            row,
            getString(R.string.p05_metric_rounds),
            "0",
            getString(R.string.p05_focus_snapshot_hint),
        )
        metricFocus = addSnapshot(
            row,
            getString(R.string.p05_metric_focus),
            "0",
            getString(R.string.p05_risk_snapshot_hint),
        )
        metricRisk = addSnapshot(
            row,
            getString(R.string.p05_metric_risk),
            "0%",
            getString(R.string.p05_rest_snapshot_hint),
            addEndMargin = false,
        )
        binding.pageBody.addView(row)
    }

    private fun addSnapshot(
        row: LinearLayout,
        title: String,
        value: String,
        hint: String,
        addEndMargin: Boolean = true,
    ): TextView {
        val context = requireContext()
        val card = LinearLayout(context).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(12), dp(12), dp(10), dp(12))
            setBackgroundResource(R.drawable.bg_snapshot_card)
            layoutParams = LinearLayout.LayoutParams(0, dp(112), 1f).apply {
                if (addEndMargin) marginEnd = dp(8)
            }
        }
        val valueView = TextView(context).apply {
            text = value
            textSize = 21f
            typeface = Typeface.DEFAULT_BOLD
            setTextColor(ContextCompat.getColor(context, R.color.focusdu_ink))
        }
        card.addView(TextView(context).apply {
            text = title
            textSize = 10f
            setTextColor(ContextCompat.getColor(context, R.color.focusdu_text_hint))
        })
        valueView.layoutParams = LinearLayout.LayoutParams(
            LinearLayout.LayoutParams.MATCH_PARENT,
            LinearLayout.LayoutParams.WRAP_CONTENT,
        ).apply { topMargin = dp(7) }
        card.addView(valueView)
        card.addView(TextView(context).apply {
            text = hint
            textSize = 10f
            maxLines = 2
            setTextColor(ContextCompat.getColor(context, R.color.focusdu_ink_secondary))
            layoutParams = LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT,
                LinearLayout.LayoutParams.WRAP_CONTENT,
            ).apply { topMargin = dp(3) }
        })
        row.addView(card)
        return valueView
    }

    private fun addToolRows() {
        val first = addButtonRow()
        addRowButton(first, getString(R.string.p05_entry_positioning)) {
            navigateTo(R.id.p02PositioningPage)
        }
        addRowButton(first, getString(R.string.p05_entry_reminders)) {
            navigateTo(R.id.p08ReminderCenterPage)
        }
        val second = addButtonRow()
        addRowButton(second, getString(R.string.p05_entry_trend)) {
            navigateTo(R.id.p13HistoryTrendPage)
        }
        addRowButton(second, getString(R.string.p05_entry_compare)) {
            navigateTo(R.id.p14ComparisonPage)
        }
    }

    private fun addRecentReport() {
        val context = requireContext()
        val card = addCard()
        val titleRow = LinearLayout(context).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            setOnClickListener { navigateTo(R.id.p13HistoryTrendPage) }
        }
        titleRow.addView(TextView(context).apply {
            setText(R.string.p05_recent_report)
            textSize = 15f
            typeface = Typeface.DEFAULT_BOLD
            setTextColor(ContextCompat.getColor(context, R.color.focusdu_ink))
            layoutParams = LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f)
        })
        titleRow.addView(TextView(context).apply {
            text = "›"
            textSize = 24f
            setTextColor(ContextCompat.getColor(context, R.color.focusdu_primary))
        })
        card.addView(titleRow)

        recentReportSummary = TextView(context).apply {
            setText(R.string.p05_recent_report_empty)
            textSize = 12f
            setTextColor(ContextCompat.getColor(context, R.color.focusdu_ink_secondary))
            layoutParams = LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT,
                LinearLayout.LayoutParams.WRAP_CONTENT,
            ).apply { topMargin = dp(8) }
        }
        card.addView(recentReportSummary)
        card.addView(TextView(context).apply {
            setText(R.string.p05_recent_report_action)
            textSize = 12f
            typeface = Typeface.DEFAULT_BOLD
            setTextColor(ContextCompat.getColor(context, R.color.focusdu_primary_dark))
            layoutParams = LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT,
                LinearLayout.LayoutParams.WRAP_CONTENT,
            ).apply { topMargin = dp(10) }
            setOnClickListener { navigateTo(R.id.p13HistoryTrendPage) }
        })
    }

    private suspend fun refreshTodaySummary() {
        val today = vm.todaySummary()
        metricRounds.text = today.rounds.toString()
        metricFocus.text = (today.focusMs / 60_000L).toString()
        metricRisk.text = "${(today.avgRiskRate * 100).toInt()}%"
        val progress = (today.focusMs / 60_000L).toInt().coerceAtMost(60)
        growthProgress.progress = progress
        growthProgressText.text = getString(R.string.p05_growth_progress, progress)

        val report = vm.latestReport()
        recentReportSummary.text = if (report == null) {
            getString(R.string.p05_recent_report_empty)
        } else {
            getString(
                R.string.p05_recent_report_fmt,
                report.effectiveMs / 60_000L,
                (report.riskRate * 100).toInt(),
            )
        }
    }

    private fun dp(value: Int): Int =
        (value * resources.displayMetrics.density).toInt()
}
