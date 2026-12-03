package com.focusdu.app.ui.common

import android.app.DatePickerDialog
import android.app.TimePickerDialog
import android.text.InputType
import android.view.View
import android.widget.CheckBox
import android.widget.LinearLayout
import androidx.appcompat.app.AlertDialog
import androidx.fragment.app.Fragment
import com.focusdu.app.R
import com.focusdu.app.data.plan.PlanDateUtils
import com.focusdu.app.data.plan.PlanEntry
import com.focusdu.app.data.plan.PlanItemDraft
import com.focusdu.app.data.plan.PlanItemType
import com.focusdu.app.data.plan.PlanSubtaskDraft
import com.google.android.material.button.MaterialButton
import com.google.android.material.dialog.MaterialAlertDialogBuilder
import com.google.android.material.textfield.TextInputEditText
import com.google.android.material.textfield.TextInputLayout
import java.time.LocalDate
import java.time.LocalTime

object PlanTaskEditorDialog {
    fun show(
        fragment: Fragment,
        initial: PlanEntry?,
        selectedDate: LocalDate,
        onSave: (PlanItemDraft) -> Unit,
        onDelete: (Long) -> Unit,
    ) {
        val context = fragment.requireContext()
        var type = initial?.type ?: PlanItemType.FOCUS_TASK
        var date = initial?.item?.let { LocalDate.ofEpochDay(it.dateEpochDay) } ?: selectedDate
        var startMinute = initial?.item?.startMinuteOfDay ?: defaultStartMinute()
        val density = fragment.resources.displayMetrics.density
        fun dp(value: Int): Int = (value * density).toInt()

        val root = LinearLayout(context).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(20), dp(8), dp(20), 0)
        }
        val typeRow = LinearLayout(context).apply {
            orientation = LinearLayout.HORIZONTAL
        }
        val taskType = MaterialButton(context).apply {
            text = context.getString(R.string.plan_type_focus_task)
            isAllCaps = false
            layoutParams = LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f)
        }
        val eventType = MaterialButton(context).apply {
            text = context.getString(R.string.plan_type_event)
            isAllCaps = false
            layoutParams = LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f)
        }
        typeRow.addView(taskType)
        typeRow.addView(eventType)
        root.addView(typeRow)

        val titleInput = input(root, context, R.string.plan_field_title, initial?.item?.title.orEmpty(), ::dp)
        val dateButton = MaterialButton(context).apply {
            isAllCaps = false
            text = date.toString()
            setOnClickListener {
                DatePickerDialog(
                    context,
                    { _, year, month, day -> date = LocalDate.of(year, month + 1, day); text = date.toString() },
                    date.year,
                    date.monthValue - 1,
                    date.dayOfMonth,
                ).show()
            }
        }
        val timeButton = MaterialButton(context).apply {
            isAllCaps = false
            text = PlanDateUtils.minuteText(startMinute)
            setOnClickListener {
                TimePickerDialog(
                    context,
                    { _, hour, minute -> startMinute = hour * 60 + minute; text = PlanDateUtils.minuteText(startMinute) },
                    startMinute / 60,
                    startMinute % 60,
                    true,
                ).show()
            }
        }
        val dateTimeRow = LinearLayout(context).apply {
            orientation = LinearLayout.HORIZONTAL
            layoutParams = LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT,
                LinearLayout.LayoutParams.WRAP_CONTENT,
            ).apply { topMargin = dp(10) }
        }
        dateTimeRow.addView(dateButton, LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f))
        dateTimeRow.addView(timeButton, LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f))
        root.addView(dateTimeRow)

        val durationInput = input(
            root,
            context,
            R.string.plan_field_duration,
            (initial?.item?.durationMinutes ?: if (type == PlanItemType.FOCUS_TASK) 25 else 60).toString(),
            ::dp,
            InputType.TYPE_CLASS_NUMBER,
        )
        val noteInput = input(root, context, R.string.plan_field_note, initial?.item?.note.orEmpty(), ::dp)
        val subtasksInput = input(
            root,
            context,
            R.string.plan_field_subtasks,
            initial?.subtasks?.joinToString("\n") { subtask ->
                (if (subtask.completed) "☑ " else "☐ ") + subtask.title
            }.orEmpty(),
            ::dp,
            InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_FLAG_MULTI_LINE,
            minLines = 3,
        )
        val completed = CheckBox(context).apply {
            setText(R.string.plan_field_completed)
            isChecked = initial?.item?.completed == true
        }
        root.addView(completed)

        fun updateType() {
            val focus = type == PlanItemType.FOCUS_TASK
            (subtasksInput.parent as? View)?.visibility = if (focus) View.VISIBLE else View.GONE
            completed.visibility = if (focus) View.VISIBLE else View.GONE
            taskType.backgroundTintList = context.getColorStateList(
                if (focus) R.color.focusdu_primary else R.color.focusdu_primary_tint,
            )
            eventType.backgroundTintList = context.getColorStateList(
                if (focus) R.color.focusdu_primary_tint else R.color.focusdu_primary,
            )
            taskType.setTextColor(context.getColor(if (focus) R.color.focusdu_on_primary else R.color.focusdu_primary_dark))
            eventType.setTextColor(context.getColor(if (focus) R.color.focusdu_primary_dark else R.color.focusdu_on_primary))
        }
        taskType.setOnClickListener { type = PlanItemType.FOCUS_TASK; updateType() }
        eventType.setOnClickListener { type = PlanItemType.EVENT; updateType() }
        updateType()

        val builder = MaterialAlertDialogBuilder(context)
            .setTitle(if (initial == null) R.string.plan_editor_new else R.string.plan_editor_edit)
            .setView(root)
            .setNegativeButton(R.string.common_cancel, null)
            .setPositiveButton(R.string.common_save, null)
        initial?.item?.id?.takeIf { it > 0 }?.let { id ->
            builder.setNeutralButton(R.string.plan_delete) { _, _ ->
                MaterialAlertDialogBuilder(context)
                    .setTitle(R.string.plan_delete_title)
                    .setMessage(R.string.plan_delete_message)
                    .setNegativeButton(R.string.common_cancel, null)
                    .setPositiveButton(R.string.plan_delete) { _, _ -> onDelete(id) }
                    .show()
            }
        }
        val dialog = builder.create()
        dialog.setOnShowListener {
            dialog.getButton(AlertDialog.BUTTON_POSITIVE).setOnClickListener {
                val title = titleInput.text?.toString().orEmpty().trim()
                if (title.isBlank()) {
                    titleInput.error = context.getString(R.string.plan_error_title_required)
                    return@setOnClickListener
                }
                val minutes = durationInput.text?.toString()?.toIntOrNull()?.coerceIn(1, 24 * 60)
                    ?: if (type == PlanItemType.FOCUS_TASK) 25 else 60
                val subtasks = if (type == PlanItemType.FOCUS_TASK) {
                    subtasksInput.text?.toString().orEmpty().lineSequence()
                        .map { it.trim() }
                        .filter { it.isNotEmpty() }
                        .map { line ->
                            val done = line.startsWith("☑")
                            PlanSubtaskDraft(
                                title = line.removePrefix("☑").removePrefix("☐").trim(),
                                completed = done,
                            )
                        }
                        .toList()
                } else {
                    emptyList()
                }
                onSave(
                    PlanItemDraft(
                        id = initial?.item?.id ?: 0L,
                        type = type,
                        title = title,
                        note = noteInput.text?.toString().orEmpty().trim(),
                        date = date,
                        startMinuteOfDay = startMinute,
                        durationMinutes = minutes,
                        completed = type == PlanItemType.FOCUS_TASK && completed.isChecked,
                        demo = initial?.item?.demo == true,
                        subtasks = subtasks,
                    ),
                )
                dialog.dismiss()
            }
        }
        dialog.show()
    }

    private fun input(
        root: LinearLayout,
        context: android.content.Context,
        hintRes: Int,
        value: String,
        dp: (Int) -> Int,
        inputType: Int = InputType.TYPE_CLASS_TEXT,
        minLines: Int = 1,
    ): TextInputEditText {
        val layout = TextInputLayout(context).apply {
            hint = context.getString(hintRes)
            layoutParams = LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT,
                LinearLayout.LayoutParams.WRAP_CONTENT,
            ).apply { topMargin = dp(8) }
        }
        val edit = TextInputEditText(context).apply {
            setText(value)
            this.inputType = inputType
            this.minLines = minLines
        }
        layout.addView(edit)
        root.addView(layout)
        return edit
    }

    private fun defaultStartMinute(): Int {
        val time = LocalTime.now().plusMinutes(30)
        val roundedMinute = ((time.minute + 4) / 5) * 5
        return (time.hour * 60 + roundedMinute).coerceAtMost(23 * 60 + 55)
    }
}
