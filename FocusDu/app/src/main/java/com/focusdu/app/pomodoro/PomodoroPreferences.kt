package com.focusdu.app.pomodoro

import android.content.Context
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow

/** User-selected duration for the custom focus mode. */
class PomodoroPreferences(context: Context) {
    private val preferences = context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
    private val _customFocusMinutes = MutableStateFlow(
        preferences.getInt(KEY_CUSTOM_FOCUS_MINUTES, DEFAULT_CUSTOM_FOCUS_MINUTES)
            .coerceIn(MIN_CUSTOM_FOCUS_MINUTES, MAX_CUSTOM_FOCUS_MINUTES),
    )
    val customFocusMinutes: StateFlow<Int> = _customFocusMinutes

    fun setCustomFocusMinutes(minutes: Int) {
        val valid = minutes.coerceIn(MIN_CUSTOM_FOCUS_MINUTES, MAX_CUSTOM_FOCUS_MINUTES)
        preferences.edit().putInt(KEY_CUSTOM_FOCUS_MINUTES, valid).apply()
        _customFocusMinutes.value = valid
    }

    companion object {
        const val MIN_CUSTOM_FOCUS_MINUTES = 5
        const val MAX_CUSTOM_FOCUS_MINUTES = 120
        const val DEFAULT_CUSTOM_FOCUS_MINUTES = 30
        private const val PREFS_NAME = "pomodoro_preferences"
        private const val KEY_CUSTOM_FOCUS_MINUTES = "custom_focus_minutes"
    }
}
