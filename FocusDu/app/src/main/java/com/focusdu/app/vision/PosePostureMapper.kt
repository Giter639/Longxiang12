package com.focusdu.app.vision

import com.google.mediapipe.tasks.components.containers.Landmark
import kotlin.math.abs
import kotlin.math.atan2

/**
 * MediaPipe Pose world landmarks -> body posture features.
 *
 * Pose is used only for torso/shoulder geometry. Eye and mouth signals still come from FaceLandmarker,
 * so this mapper has no Android dependency and can be covered by JVM tests.
 */
object PosePostureMapper {
    const val MIN_LANDMARK_CONFIDENCE = 0.35f
    const val IDX_LEFT_SHOULDER = 11
    const val IDX_RIGHT_SHOULDER = 12
    const val IDX_LEFT_HIP = 23
    const val IDX_RIGHT_HIP = 24
    const val IDX_LEFT_EAR = 7
    const val IDX_RIGHT_EAR = 8

    data class BodyPosture(
        val shoulderTiltDeg: Float,
        val forwardLeanDeg: Float,
        val confidence: Float,
    )

    fun measure(
        worldLandmarks: List<Landmark>,
        minConfidence: Float = MIN_LANDMARK_CONFIDENCE,
    ): BodyPosture? {
        if (worldLandmarks.size <= IDX_RIGHT_SHOULDER) return null
        val leftShoulder = worldLandmarks[IDX_LEFT_SHOULDER]
        val rightShoulder = worldLandmarks[IDX_RIGHT_SHOULDER]
        val shoulderConfidence = minOf(landmarkConfidence(leftShoulder), landmarkConfidence(rightShoulder))
        val confidence = shoulderConfidence
        if (confidence < minConfidence) return null

        val shoulderDx = (rightShoulder.x() - leftShoulder.x()).toDouble()
        val shoulderDy = (rightShoulder.y() - leftShoulder.y()).toDouble()
        val shoulderTilt = Math.toDegrees(atan2(abs(shoulderDy), abs(shoulderDx))).toFloat()

        val shoulderMidY = (leftShoulder.y() + rightShoulder.y()) / 2f
        val shoulderMidZ = (leftShoulder.z() + rightShoulder.z()) / 2f
        val torsoLean = if (worldLandmarks.size > IDX_RIGHT_HIP) {
            val leftHip = worldLandmarks[IDX_LEFT_HIP]
            val rightHip = worldLandmarks[IDX_RIGHT_HIP]
            if (minOf(landmarkConfidence(leftHip), landmarkConfidence(rightHip)) >= minConfidence) {
                leanAngle(
                    lowerY = (leftHip.y() + rightHip.y()) / 2f,
                    lowerZ = (leftHip.z() + rightHip.z()) / 2f,
                    upperY = shoulderMidY,
                    upperZ = shoulderMidZ,
                )
            } else {
                null
            }
        } else {
            null
        }
        val neckLean = if (worldLandmarks.size > IDX_RIGHT_EAR) {
            val leftEar = worldLandmarks[IDX_LEFT_EAR]
            val rightEar = worldLandmarks[IDX_RIGHT_EAR]
            if (minOf(landmarkConfidence(leftEar), landmarkConfidence(rightEar)) >= minConfidence) {
                leanAngle(
                    lowerY = shoulderMidY,
                    lowerZ = shoulderMidZ,
                    upperY = (leftEar.y() + rightEar.y()) / 2f,
                    upperZ = (leftEar.z() + rightEar.z()) / 2f,
                )
            } else {
                null
            }
        } else {
            null
        }
        val forwardLean = listOfNotNull(torsoLean, neckLean).maxOrNull() ?: 0f

        return BodyPosture(
            shoulderTiltDeg = shoulderTilt.coerceIn(0f, 90f),
            forwardLeanDeg = forwardLean.coerceIn(0f, 90f),
            confidence = confidence,
        )
    }

    private fun landmarkConfidence(landmark: Landmark): Float {
        val visibility = landmark.visibility().orElse(1f)
        val presence = landmark.presence().orElse(1f)
        return minOf(visibility, presence).coerceIn(0f, 1f)
    }

    private fun leanAngle(lowerY: Float, lowerZ: Float, upperY: Float, upperZ: Float): Float {
        val vertical = abs((lowerY - upperY).toDouble())
        val depth = abs((upperZ - lowerZ).toDouble())
        return Math.toDegrees(atan2(depth, vertical)).toFloat().coerceIn(0f, 90f)
    }
}
