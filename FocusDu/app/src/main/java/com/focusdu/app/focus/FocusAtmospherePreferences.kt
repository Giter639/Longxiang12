package com.focusdu.app.focus

import android.content.Context
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow

enum class FocusAtmosphere(
    val storageValue: String,
    val startColor: Int,
    val endColor: Int,
) {
    BUD_MORNING("bud_morning", 0xFFF7FAF3.toInt(), 0xFFDDEBCF.toInt()),
    MIST_FOREST("mist_forest", 0xFFF1F7F4.toInt(), 0xFFD4E7DE.toInt()),
    WARM_WINDOW("warm_window", 0xFFFBF4E8.toInt(), 0xFFF0DEC5.toInt());

    companion object {
        fun fromStorage(value: String?): FocusAtmosphere =
            entries.firstOrNull { it.storageValue == value } ?: BUD_MORNING
    }
}

class FocusAtmospherePreferences(context: Context) {
    private val preferences = context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
    private val _selected = MutableStateFlow(
        FocusAtmosphere.fromStorage(preferences.getString(KEY_SELECTED, null)),
    )
    val selected: StateFlow<FocusAtmosphere> = _selected.asStateFlow()

    fun setSelected(atmosphere: FocusAtmosphere) {
        preferences.edit().putString(KEY_SELECTED, atmosphere.storageValue).apply()
        _selected.value = atmosphere
    }

    private companion object {
        const val PREFS_NAME = "focusdu_focus_atmosphere"
        const val KEY_SELECTED = "selected"
    }
}
