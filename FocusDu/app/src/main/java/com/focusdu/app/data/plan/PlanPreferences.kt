package com.focusdu.app.data.plan

import android.content.Context

class PlanPreferences(context: Context) {
    private val preferences = context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)

    fun markDemoClearPromptHandled(): Boolean {
        val alreadyHandled = preferences.getBoolean(KEY_DEMO_PROMPT_HANDLED, false)
        if (!alreadyHandled) {
            preferences.edit().putBoolean(KEY_DEMO_PROMPT_HANDLED, true).apply()
        }
        return !alreadyHandled
    }

    private companion object {
        const val PREFS_NAME = "focusdu_plan"
        const val KEY_DEMO_PROMPT_HANDLED = "demo_clear_prompt_handled"
    }
}
