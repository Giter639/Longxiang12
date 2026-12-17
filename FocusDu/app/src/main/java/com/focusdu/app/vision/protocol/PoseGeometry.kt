package com.focusdu.app.vision.protocol

data class PoseVector3(
    val x: Float,
    val y: Float,
    val z: Float,
)

/**
 * Upper-body geometry estimated by MediaPipe Pose world landmarks.
 *
 * [earShoulder] points from the shoulder midpoint toward the ear midpoint; null when both ears
 * are not visible. Shoulder-axis geometry remains available independently of ear visibility.
 * [shoulderAxis] points from the user's left shoulder toward the right shoulder.
 */
data class UpperBodyGeometry(
    val earShoulder: PoseVector3?,
    val shoulderAxis: PoseVector3,
    val shoulderWidthMeters: Float,
    val earMid: PoseVector3? = null,
    val shoulderMid: PoseVector3? = null,
)
