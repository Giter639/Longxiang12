package com.focusdu.app.debug

import android.content.Context
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow

class DebugPreferences(context: Context) {
    private val preferences = context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
    private val _postureHudEnabled = MutableStateFlow(
        preferences.getBoolean(KEY_POSTURE_HUD_ENABLED, false),
    )
    val postureHudEnabled: StateFlow<Boolean> = _postureHudEnabled.asStateFlow()

    fun setPostureHudEnabled(enabled: Boolean) {
        if (_postureHudEnabled.value == enabled) return
        preferences.edit().putBoolean(KEY_POSTURE_HUD_ENABLED, enabled).apply()
        _postureHudEnabled.value = enabled
    }

    private companion object {
        const val PREFS_NAME = "focusdu_debug"
        const val KEY_POSTURE_HUD_ENABLED = "posture_hud_enabled"
    }
}
