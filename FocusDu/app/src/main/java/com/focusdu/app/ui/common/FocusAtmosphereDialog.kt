package com.focusdu.app.ui.common

import android.content.Context
import com.focusdu.app.R
import com.focusdu.app.focus.FocusAtmosphere
import com.google.android.material.dialog.MaterialAlertDialogBuilder

object FocusAtmosphereDialog {
    fun show(
        context: Context,
        current: FocusAtmosphere,
        onApply: (FocusAtmosphere) -> Unit,
    ) {
        var selected = current
        val entries = FocusAtmosphere.entries
        val labels = entries.map { atmosphere ->
            "${label(context, atmosphere)}\n${description(context, atmosphere)}"
        }.toTypedArray()
        MaterialAlertDialogBuilder(context)
            .setTitle(R.string.focus_background_title)
            .setSingleChoiceItems(labels, entries.indexOf(current)) { _, index ->
                selected = entries[index]
            }
            .setNegativeButton(R.string.common_cancel, null)
            .setPositiveButton(R.string.focus_background_apply) { _, _ -> onApply(selected) }
            .show()
    }

    fun label(context: Context, atmosphere: FocusAtmosphere): String = context.getString(
        when (atmosphere) {
            FocusAtmosphere.BUD_MORNING -> R.string.focus_background_bud
            FocusAtmosphere.MIST_FOREST -> R.string.focus_background_forest
            FocusAtmosphere.WARM_WINDOW -> R.string.focus_background_warm
        },
    )

    private fun description(context: Context, atmosphere: FocusAtmosphere): String =
        context.getString(
            when (atmosphere) {
                FocusAtmosphere.BUD_MORNING -> R.string.focus_background_bud_desc
                FocusAtmosphere.MIST_FOREST -> R.string.focus_background_forest_desc
                FocusAtmosphere.WARM_WINDOW -> R.string.focus_background_warm_desc
            },
        )
}
