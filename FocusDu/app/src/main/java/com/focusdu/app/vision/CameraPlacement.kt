package com.focusdu.app.vision

import android.content.Context
import com.focusdu.app.R
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow

/** X71：用户选择的手机机位方向，决定上半身几何使用正面双耳还是侧视单耳镜像。 */
enum class CameraPlacement(
    val storageValue: String,
    val labelRes: Int,
    val hintRes: Int,
) {
    FRONT("front", R.string.camera_placement_front, R.string.p02_placement_front_hint),
    LEFT("left", R.string.camera_placement_left, R.string.p02_placement_left_hint),
    RIGHT("right", R.string.camera_placement_right, R.string.p02_placement_right_hint);

    val usesSideView: Boolean get() = this != FRONT

    companion object {
        /** 旧版本的 desk / bed / study_room 统一兼容为正前方，不要求用户重新校准。 */
        fun fromStorage(value: String?): CameraPlacement = when (value) {
            LEFT.storageValue, "left_front" -> LEFT
            RIGHT.storageValue, "right_front" -> RIGHT
            else -> FRONT
        }
    }
}

class CameraPlacementPreferences(context: Context) {
    private val prefs = context.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
    private val _placement = MutableStateFlow(
        CameraPlacement.fromStorage(prefs.getString(KEY_PLACEMENT, null)),
    )
    val placement: StateFlow<CameraPlacement> = _placement.asStateFlow()

    fun setPlacement(placement: CameraPlacement) {
        prefs.edit().putString(KEY_PLACEMENT, placement.storageValue).apply()
        _placement.value = placement
    }

    private companion object {
        const val PREFS = "calibration_preferences"
        const val KEY_PLACEMENT = "camera_placement"
    }
}
