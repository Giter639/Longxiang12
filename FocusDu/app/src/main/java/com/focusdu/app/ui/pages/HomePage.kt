package com.focusdu.app.ui.pages

import android.graphics.Typeface
import android.graphics.drawable.GradientDrawable
import android.view.Gravity
import android.view.View
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.TextView
import androidx.core.content.ContextCompat
import androidx.lifecycle.lifecycleScope
import com.focusdu.app.R
import com.focusdu.app.data.plan.PlanDateUtils
import com.focusdu.app.data.plan.PlanEntry
import com.focusdu.app.data.plan.PlanItemType
import com.focusdu.app.pomodoro.PomodoroMode
import com.focusdu.app.ui.common.BasePageFragment
import com.google.android.material.button.MaterialButton
import kotlinx.coroutines.launch
import java.time.LocalDate

class P05HomePage : BasePageFragment() {
    override val ownerTag = "R1 X44 · P05 计划首页"
    override val hintText = "展示下一项专注任务、今日时间轴和待完成任务。"

    private lateinit var nextTaskContainer: LinearLayout
    private lateinit var timelineContainer: LinearLayout
    private lateinit var taskContainer: LinearLayout

    override fun onPageReady(view: View) {
        binding.pageTitle.visibility = View.GONE
        binding.pageStatus.visibility = View.GONE
        binding.pageHint.visibility = View.GONE

        addBrandHeader()
        addSectionHeader(
            titleRes = R.string.home_next_focus,
            actionRes = R.string.home_view_plan,
            action = { navigateTo(R.id.p16PlanPage) },
        )
        nextTaskContainer = addContainer()
        addSectionHeader(
            titleRes = R.string.home_timeline,
            actionRes = R.string.home_full_schedule,
            action = { navigateTo(R.id.p16PlanPage) },
        )
        timelineContainer = addContainer()
        addSectionHeader(
            titleRes = R.string.home_pending_tasks,
            actionRes = R.string.home_all_tasks,
            action = { navigateTo(R.id.p16PlanPage) },
        )
        taskContainer = addContainer()

        viewLifecycleOwner.lifecycleScope.launch { refresh() }
    }

    override fun onResume() {
        super.onResume()
        if (::nextTaskContainer.isInitialized) {
            viewLifecycleOwner.lifecycleScope.launch { refresh() }
        }
    }

