package com.focusdu.app.ui.pages

import android.graphics.Typeface
import android.graphics.drawable.GradientDrawable
import android.view.Gravity
import android.view.View
import android.widget.CheckBox
import android.widget.LinearLayout
import android.widget.TextView
import androidx.core.content.ContextCompat
import androidx.lifecycle.lifecycleScope
import com.focusdu.app.R
import com.focusdu.app.data.plan.PlanDateUtils
import com.focusdu.app.data.plan.PlanEntry
import com.focusdu.app.data.plan.PlanItemDraft
import com.focusdu.app.data.plan.PlanItemType
import com.focusdu.app.ui.common.BasePageFragment
import com.focusdu.app.ui.common.PlanTaskEditorDialog
import com.google.android.material.dialog.MaterialAlertDialogBuilder
import kotlinx.coroutines.launch
import java.time.LocalDate
import java.time.format.DateTimeFormatter
import java.util.Locale

class P16PlanPage : BasePageFragment() {
    override val ownerTag = "R1 X44 · P16 计划与任务"
    override val hintText = "本周计划、专注任务与普通日程；数据全部保存在本机。"

    private var weekStart = PlanDateUtils.startOfWeek(LocalDate.now())
    private var selectedDate = LocalDate.now()
    private lateinit var weekRow: LinearLayout
    private lateinit var weekTitle: TextView
    private lateinit var summaryText: TextView
    private lateinit var timelineContainer: LinearLayout
    private lateinit var taskContainer: LinearLayout
    private var openedNotificationTaskId = 0L

    override fun onPageReady(view: View) {
        binding.pageTitle.visibility = View.GONE
        binding.pageStatus.visibility = View.GONE
        binding.pageHint.visibility = View.GONE

        addTitleRow()
        addWeekCard()
        addSectionLabel(getString(R.string.plan_timeline_title))
        timelineContainer = addContainer()
        addSectionLabel(getString(R.string.plan_tasks_title))
        taskContainer = addContainer()

        viewLifecycleOwner.lifecycleScope.launch {
            refresh()
        }
    }

