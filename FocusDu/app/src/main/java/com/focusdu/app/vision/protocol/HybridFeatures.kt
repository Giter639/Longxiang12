package com.focusdu.app.vision.protocol

/**
 * 19 维原始特征，顺序与 tools/train_hybrid_shadow.py 的 RAW_FEATURES 一致。
 * 时间窗口统计由 HybridFeatureWindow 计算，不在协议层重复实现。
 */
data class HybridRawFeatures(
    val relativePitchDeg: Float,
    val relativeYawDeg: Float,
    val scaleRatio: Float,
    val faceCenterX: Float,
    val faceCenterY: Float,
    val eyeOpenRatio: Float,
    val mouthOpenRatio: Float,
    val smileRatio: Float,
    val earX: Float,
    val earY: Float,
    val earZ: Float,
    val shoulderX: Float,
    val shoulderY: Float,
    val shoulderZ: Float,
    val shoulderAxisX: Float,
    val shoulderAxisY: Float,
    val shoulderAxisZ: Float,
    val lumFace: Float,
    val lumFrame: Float,
) {
    fun toVector(): FloatArray = floatArrayOf(
        relativePitchDeg,
        relativeYawDeg,
        scaleRatio,
        faceCenterX,
        faceCenterY,
        eyeOpenRatio,
        mouthOpenRatio,
        smileRatio,
        earX,
        earY,
        earZ,
        shoulderX,
        shoulderY,
        shoulderZ,
        shoulderAxisX,
        shoulderAxisY,
        shoulderAxisZ,
        lumFace,
        lumFrame,
    )

    companion object {
        const val DIMENSION = 19

        val FEATURE_NAMES = listOf(
            "rel_pitch",
            "rel_yaw",
            "scale_ratio",
            "face_cx",
            "face_cy",
            "eye_open",
            "mouth_open",
            "smile",
            "ear_x",
            "ear_y",
            "ear_z",
            "sh_x",
            "sh_y",
            "sh_z",
            "axis_x",
            "axis_y",
            "axis_z",
            "lum_face",
            "lum_frame",
        )

        fun missing(): HybridRawFeatures = HybridRawFeatures(
            relativePitchDeg = 0f,
            relativeYawDeg = 0f,
            scaleRatio = 1f,
            faceCenterX = 0f,
            faceCenterY = 0f,
            eyeOpenRatio = 0f,
            mouthOpenRatio = 0f,
            smileRatio = 0f,
            earX = 0f,
            earY = 0f,
            earZ = 0f,
            shoulderX = 0f,
            shoulderY = 0f,
            shoulderZ = 0f,
            shoulderAxisX = 0f,
            shoulderAxisY = 0f,
            shoulderAxisZ = 0f,
            lumFace = 0f,
            lumFrame = 0f,
        )
    }
}