    private fun addBrandHeader() {
        val context = requireContext()
        val row = LinearLayout(context).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            layoutParams = LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT,
                LinearLayout.LayoutParams.WRAP_CONTENT,
            ).apply { topMargin = dp(18); bottomMargin = dp(18) }
        }
        row.addView(ImageView(context).apply {
            setImageResource(R.drawable.ic_bud_leaf)
            contentDescription = getString(R.string.app_name)
            layoutParams = LinearLayout.LayoutParams(dp(44), dp(44)).apply { marginEnd = dp(10) }
        })
        val names = LinearLayout(context).apply {
            orientation = LinearLayout.VERTICAL
            layoutParams = LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f)
        }
        names.addView(TextView(context).apply {
            setText(R.string.app_name)
            textSize = 24f
            typeface = Typeface.DEFAULT_BOLD
            setTextColor(ContextCompat.getColor(context, R.color.focusdu_ink))
        })
        names.addView(TextView(context).apply {
            setText(R.string.home_brand_subtitle)
            textSize = 12f
            setTextColor(ContextCompat.getColor(context, R.color.focusdu_ink_secondary))
        })
        row.addView(names)
        row.addView(TextView(context).apply {
            setText(R.string.home_avatar)
            gravity = Gravity.CENTER
            textSize = 14f
            typeface = Typeface.DEFAULT_BOLD
            setTextColor(ContextCompat.getColor(context, R.color.focusdu_warning))
            background = GradientDrawable().apply {
                shape = GradientDrawable.OVAL
                setColor(ContextCompat.getColor(context, R.color.focusdu_warning_tint))
            }
            layoutParams = LinearLayout.LayoutParams(dp(46), dp(46))
        })
        binding.pageBody.addView(row)
    }

    private fun addSectionHeader(titleRes: Int, actionRes: Int, action: () -> Unit) {
        val row = LinearLayout(requireContext()).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            layoutParams = LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT,
                LinearLayout.LayoutParams.WRAP_CONTENT,
            ).apply { topMargin = dp(10); bottomMargin = dp(8) }
        }
        row.addView(TextView(requireContext()).apply {
            setText(titleRes)
            textSize = 18f
            typeface = Typeface.DEFAULT_BOLD
            setTextColor(ContextCompat.getColor(requireContext(), R.color.focusdu_ink))
            layoutParams = LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f)
        })
        row.addView(TextView(requireContext()).apply {
            setText(actionRes)
            textSize = 12f
            setTextColor(ContextCompat.getColor(requireContext(), R.color.focusdu_primary_dark))
            setOnClickListener { action() }
        })
        binding.pageBody.addView(row)
    }

    private fun addContainer(): LinearLayout = LinearLayout(requireContext()).apply {
        orientation = LinearLayout.VERTICAL
        binding.pageBody.addView(this)
    }

    private suspend fun refresh() {
        vm.ensurePlanDemoData()
        val today = LocalDate.now()
        val entries = vm.planEntries(today)
        val nextTask = vm.nextFocusTask(today)
        renderNextTask(nextTask)
        renderTimeline(entries)
        renderTasks(entries.filter { it.type == PlanItemType.FOCUS_TASK && !it.item.completed })
    }

    private fun renderNextTask(task: com.focusdu.app.data.db.PlanItemEntity?) {
        nextTaskContainer.removeAllViews()
        if (task == null) {
            nextTaskContainer.addView(card {
                addView(TextView(requireContext()).apply {
                    setText(R.string.home_no_next_task)
                    textSize = 15f
                    typeface = Typeface.DEFAULT_BOLD
                    setTextColor(ContextCompat.getColor(requireContext(), R.color.focusdu_ink))
                })
                addView(MaterialButton(requireContext()).apply {
                    setText(R.string.home_create_task)
                    isAllCaps = false
                    setOnClickListener { navigateTo(R.id.p16PlanPage) }
                })
            })
            return
        }
        nextTaskContainer.addView(card(horizontal = true) {
            addView(ImageView(requireContext()).apply {
                setImageResource(R.drawable.ic_nav_plan)
                setColorFilter(ContextCompat.getColor(requireContext(), R.color.focusdu_primary_dark))
                layoutParams = LinearLayout.LayoutParams(dp(54), dp(54)).apply { marginEnd = dp(12) }
            })
            val copy = LinearLayout(requireContext()).apply {
                orientation = LinearLayout.VERTICAL
                layoutParams = LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f)
            }
            copy.addView(TextView(requireContext()).apply {
                text = task.title
                textSize = 18f
                typeface = Typeface.DEFAULT_BOLD
                setTextColor(ContextCompat.getColor(requireContext(), R.color.focusdu_ink))
            })
            copy.addView(TextView(requireContext()).apply {
                text = getString(R.string.home_focus_task_caption, task.durationMinutes)
                textSize = 12f
                setTextColor(ContextCompat.getColor(requireContext(), R.color.focusdu_ink_secondary))
                layoutParams = LinearLayout.LayoutParams(
                    LinearLayout.LayoutParams.MATCH_PARENT,
                    LinearLayout.LayoutParams.WRAP_CONTENT,
                ).apply { topMargin = dp(4) }
            })
            addView(copy)
            addView(MaterialButton(requireContext()).apply {
                setText(R.string.home_start)
                isAllCaps = false
                cornerRadius = dp(16)
                backgroundTintList = ContextCompat.getColorStateList(requireContext(), R.color.focusdu_primary)
                setTextColor(ContextCompat.getColor(requireContext(), R.color.focusdu_on_primary))
                setOnClickListener {
                    startWithCalibrationPrompt(
                        onStart = {
                            vm.startPomodoroWithTask(PomodoroMode.STANDARD, task.id)
                            navigateTo(R.id.p06PomodoroPage)
                        },
                        onCalibrate = {
                            // 先记住这个任务：校准完回到番茄页点开始时仍然带着它
                            vm.selectPlanTask(task.id)
                            navigateTo(R.id.p02PositioningPage)
                        },
                    )
                }
            })
        })
    }

    private fun renderTimeline(entries: List<PlanEntry>) {
        timelineContainer.removeAllViews()
        if (entries.isEmpty()) {
            timelineContainer.addView(emptyText(R.string.home_timeline_empty))
            return
        }
        entries.sortedBy { it.item.startMinuteOfDay }.take(6).forEach { entry ->
            timelineContainer.addView(timelineRow(entry))
        }
    }

    private fun renderTasks(tasks: List<PlanEntry>) {
        taskContainer.removeAllViews()
        if (tasks.isEmpty()) {
            taskContainer.addView(emptyText(R.string.home_tasks_empty))
            return
        }
        tasks.take(3).forEach { entry ->
            taskContainer.addView(card(horizontal = true) {
                setOnClickListener { navigateTo(R.id.p16PlanPage) }
                addView(TextView(requireContext()).apply {
                    setText("☐")
                    textSize = 21f
                    setTextColor(ContextCompat.getColor(requireContext(), R.color.focusdu_primary_dark))
                    gravity = Gravity.CENTER
                    layoutParams = LinearLayout.LayoutParams(dp(42), dp(42))
                })
                val copy = LinearLayout(requireContext()).apply {
                    orientation = LinearLayout.VERTICAL
                    layoutParams = LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f)
                }
                copy.addView(TextView(requireContext()).apply {
                    text = entry.item.title
                    textSize = 15f
                    typeface = Typeface.DEFAULT_BOLD
                    setTextColor(ContextCompat.getColor(requireContext(), R.color.focusdu_ink))
                })
                copy.addView(TextView(requireContext()).apply {
                    text = getString(R.string.home_task_caption, entry.item.durationMinutes)
                    textSize = 11f
                    setTextColor(ContextCompat.getColor(requireContext(), R.color.focusdu_ink_secondary))
                })
                addView(copy)
            })
        }
    }

    private fun timelineRow(entry: PlanEntry): View = card(horizontal = true) {
        setOnClickListener { navigateTo(R.id.p16PlanPage) }
        addView(TextView(requireContext()).apply {
            text = PlanDateUtils.minuteText(entry.item.startMinuteOfDay)
            textSize = 12f
            typeface = Typeface.DEFAULT_BOLD
            setTextColor(ContextCompat.getColor(requireContext(), R.color.focusdu_primary_dark))
            gravity = Gravity.CENTER
            layoutParams = LinearLayout.LayoutParams(dp(58), LinearLayout.LayoutParams.WRAP_CONTENT)
        })
        val copy = LinearLayout(requireContext()).apply {
            orientation = LinearLayout.VERTICAL
            layoutParams = LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f)
        }
        copy.addView(TextView(requireContext()).apply {
            text = entry.item.title
            textSize = 15f
            typeface = Typeface.DEFAULT_BOLD
            setTextColor(ContextCompat.getColor(requireContext(), R.color.focusdu_ink))
        })
        copy.addView(TextView(requireContext()).apply {
            text = getString(
                if (entry.type == PlanItemType.FOCUS_TASK) {
                    R.string.home_timeline_focus
                } else {
                    R.string.home_timeline_event
                },
                entry.item.durationMinutes,
            )
            textSize = 11f
            setTextColor(ContextCompat.getColor(requireContext(), R.color.focusdu_ink_secondary))
        })
        addView(copy)
        addView(TextView(requireContext()).apply {
            text = if (entry.item.completed) getString(R.string.home_completed) else ""
            textSize = 12f
            typeface = Typeface.DEFAULT_BOLD
            setTextColor(ContextCompat.getColor(requireContext(), R.color.focusdu_primary_dark))
        })
    }

    private fun card(horizontal: Boolean = false, block: LinearLayout.() -> Unit): LinearLayout =
        LinearLayout(requireContext()).apply {
            orientation = if (horizontal) LinearLayout.HORIZONTAL else LinearLayout.VERTICAL
            gravity = Gravity.CENTER_VERTICAL
            setPadding(dp(14), dp(14), dp(14), dp(14))
            background = ContextCompat.getDrawable(requireContext(), R.drawable.bg_status_card)
            layoutParams = LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT,
                LinearLayout.LayoutParams.WRAP_CONTENT,
            ).apply { bottomMargin = dp(9) }
            block()
        }

    private fun emptyText(messageRes: Int): TextView = TextView(requireContext()).apply {
        setText(messageRes)
        textSize = 13f
        gravity = Gravity.CENTER
        setTextColor(ContextCompat.getColor(requireContext(), R.color.focusdu_text_hint))
        setPadding(dp(12), dp(20), dp(12), dp(20))
        layoutParams = LinearLayout.LayoutParams(
            LinearLayout.LayoutParams.MATCH_PARENT,
            LinearLayout.LayoutParams.WRAP_CONTENT,
        ).apply { bottomMargin = dp(8) }
    }

    private fun dp(value: Int): Int =
        (value * resources.displayMetrics.density).toInt()
}
