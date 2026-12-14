package com.focusdu.app.vision.protocol

/**
 * X59 训练采集原始特征，与 record.py CSV 的 19 个数值列保持同序。
 * 个人相对角/尺度由训练脚本按 calibration 段计算。
 */
data class TrainingRawFeatures(
    val rawPitchDeg: Float,
    val rawYawDeg: Float,
    val faceScale: Float,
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
    fun csvValues(): List<Float> = listOf(
        rawPitchDeg,
        rawYawDeg,
        faceScale,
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
        fun missing(): TrainingRawFeatures = TrainingRawFeatures(
            rawPitchDeg = 0f,
            rawYawDeg = 0f,
            faceScale = 0f,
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
