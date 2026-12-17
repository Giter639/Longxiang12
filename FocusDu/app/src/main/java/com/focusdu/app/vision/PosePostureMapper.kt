package com.focusdu.app.vision

import com.google.mediapipe.tasks.components.containers.Landmark
import com.focusdu.app.vision.protocol.PoseVector3
import com.focusdu.app.vision.protocol.UpperBodyGeometry
import kotlin.math.abs
import kotlin.math.atan2
import kotlin.math.sqrt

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
    const val IDX_NOSE = 0

    data class BodyPosture(
        val shoulderTiltDeg: Float,
        val forwardLeanDeg: Float,
        val confidence: Float,
        val earShoulderLeanDeg: Float? = null,
        val noseShoulderDropRatio: Float? = null,
        val shoulderWidthMeters: Float? = null,
        val upperBody: UpperBodyGeometry? = null,
        val hipVisible: Boolean = false,
        val quality: String = "partial",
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

        val shoulderMidX = (leftShoulder.x() + rightShoulder.x()) / 2f
        val shoulderMidY = (leftShoulder.y() + rightShoulder.y()) / 2f
        val shoulderMidZ = (leftShoulder.z() + rightShoulder.z()) / 2f
        val shoulderWidth = sqrt(shoulderDx * shoulderDx + shoulderDy * shoulderDy).toFloat()
            .takeIf { it > 1e-4f }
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
        val nose = worldLandmarks.getOrNull(IDX_NOSE)
        val noseDrop = if (nose != null && landmarkConfidence(nose) >= minConfidence && shoulderWidth != null) {
            ((nose.y() - shoulderMidY) / shoulderWidth).coerceIn(-2f, 2f)
        } else {
            null
        }
        val quality = when {
            torsoLean != null && neckLean != null -> "full"
            torsoLean != null || neckLean != null -> "partial"
            else -> "invalid"
        }
        val shoulderMid = PoseVector3(
            x = shoulderMidX,
            y = shoulderMidY,
            z = shoulderMidZ,
        )
        val shoulderAxis = if (shoulderWidth != null) {
            PoseVector3(
                x = (rightShoulder.x() - leftShoulder.x()).toFloat(),
                y = (rightShoulder.y() - leftShoulder.y()).toFloat(),
                z = (rightShoulder.z() - leftShoulder.z()).toFloat(),
            )
        } else {
            null
        }
        val earMid = if (worldLandmarks.size > IDX_RIGHT_EAR) {
            val leftEar = worldLandmarks[IDX_LEFT_EAR]
            val rightEar = worldLandmarks[IDX_RIGHT_EAR]
            if (minOf(landmarkConfidence(leftEar), landmarkConfidence(rightEar)) >= minConfidence) {
                PoseVector3(
                    x = (leftEar.x() + rightEar.x()) / 2f,
                    y = (leftEar.y() + rightEar.y()) / 2f,
                    z = (leftEar.z() + rightEar.z()) / 2f,
                )
            } else {
                null
            }
        } else {
            null
        }
        val upperBody = if (shoulderAxis != null && shoulderWidth != null) {
            UpperBodyGeometry(
                earShoulder = earMid?.let { ear ->
                    PoseVector3(
                        x = ear.x - shoulderMid.x,
                        y = ear.y - shoulderMid.y,
                        z = ear.z - shoulderMid.z,
                    )
                },
                shoulderAxis = shoulderAxis,
                shoulderWidthMeters = shoulderWidth,
                earMid = earMid,
                shoulderMid = shoulderMid,
            )
        } else {
            null
        }

        return BodyPosture(
            shoulderTiltDeg = shoulderTilt.coerceIn(0f, 90f),
            forwardLeanDeg = forwardLean.coerceIn(0f, 90f),
            confidence = confidence,
            earShoulderLeanDeg = neckLean,
            noseShoulderDropRatio = noseDrop,
            shoulderWidthMeters = shoulderWidth,
            upperBody = upperBody,
            hipVisible = torsoLean != null,
            quality = quality,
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
