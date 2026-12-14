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
    private val _hybridShadowEnabled = MutableStateFlow(
        preferences.getBoolean(KEY_HYBRID_SHADOW_ENABLED, false),
    )
    val hybridShadowEnabled: StateFlow<Boolean> = _hybridShadowEnabled.asStateFlow()

    fun setPostureHudEnabled(enabled: Boolean) {
        if (_postureHudEnabled.value == enabled) return
        preferences.edit().putBoolean(KEY_POSTURE_HUD_ENABLED, enabled).apply()
        _postureHudEnabled.value = enabled
    }

    fun setHybridShadowEnabled(enabled: Boolean) {
        if (_hybridShadowEnabled.value == enabled) return
        preferences.edit().putBoolean(KEY_HYBRID_SHADOW_ENABLED, enabled).apply()
        _hybridShadowEnabled.value = enabled
    }

    private companion object {
        const val PREFS_NAME = "focusdu_debug"
        const val KEY_POSTURE_HUD_ENABLED = "posture_hud_enabled"
        const val KEY_HYBRID_SHADOW_ENABLED = "hybrid_shadow_enabled"
    }
}
