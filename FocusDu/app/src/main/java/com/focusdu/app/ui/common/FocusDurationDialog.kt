package com.focusdu.app.ui.common

import android.text.InputType
import android.widget.EditText
import androidx.fragment.app.Fragment
import com.focusdu.app.R
import com.focusdu.app.pomodoro.PomodoroPreferences
import com.google.android.material.dialog.MaterialAlertDialogBuilder

object FocusDurationDialog {
    fun show(fragment: Fragment, currentMinutes: Int, onSave: (Int) -> Unit) {
        val input = EditText(fragment.requireContext()).apply {
            inputType = InputType.TYPE_CLASS_NUMBER
            hint = fragment.getString(R.string.custom_duration_hint)
            setText(currentMinutes.toString())
            setSelection(text.length)
            setPadding(44, 24, 44, 12)
        }
        val dialog = MaterialAlertDialogBuilder(fragment.requireContext())
            .setTitle(R.string.custom_duration_title)
            .setMessage(R.string.custom_duration_hint)
            .setView(input)
            .setNegativeButton(R.string.custom_duration_cancel, null)
            .setPositiveButton(R.string.custom_duration_confirm, null)
            .create()
        dialog.setOnShowListener {
            dialog.getButton(android.app.AlertDialog.BUTTON_POSITIVE).setOnClickListener {
                val minutes = input.text?.toString()?.toIntOrNull()
                if (minutes == null ||
                    minutes !in PomodoroPreferences.MIN_CUSTOM_FOCUS_MINUTES..
                        PomodoroPreferences.MAX_CUSTOM_FOCUS_MINUTES
                ) {
                    input.error = fragment.getString(R.string.custom_duration_invalid)
                } else {
                    onSave(minutes)
                    dialog.dismiss()
                }
            }
        }
        dialog.show()
    }
}