    private fun addTitleRow() {
        val row = LinearLayout(requireContext()).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            layoutParams = LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT,
                LinearLayout.LayoutParams.WRAP_CONTENT,
            ).apply { topMargin = dp(8); bottomMargin = dp(8) }
        }
        row.addView(TextView(requireContext()).apply {
            setText(R.string.p16_title)
            textSize = 25f
            typeface = Typeface.DEFAULT_BOLD
            setTextColor(ContextCompat.getColor(requireContext(), R.color.focusdu_ink))
            layoutParams = LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f)
        })
        row.addView(com.google.android.material.button.MaterialButton(requireContext()).apply {
            text = getString(R.string.plan_add)
            isAllCaps = false
            minWidth = dp(52)
            cornerRadius = dp(18)
            backgroundTintList = ContextCompat.getColorStateList(requireContext(), R.color.focusdu_primary)
            setTextColor(ContextCompat.getColor(requireContext(), R.color.focusdu_on_primary))
            setOnClickListener { openEditor(null) }
        })
        binding.pageBody.addView(row)
    }

    private fun addWeekCard() {
        val card = LinearLayout(requireContext()).apply {
            orientation = LinearLayout.VERTICAL
            background = ContextCompat.getDrawable(requireContext(), R.drawable.bg_status_card)
            setPadding(dp(14), dp(12), dp(14), dp(12))
            layoutParams = LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT,
                LinearLayout.LayoutParams.WRAP_CONTENT,
            ).apply { bottomMargin = dp(10) }
        }
        val nav = LinearLayout(requireContext()).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
        }
        nav.addView(textButton("‹") {
            weekStart = weekStart.minusWeeks(1)
            selectedDate = weekStart
            viewLifecycleOwner.lifecycleScope.launch { refresh() }
        })
        weekTitle = TextView(requireContext()).apply {
            gravity = Gravity.CENTER
            textSize = 15f
            typeface = Typeface.DEFAULT_BOLD
            setTextColor(ContextCompat.getColor(requireContext(), R.color.focusdu_ink))
            layoutParams = LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f)
        }
        nav.addView(weekTitle)
        nav.addView(textButton("›") {
            weekStart = weekStart.plusWeeks(1)
            selectedDate = weekStart
            viewLifecycleOwner.lifecycleScope.launch { refresh() }
        })
        card.addView(nav)
        weekRow = LinearLayout(requireContext()).apply {
            orientation = LinearLayout.HORIZONTAL
            layoutParams = LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT,
                LinearLayout.LayoutParams.WRAP_CONTENT,
            ).apply { topMargin = dp(8) }
        }
        card.addView(weekRow)
        summaryText = TextView(requireContext()).apply {
            textSize = 12f
            setTextColor(ContextCompat.getColor(requireContext(), R.color.focusdu_ink_secondary))
            layoutParams = LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT,
                LinearLayout.LayoutParams.WRAP_CONTENT,
            ).apply { topMargin = dp(10) }
        }
        card.addView(summaryText)
        binding.pageBody.addView(card)
    }

    private fun textButton(text: String, onClick: () -> Unit): TextView =
        TextView(requireContext()).apply {
            this.text = text
            gravity = Gravity.CENTER
            textSize = 22f
            setTextColor(ContextCompat.getColor(requireContext(), R.color.focusdu_primary_dark))
            setPadding(dp(14), dp(2), dp(14), dp(2))
            setOnClickListener { onClick() }
        }

    private fun addContainer(): LinearLayout = LinearLayout(requireContext()).apply {
        orientation = LinearLayout.VERTICAL
        layoutParams = LinearLayout.LayoutParams(
            LinearLayout.LayoutParams.MATCH_PARENT,
            LinearLayout.LayoutParams.WRAP_CONTENT,
        )
        binding.pageBody.addView(this)
    }

    private suspend fun refresh() {
        var notificationEntry: PlanEntry? = null
        val notificationTaskId = arguments?.getLong("task_id", 0L) ?: 0L
        if (notificationTaskId > 0 && notificationTaskId != openedNotificationTaskId) {
            openedNotificationTaskId = notificationTaskId
            notificationEntry = vm.planEntry(notificationTaskId)
            notificationEntry?.let { entry ->
                selectedDate = LocalDate.ofEpochDay(entry.item.dateEpochDay)
                weekStart = PlanDateUtils.startOfWeek(selectedDate)
            }
        }
        renderWeek()
        val weekEntries = vm.planEntriesBetween(weekStart, weekStart.plusDays(6))
        val dayEntries = weekEntries.filter {
            it.item.dateEpochDay == selectedDate.toEpochDay()
        }
        val totalMinutes = weekEntries.sumOf { it.item.durationMinutes }
        val weekEnd = weekStart.plusDays(6)
        weekTitle.text = if (weekStart.year == weekEnd.year) {
            getString(
                R.string.plan_week_range_same_year,
                weekStart.year,
                weekStart.format(DateTimeFormatter.ofPattern("M月d日", Locale.CHINA)),
                weekEnd.format(DateTimeFormatter.ofPattern("M月d日", Locale.CHINA)),
            )
        } else {
            getString(
                R.string.plan_week_range_cross_year,
                weekStart.format(DateTimeFormatter.ofPattern("yyyy年M月d日", Locale.CHINA)),
                weekEnd.format(DateTimeFormatter.ofPattern("yyyy年M月d日", Locale.CHINA)),
            )
        }
        summaryText.text = getString(
            R.string.plan_week_summary,
            weekEntries.size,
            totalMinutes / 60,
            totalMinutes % 60,
        )
        renderTimeline(dayEntries)
        renderTasks(dayEntries.filter { it.type == PlanItemType.FOCUS_TASK })

        notificationEntry?.let(::openEditor)
    }

    private fun renderWeek() {
        weekRow.removeAllViews()
        val days = PlanDateUtils.weekDays(weekStart)
        val today = LocalDate.now()
        days.forEach { date ->
            val selected = date == selectedDate
            val background = GradientDrawable().apply {
                cornerRadius = dp(12).toFloat()
                setColor(
                    ContextCompat.getColor(
                        requireContext(),
                        when {
                            selected -> R.color.focusdu_primary
                            date == today -> R.color.focusdu_primary_tint
                            else -> android.R.color.transparent
                        },
                    ),
                )
            }
            weekRow.addView(TextView(requireContext()).apply {
                text = getString(
                    R.string.plan_date_cell,
                    weekdayLabel(date.dayOfWeek.value),
                    date.dayOfMonth,
                )
                gravity = Gravity.CENTER
                textSize = 11f
                setTextColor(
                    ContextCompat.getColor(
                        requireContext(),
                        if (selected) R.color.focusdu_on_primary else R.color.focusdu_ink_secondary,
                    ),
                )
                this.background = background
                isClickable = true
                setOnClickListener {
                    selectedDate = date
                    viewLifecycleOwner.lifecycleScope.launch { refresh() }
                }
                layoutParams = LinearLayout.LayoutParams(0, dp(62), 1f).apply {
                    marginEnd = if (date == days.last()) 0 else dp(3)
                }
            })
        }
    }

    private fun renderTimeline(entries: List<PlanEntry>) {
        timelineContainer.removeAllViews()
        if (entries.isEmpty()) {
            timelineContainer.addView(emptyCard(R.string.plan_timeline_empty))
            return
        }
        entries.sortedWith(compareBy({ it.item.startMinuteOfDay }, { it.item.id })).forEach { entry ->
            timelineContainer.addView(entryCard(entry))
        }
    }

    private fun renderTasks(entries: List<PlanEntry>) {
        taskContainer.removeAllViews()
        if (entries.isEmpty()) {
            taskContainer.addView(emptyCard(R.string.plan_tasks_empty))
        } else {
            entries.forEach { taskContainer.addView(entryCard(it)) }
        }
    }

    private fun entryCard(entry: PlanEntry): View {
        val context = requireContext()
        val card = LinearLayout(context).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            setPadding(dp(12), dp(12), dp(12), dp(12))
            background = ContextCompat.getDrawable(context, R.drawable.bg_status_card)
            layoutParams = LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT,
                LinearLayout.LayoutParams.WRAP_CONTENT,
            ).apply { bottomMargin = dp(8) }
            alpha = if (entry.item.completed) 0.62f else 1f
            setOnClickListener { openEditor(entry) }
        }
        card.addView(TextView(context).apply {
            text = PlanDateUtils.minuteText(entry.item.startMinuteOfDay)
            textSize = 13f
            typeface = Typeface.DEFAULT_BOLD
            setTextColor(ContextCompat.getColor(context, R.color.focusdu_primary_dark))
            gravity = Gravity.CENTER
            layoutParams = LinearLayout.LayoutParams(dp(58), LinearLayout.LayoutParams.WRAP_CONTENT)
        })
        val copy = LinearLayout(context).apply {
            orientation = LinearLayout.VERTICAL
            layoutParams = LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f)
        }
        copy.addView(TextView(context).apply {
            text = entry.item.title
            textSize = 16f
            typeface = Typeface.DEFAULT_BOLD
            setTextColor(ContextCompat.getColor(context, R.color.focusdu_ink))
        })
        val typeText = if (entry.type == PlanItemType.FOCUS_TASK) {
            getString(R.string.plan_type_focus_task)
        } else {
            getString(R.string.plan_type_event)
        }
        val subtitle = buildString {
            append(typeText)
            append(" · ")
            append(getString(R.string.plan_duration_minutes, entry.item.durationMinutes))
            if (entry.subtasks.isNotEmpty()) {
                append(" · ")
                append(
                    getString(
                        R.string.plan_subtask_progress,
                        entry.subtasks.count { it.completed },
                        entry.subtasks.size,
                    ),
                )
            }
        }
        copy.addView(TextView(context).apply {
            text = subtitle
            textSize = 12f
            setTextColor(ContextCompat.getColor(context, R.color.focusdu_ink_secondary))
            layoutParams = LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT,
                LinearLayout.LayoutParams.WRAP_CONTENT,
            ).apply { topMargin = dp(3) }
        })
        if (entry.item.note.isNotBlank()) {
            copy.addView(TextView(context).apply {
                text = entry.item.note
                textSize = 11f
                maxLines = 2
                setTextColor(ContextCompat.getColor(context, R.color.focusdu_text_hint))
                layoutParams = LinearLayout.LayoutParams(
                    LinearLayout.LayoutParams.MATCH_PARENT,
                    LinearLayout.LayoutParams.WRAP_CONTENT,
                ).apply { topMargin = dp(4) }
            })
        }
        if (entry.subtasks.isNotEmpty()) {
            copy.addView(TextView(context).apply {
                text = entry.subtasks.joinToString("  ") {
                    (if (it.completed) "☑ " else "☐ ") + it.title
                }
                textSize = 11f
                maxLines = 2
                setTextColor(ContextCompat.getColor(context, R.color.focusdu_primary_dark))
                layoutParams = LinearLayout.LayoutParams(
                    LinearLayout.LayoutParams.MATCH_PARENT,
                    LinearLayout.LayoutParams.WRAP_CONTENT,
                ).apply { topMargin = dp(4) }
            })
        }
        card.addView(copy)
        if (entry.type == PlanItemType.FOCUS_TASK) {
            card.addView(CheckBox(context).apply {
                isChecked = entry.item.completed
                contentDescription = getString(R.string.plan_toggle_completed)
                setOnClickListener {
                    viewLifecycleOwner.lifecycleScope.launch {
                        vm.setPlanItemCompleted(entry.item.id, isChecked)
                        refresh()
                    }
                }
            })
        }
        return card
    }

    private fun emptyCard(messageRes: Int): View = TextView(requireContext()).apply {
        setText(messageRes)
        textSize = 13f
        gravity = Gravity.CENTER
        setTextColor(ContextCompat.getColor(requireContext(), R.color.focusdu_text_hint))
        setPadding(dp(12), dp(20), dp(12), dp(20))
        background = ContextCompat.getDrawable(requireContext(), R.drawable.bg_status_card)
        layoutParams = LinearLayout.LayoutParams(
            LinearLayout.LayoutParams.MATCH_PARENT,
            LinearLayout.LayoutParams.WRAP_CONTENT,
        ).apply { bottomMargin = dp(8) }
    }

    private fun openEditor(entry: PlanEntry?) {
        PlanTaskEditorDialog.show(
            fragment = this,
            initial = entry,
            selectedDate = selectedDate,
            onSave = { draft ->
                viewLifecycleOwner.lifecycleScope.launch {
                    val outcome = vm.savePlanItem(draft)
                    selectedDate = draft.date
                    weekStart = PlanDateUtils.startOfWeek(selectedDate)
                    refresh()
                    if (outcome.offerClearDemoData) showClearDemoPrompt()
                }
            },
            onDelete = { id ->
                viewLifecycleOwner.lifecycleScope.launch {
                    val deleted = vm.deletePlanItem(id)
                    if (!deleted) {
                        android.widget.Toast.makeText(
                            requireContext(),
                            R.string.plan_delete_active_blocked,
                            android.widget.Toast.LENGTH_LONG,
                        ).show()
                    } else {
                        refresh()
                    }
                }
            },
        )
    }

    private fun showClearDemoPrompt() {
        MaterialAlertDialogBuilder(requireContext())
            .setTitle(R.string.plan_demo_prompt_title)
            .setMessage(R.string.plan_demo_prompt_message)
            .setNegativeButton(R.string.plan_demo_keep, null)
            .setPositiveButton(R.string.plan_demo_clear) { _, _ ->
                viewLifecycleOwner.lifecycleScope.launch {
                    vm.clearDemoPlanData()
                    refresh()
                }
            }
            .show()
    }

    private fun weekdayLabel(dayOfWeek: Int): String = getString(
        when (dayOfWeek) {
            1 -> R.string.weekday_mon
            2 -> R.string.weekday_tue
            3 -> R.string.weekday_wed
            4 -> R.string.weekday_thu
            5 -> R.string.weekday_fri
            6 -> R.string.weekday_sat
            else -> R.string.weekday_sun
        },
    )

    private fun dp(value: Int): Int =
        (value * resources.displayMetrics.density).toInt()
}
